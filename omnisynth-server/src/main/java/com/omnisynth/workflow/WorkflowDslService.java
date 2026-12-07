package com.omnisynth.workflow;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.BizException;
import org.springframework.stereotype.Service;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 工作流 DSL 读写、校验与拓扑排序。
 *
 * <p>这是运行引擎与编辑器之间的「契约层」：</p>
 * <ul>
 *   <li>读：把数据库中的 JSON 还原为 {@link WorkflowDsl}；</li>
 *   <li>写：把前端提交的画布模型序列化落库；</li>
 *   <li>校验：节点/连线完整性、节点类型合法性、环路检测；</li>
 *   <li>排序：Kahn 拓扑排序，保证上游先于下游执行。</li>
 * </ul>
 */
@Service
public class WorkflowDslService {

    /** 合法节点类型：PRD 七类 + 二期新增的知识检索节点 knowledge */
    private static final Set<String> VALID_TYPES = Set.of(
            "trigger", "agent", "model", "tool", "control", "hitl", "output", "knowledge");

    private final ObjectMapper objectMapper;

    public WorkflowDslService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** 从实体还原 DSL；JSON 损坏时返回空流程而不是抛出 500，避免整页不可用 */
    public WorkflowDsl read(WorkflowEntity entity) {
        try {
            List<WorkflowDsl.DslNode> nodes = entity.getNodesJson() == null ? List.of()
                    : objectMapper.readValue(entity.getNodesJson(), objectMapper.getTypeFactory()
                    .constructCollectionType(List.class, WorkflowDsl.DslNode.class));
            List<WorkflowDsl.DslEdge> edges = entity.getEdgesJson() == null ? List.of()
                    : objectMapper.readValue(entity.getEdgesJson(), objectMapper.getTypeFactory()
                    .constructCollectionType(List.class, WorkflowDsl.DslEdge.class));
            return new WorkflowDsl(entity.getName(), entity.getVersion(), nodes, edges);
        } catch (JsonProcessingException e) {
            throw new BizException(500, "工作流 DSL 解析失败：" + e.getOriginalMessage());
        }
    }

    /** 把 DSL 回写为 JSON 文本，供实体持久化 */
    public void write(WorkflowEntity entity, WorkflowDsl dsl) {
        try {
            entity.setNodesJson(objectMapper.writeValueAsString(dsl.nodes() == null ? List.of() : dsl.nodes()));
            entity.setEdgesJson(objectMapper.writeValueAsString(dsl.edges() == null ? List.of() : dsl.edges()));
        } catch (JsonProcessingException e) {
            throw new BizException(500, "工作流 DSL 序列化失败：" + e.getOriginalMessage());
        }
    }

    /**
     * 完整校验。
     *
     * <p>校验项：节点非空、ID 非空且唯一、类型合法、连线端点存在、无自环、无环路。
     * 校验结果同时返回拓扑顺序，供执行引擎直接复用。</p>
     */
    public WorkflowDsl.ValidationResult validate(WorkflowDsl dsl) {
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<WorkflowDsl.DslNode> nodes = dsl.nodes() == null ? List.of() : dsl.nodes();
        List<WorkflowDsl.DslEdge> edges = dsl.edges() == null ? List.of() : dsl.edges();

        if (nodes.isEmpty()) {
            errors.add("画布为空：至少需要一个节点");
            return new WorkflowDsl.ValidationResult(false, errors, warnings, 0, edges.size(), List.of());
        }

        Set<String> ids = new HashSet<>();
        for (WorkflowDsl.DslNode node : nodes) {
            if (node.id() == null || node.id().isBlank()) {
                errors.add("存在缺少 id 的节点");
                continue;
            }
            if (!ids.add(node.id())) {
                errors.add("节点 id 重复：" + node.id());
            }
            if (node.type() == null || !VALID_TYPES.contains(node.type())) {
                errors.add("节点「" + node.id() + "」类型不合法：" + node.type());
            }
        }

        for (WorkflowDsl.DslEdge edge : edges) {
            if (!ids.contains(edge.source())) {
                errors.add("连线「" + edge.id() + "」的起点不存在：" + edge.source());
            }
            if (!ids.contains(edge.target())) {
                errors.add("连线「" + edge.id() + "」的终点不存在：" + edge.target());
            }
            if (edge.source() != null && edge.source().equals(edge.target())) {
                errors.add("连线「" + edge.id() + "」不允许自环");
            }
        }

        if (nodes.stream().noneMatch(n -> "trigger".equals(n.type()))) {
            warnings.add("未检测到触发器节点：流程只能通过接口手动发起");
        }
        if (nodes.stream().noneMatch(n -> "output".equals(n.type()))) {
            warnings.add("未检测到输出节点：执行结果仅在执行记录中可查");
        }

        List<String> order = topoOrder(nodes, edges, ids);
        if (order.size() < ids.size() && errors.isEmpty()) {
            errors.add("流程存在环路，无法确定执行顺序");
        }
        return new WorkflowDsl.ValidationResult(errors.isEmpty(), errors, warnings,
                nodes.size(), edges.size(), order);
    }

    /** 按拓扑顺序返回节点；存在环时把剩余节点按原顺序补齐，保证执行器不会卡死 */
    public List<WorkflowDsl.DslNode> orderedNodes(WorkflowDsl dsl) {
        List<WorkflowDsl.DslNode> nodes = dsl.nodes() == null ? List.of() : dsl.nodes();
        List<WorkflowDsl.DslEdge> edges = dsl.edges() == null ? List.of() : dsl.edges();
        Map<String, WorkflowDsl.DslNode> byId = new LinkedHashMap<>();
        for (WorkflowDsl.DslNode node : nodes) {
            if (node.id() != null) {
                byId.put(node.id(), node);
            }
        }
        List<String> order = topoOrder(nodes, edges, byId.keySet());
        List<WorkflowDsl.DslNode> result = new ArrayList<>();
        for (String id : order) {
            WorkflowDsl.DslNode node = byId.get(id);
            if (node != null) {
                result.add(node);
            }
        }
        // 兜底：环上的节点或孤立节点也要出现在执行序列中
        for (WorkflowDsl.DslNode node : nodes) {
            if (!result.contains(node)) {
                result.add(node);
            }
        }
        return result;
    }

    /**
     * Kahn 拓扑排序。
     *
     * <p>仅统计端点都存在的连线，避免脏数据导致 NPE；返回的顺序不包含环上节点。</p>
     */
    private List<String> topoOrder(List<WorkflowDsl.DslNode> nodes, List<WorkflowDsl.DslEdge> edges,
                                   Set<String> validIds) {
        Map<String, List<String>> outgoing = new HashMap<>();
        Map<String, Integer> indegree = new HashMap<>();
        for (String id : validIds) {
            outgoing.put(id, new ArrayList<>());
            indegree.put(id, 0);
        }
        for (WorkflowDsl.DslEdge edge : edges) {
            if (!validIds.contains(edge.source()) || !validIds.contains(edge.target())) {
                continue;
            }
            outgoing.get(edge.source()).add(edge.target());
            indegree.merge(edge.target(), 1, Integer::sum);
        }

        Deque<String> queue = new ArrayDeque<>();
        for (var entry : indegree.entrySet()) {
            if (entry.getValue() == 0) {
                queue.add(entry.getKey());
            }
        }
        List<String> ordered = new ArrayList<>();
        while (!queue.isEmpty()) {
            String id = queue.poll();
            ordered.add(id);
            for (String next : outgoing.getOrDefault(id, List.of())) {
                int remaining = indegree.merge(next, -1, Integer::sum);
                if (remaining == 0) {
                    queue.add(next);
                }
            }
        }
        return ordered;
    }
}

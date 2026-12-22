package com.omnisynth.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.BizException;
import com.omnisynth.model.ModelDtos;
import com.omnisynth.model.ModelRouterService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 用一句话生成可编辑的工作流 DAG。
 *
 * <p>与「自主规划」旧实现的区别：旧实现是把目标交给任务运行时拆成待执行步骤计划，
 * 产出物是一次性任务、与单 Agent 执行重复；这里产出的是<b>流程资产</b>——画布上可继续
 * 增删节点、连线、发布上线的 DAG，用户拿到的是一条可复用的自动化流程。</p>
 *
 * <p>生成结果不直接落库，先回给前端预览；用户确认后走既有的工作流保存接口写库，
 * 避免模型幻觉产生一批垃圾流程。</p>
 */
@Service
public class WorkflowGeneratorService {

    private static final Logger log = LoggerFactory.getLogger(WorkflowGeneratorService.class);

    /** 与 WorkflowDslService 保持同一份允许类型，避免生成阶段就产出非法节点 */
    private static final Set<String> VALID_TYPES = Set.of(
            "trigger", "agent", "model", "tool", "control", "hitl", "output", "knowledge");

    /** 单次生成的节点上限：超过这个量级画布不可读，也让模型更容易漏字段 */
    private static final int MAX_NODES = 16;

    private final ModelRouterService modelRouterService;
    private final WorkflowDslService dslService;
    private final ObjectMapper objectMapper;

    public WorkflowGeneratorService(ModelRouterService modelRouterService,
                                    WorkflowDslService dslService,
                                    ObjectMapper objectMapper) {
        this.modelRouterService = modelRouterService;
        this.dslService = dslService;
        this.objectMapper = objectMapper;
    }

    /**
     * 根据自然语言目标生成工作流 DSL。
     *
     * @param goal       用户描述的目标/业务场景
     * @param name       期望的流程名称，为空时由模型从目标中提炼
     * @param modelRef   指定模型；为空走默认路由
     * @param maxNodes   节点数上限，防止画布过密
     */
    public Result generate(String goal, String name, String modelRef, int maxNodes) {
        if (goal == null || goal.isBlank()) {
            throw BizException.badRequest("请先描述要自动化的业务流程");
        }
        int limit = maxNodes <= 0 ? MAX_NODES : Math.min(maxNodes, MAX_NODES);

        ModelDtos.ChatResult result = modelRouterService.chat(
                modelRef, systemPrompt(limit), userPrompt(goal, name), List.of(), 0, 0.2, 6000);
        String raw = result.content() == null ? "" : result.content();

        WorkflowDsl dsl = parse(raw, goal, name);
        if (dsl == null) {
            String brief = raw.strip();
            if (brief.length() > 300) {
                brief = brief.substring(0, 300) + "…";
            }
            log.warn("工作流生成失败，模型输出无法解析：{}", brief);
            throw new BizException(500, "生成失败：模型未输出合法的流程结构，请把目标描述得更具体后重试");
        }

        // 用同一套 DSL 校验兜底：模型给的图必须能通过画布保存时的全部约束
        WorkflowDsl.ValidationResult validation = dslService.validate(dsl);
        if (!validation.valid()) {
            throw new BizException(500, "生成的流程未通过校验：" + String.join("；", validation.errors()));
        }
        // 画布侧允许缺触发器（提示只能手动发起），但自动生成必须产出完整闭环，
        // 否则用户拿到一张跑不起来的流程图，等于白生成
        String structural = requireWellFormed(dsl);
        if (structural != null) {
            throw new BizException(500, "生成的流程未通过校验：" + structural);
        }
        long tokens = result.usage() == null ? 0 : result.usage().totalTokens();
        return new Result(dsl, validation, tokens);
    }

    /* ============================================================
     * 提示词
     * ============================================================ */

    private String systemPrompt(int maxNodes) {
        return """
                你是企业自动化流程设计专家。请把用户描述的业务目标拆解成一张可直接执行的流程图（DAG）。

                输出要求：只输出一个 JSON 对象，不要任何解释文字、不要 Markdown 代码块围栏。

                JSON 结构：
                {
                  "name": "流程名称，12 字以内，动词开头",
                  "description": "一句话说明这条流程解决什么问题",
                  "nodes": [
                    {"id": "n1", "type": "trigger", "label": "手动触发", "config": {}},
                    {"id": "n2", "type": "agent",  "label": "收集需求", "config": {"instruction": "这一步要做什么"}},
                    {"id": "n3", "type": "output", "label": "输出结果", "config": {}}
                  ],
                  "edges": [
                    {"id": "e1", "source": "n1", "target": "n2", "label": ""},
                    {"id": "e2", "source": "n2", "target": "n3", "label": ""}
                  ]
                }

                节点类型只能是以下 8 种之一：
                - trigger：触发器，有且仅有一个，必须是流程起点，无入边
                - agent：智能体执行，config.instruction 写清该步的具体动作与产出
                - model：模型调用，用于纯生成类步骤（写作、总结、翻译）
                - tool：工具/接口调用，用于取数、发消息、写表等确定动作
                - knowledge：知识库检索，用于需要依据企业内部资料的步骤
                - control：条件分支或循环
                - hitl：人工确认节点，用于金额、对外发布等高风险动作前
                - output：输出交付，有且仅有一个，必须是流程终点，无出边

                硬性约束：
                1. 节点总数不超过 %d 个，宁可少而清晰，不要堆砌。
                2. 必须是无环图：任何连线都不允许形成回路。
                3. 除 trigger 外每个节点至少有一条入边；除 output 外每个节点至少有一条出边。
                4. 节点 id 与连线 id 全局唯一，建议用 n1/n2、e1/e2 递增编号。
                5. 每步 label 用动词短语，不超过 10 字，让人一眼看懂这步在干嘛。
                6. 涉及对外发布、付款、删除数据的步骤，前面加一个 hitl 节点。
                """.formatted(maxNodes);
    }

    private String userPrompt(String goal, String name) {
        StringBuilder builder = new StringBuilder("业务目标：").append(goal.strip());
        if (name != null && !name.isBlank()) {
            builder.append("\n流程名称请使用：").append(name.strip());
        }
        return builder.toString();
    }

    /* ============================================================
     * 解析
     * ============================================================ */

    /**
     * 生成场景下的结构硬约束：必须有唯一触发器与唯一输出，且所有节点连通。
     *
     * @return 不满足时返回可读原因，满足返回 null
     */
    private String requireWellFormed(WorkflowDsl dsl) {
        long triggers = dsl.nodes().stream().filter(n -> "trigger".equals(n.type())).count();
        if (triggers == 0) {
            return "缺少触发器节点";
        }
        if (triggers > 1) {
            return "触发器节点只能有一个，当前有 " + triggers + " 个";
        }
        long outputs = dsl.nodes().stream().filter(n -> "output".equals(n.type())).count();
        if (outputs == 0) {
            return "缺少输出节点";
        }
        // 连通性：从触发器出发必须能走到每个节点，否则存在永远执行不到的孤岛
        Map<String, List<String>> next = new LinkedHashMap<>();
        for (WorkflowDsl.DslEdge edge : dsl.edges()) {
            next.computeIfAbsent(edge.source(), k -> new ArrayList<>()).add(edge.target());
        }
        String start = dsl.nodes().stream()
                .filter(n -> "trigger".equals(n.type())).findFirst()
                .map(WorkflowDsl.DslNode::id).orElse(null);
        Set<String> seen = new java.util.HashSet<>();
        List<String> queue = new ArrayList<>();
        queue.add(start);
        while (!queue.isEmpty()) {
            String current = queue.remove(0);
            if (!seen.add(current)) {
                continue;
            }
            queue.addAll(next.getOrDefault(current, List.of()));
        }
        List<String> unreachable = dsl.nodes().stream().map(WorkflowDsl.DslNode::id)
                .filter(id -> !seen.contains(id)).toList();
        if (!unreachable.isEmpty()) {
            return "存在无法从触发器到达的节点：" + String.join("、", unreachable);
        }
        return null;
    }

    /** 从模型输出中提取 JSON 并转成 DSL；兼容模型擅自加的代码块围栏与前后废话 */
    private WorkflowDsl parse(String raw, String goal, String name) {
        String json = extractJson(raw);
        if (json == null) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(json);
            List<WorkflowDsl.DslNode> nodes = new ArrayList<>();
            JsonNode nodesNode = root.path("nodes");
            if (!nodesNode.isArray() || nodesNode.isEmpty()) {
                return null;
            }
            int index = 0;
            for (JsonNode node : nodesNode) {
                String type = node.path("type").asText("").trim().toLowerCase();
                if (!VALID_TYPES.contains(type)) {
                    continue;
                }
                String id = node.path("id").asText("").trim();
                if (id.isEmpty()) {
                    id = "n" + (index + 1);
                }
                String label = node.path("label").asText("").trim();
                if (label.isEmpty()) {
                    label = type;
                }
                // 坐标按竖向单列排布：生成结果只是初稿，用户可在画布上自由拖动
                nodes.add(new WorkflowDsl.DslNode(id, type, label, 320.0, 80.0 + index * 130.0,
                        toConfig(node.path("config"))));
                index++;
            }
            if (nodes.isEmpty()) {
                return null;
            }

            // 连线只保留两端都存在、且不自环的，避免模型给出悬空引用导致整张图校验失败
            Set<String> ids = nodes.stream().map(WorkflowDsl.DslNode::id).collect(java.util.stream.Collectors.toSet());
            List<WorkflowDsl.DslEdge> edges = new ArrayList<>();
            int edgeIndex = 0;
            for (JsonNode edge : root.path("edges")) {
                String source = edge.path("source").asText("").trim();
                String target = edge.path("target").asText("").trim();
                if (!ids.contains(source) || !ids.contains(target) || source.equals(target)) {
                    continue;
                }
                String edgeId = edge.path("id").asText("").trim();
                if (edgeId.isEmpty()) {
                    edgeId = "e" + (edgeIndex + 1);
                }
                edges.add(new WorkflowDsl.DslEdge(edgeId, source, target, edge.path("label").asText("")));
                edgeIndex++;
            }

            String dslName = name != null && !name.isBlank()
                    ? name.strip()
                    : root.path("name").asText("").strip();
            if (dslName.isEmpty()) {
                dslName = goal.strip();
                if (dslName.length() > 20) {
                    dslName = dslName.substring(0, 20);
                }
            }
            return new WorkflowDsl(dslName, "v1", nodes, edges);
        } catch (Exception e) {
            log.warn("工作流 JSON 解析失败：{}", e.getMessage());
            return null;
        }
    }

    /** 截取第一个 { 到最后一个 } 之间的内容，容忍模型输出前后的解释性文字 */
    private String extractJson(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        return raw.substring(start, end + 1);
    }

    private Map<String, Object> toConfig(JsonNode node) {
        if (node == null || node.isMissingNode() || !node.isObject()) {
            return new LinkedHashMap<>();
        }
        return objectMapper.convertValue(node, objectMapper.getTypeFactory()
                .constructMapType(LinkedHashMap.class, String.class, Object.class));
    }

    /** 生成结果：流程结构 + 校验结论 + 本次消耗，供前端预览与计量展示 */
    public record Result(WorkflowDsl dsl, WorkflowDsl.ValidationResult validation, long tokens) {
    }
}

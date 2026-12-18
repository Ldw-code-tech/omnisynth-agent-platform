package com.omnisynth.dispatch;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.chat.ChatDtos;
import com.omnisynth.chat.ChatService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.engine.ExecutionDtos;
import com.omnisynth.engine.ExecutionService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 调度任务执行编排。
 *
 * <p>ROLE 模式：直接复用 ChatService 发起真实智能体会话，结果回写任务；
 * DAG 模式：把节点绑定注入工作流入参，复用 ExecutionService 执行，
 * 异步轮询执行状态并幂等回写任务。两种模式都不复制智能体配置，
 * 不存在 mock 执行路径。</p>
 */
@Service
public class DispatchExecutionService {

    private static final Set<String> TERMINAL_STATUSES = Set.of("SUCCESS", "FAILED", "CANCELLED");

    private final DispatchService dispatchService;
    private final DispatchPermissionService permission;
    private final ChatService chatService;
    private final ExecutionService executionService;
    private final AgentRepository agentRepository;
    private final TaskExecutor taskExecutor;
    private final ObjectMapper objectMapper;

    public DispatchExecutionService(DispatchService dispatchService,
                                    DispatchPermissionService permission,
                                    ChatService chatService,
                                    ExecutionService executionService,
                                    AgentRepository agentRepository,
                                    @Qualifier("engineExecutor") TaskExecutor taskExecutor,
                                    ObjectMapper objectMapper) {
        this.dispatchService = dispatchService;
        this.permission = permission;
        this.chatService = chatService;
        this.executionService = executionService;
        this.agentRepository = agentRepository;
        this.taskExecutor = taskExecutor;
        this.objectMapper = objectMapper;
    }

    /** 统一执行入口：按任务模式分派到角色执行或工作流执行 */
    public DispatchDtos.RunResult run(String taskId) {
        DispatchTaskEntity task = dispatchService.requireTask(taskId);
        permission.requireManage(permission.requireProjectForTask(task));
        if (Set.of("review", "done", "cancelled").contains(task.getStatus())) {
            throw BizException.conflict("当前任务状态不可执行：" + task.getStatus());
        }
        return "DAG".equals(task.getMode()) ? runDag(task) : runRole(task);
    }

    /**
     * 角色分工模式：以项目智能体身份发起真实会话。
     * 若负责人是同事，则返回人工处理提示，不伪造执行结果。
     */
    private DispatchDtos.RunResult runRole(DispatchTaskEntity task) {
        if ("USER".equals(task.getAssigneeType())) {
            return new DispatchDtos.RunResult(null, "MANUAL",
                    "任务已指派给同事，请在任务详情中确认处理结果");
        }
        AgentEntity agent = agentRepository.findById(task.getAssigneeId())
                .orElseThrow(() -> BizException.notFound("智能体不存在：" + task.getAssigneeId()));
        if (agent.getTenantId() != null && !agent.getTenantId().isBlank()
                && !agent.getTenantId().equals(task.getTenantId())) {
            throw new BizException(403, "智能体不属于当前租户");
        }
        if (!"已上线".equals(agent.getStatus())) {
            throw BizException.conflict("智能体未上架，无法执行任务：" + agent.getStatus());
        }
        ChatService.AgentConfig config = chatService.loadAgentConfig(agent.getId());
        ChatDtos.SessionView session = chatService.create(new ChatDtos.SessionRequest(
                agent.getId(), config.name(), "调度任务：" + task.getTitle(),
                config.modelId(), config.knowledgeIds()));

        dispatchService.markExecutionStarted(task.getId(), session.id());
        String content = buildRoleInput(task);
        // 派单执行不带工作空间：@ 引用解析关闭，输入按普通文本处理（T-M1-11 的口径）
        ChatDtos.ReplyView reply = chatService.send(session.id(),
                new ChatDtos.SendRequest(content, null, null));
        String replyText = reply == null || reply.message() == null ? "" : reply.message().content();
        String evidence = write(Map.of(
                "sessionId", session.id(),
                "modelId", config.modelId() == null ? "" : config.modelId(),
                "tokens", reply == null ? 0 : reply.tokens()));
        dispatchService.markExecutionFinished(task.getId(), "review", replyText, evidence);
        return new DispatchDtos.RunResult(session.id(), "SUCCESS", "智能体已回复，等待人工验收");
    }

    /** 组装发给智能体的任务输入，保留原始 payload，便于追溯 */
    private String buildRoleInput(DispatchTaskEntity task) {
        StringBuilder builder = new StringBuilder();
        builder.append("【调度任务】").append(task.getTitle()).append('\n');
        if (task.getRoleCode() != null && !task.getRoleCode().isBlank()) {
            builder.append("【分工角色】").append(task.getRoleCode()).append('\n');
        }
        if (task.getPayloadJson() != null && !task.getPayloadJson().isBlank()) {
            builder.append("【任务输入】").append(task.getPayloadJson()).append('\n');
        }
        return builder.toString();
    }

    /**
     * DAG 模式：节点绑定作为入参传给现有工作流引擎。
     * 工作流本身不被修改，执行完成后异步回写任务结果。
     */
    private DispatchDtos.RunResult runDag(DispatchTaskEntity task) {
        List<DispatchNodeBindingEntity> bindings = dispatchService.requireBindings(task.getId());
        if (bindings.isEmpty()) {
            throw BizException.badRequest("DAG 任务必须至少绑定一个工作流节点");
        }
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("taskId", task.getId());
        input.put("title", task.getTitle());
        input.put("payload", parseObject(task.getPayloadJson()));
        List<Map<String, Object>> mappedNodes = new ArrayList<>();
        for (DispatchNodeBindingEntity binding : bindings) {
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("nodeId", binding.getNodeId());
            node.put("agentId", binding.getAgentId());
            node.put("roleCode", binding.getRoleCode());
            node.put("inputMap", parseObject(binding.getInputMapJson()));
            mappedNodes.add(node);
        }
        input.put("agentBindings", mappedNodes);

        ExecutionDtos.ExecutionDto execution = executionService.run(
                task.getWorkflowId(), new ExecutionDtos.RunRequest(input, "智能体调度中心"));
        dispatchService.markExecutionStarted(task.getId(), execution.id());

        String actor = ActorContext.get();
        String taskId = task.getId();
        String executionId = execution.id();
        taskExecutor.execute(() -> pollExecution(taskId, executionId, actor));
        return new DispatchDtos.RunResult(execution.id(), "RUNNING", "工作流已启动，执行进度可在任务详情查看");
    }

    /** 异步轮询工作流终态并幂等回写，失败留痕不随主事务回滚 */
    private void pollExecution(String taskId, String executionId, String actor) {
        ActorContext.set(actor);
        try {
            for (int attempt = 0; attempt < 90; attempt++) {
                ExecutionDtos.ExecutionDto detail = executionService.detail(executionId);
                if (detail != null && TERMINAL_STATUSES.contains(detail.status())) {
                    finishExecution(taskId, executionId, detail);
                    return;
                }
                Thread.sleep(2000L);
            }
            dispatchService.markExecutionFinished(taskId, "blocked",
                    "工作流执行超时，请到执行记录中排查", write(Map.of("executionId", executionId)));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            dispatchService.markExecutionFinished(taskId, "blocked",
                    "工作流执行被中断", write(Map.of("executionId", executionId)));
        } catch (Exception error) {
            dispatchService.markExecutionFinished(taskId, "blocked",
                    "工作流执行异常：" + error.getMessage(), write(Map.of("executionId", executionId)));
        } finally {
            ActorContext.clear();
        }
    }

    private void finishExecution(String taskId, String executionId, ExecutionDtos.ExecutionDto detail) {
        String status = "SUCCESS".equals(detail.status()) ? "review" : "blocked";
        String summary = "SUCCESS".equals(detail.status())
                ? "工作流执行成功，等待人工验收"
                : "工作流执行" + detail.statusText() + "：" + (detail.errorMessage() == null ? "" : detail.errorMessage());
        ExecutionDtos.ReplayView replay = executionService.replay(executionId);
        String evidence = write(Map.of(
                "executionId", executionId,
                "status", detail.status(),
                "nodes", replay == null ? List.of() : replay.nodes()));
        dispatchService.markExecutionFinished(taskId, status, summary, evidence);
    }

    private Map<String, Object> parseObject(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {
            });
        } catch (Exception e) {
            return Map.of("raw", json);
        }
    }

    private String write(Object value) {
        try {
            return objectMapper.writeValueAsString(value == null ? Map.of() : value);
        } catch (Exception e) {
            return "{}";
        }
    }
}

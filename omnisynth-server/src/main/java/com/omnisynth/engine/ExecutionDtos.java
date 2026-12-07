package com.omnisynth.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.omnisynth.workflow.WorkflowDsl;

import java.util.List;
import java.util.Map;

/**
 * 运行引擎对外 DTO 集合。
 */
public final class ExecutionDtos {

    private ExecutionDtos() {
    }

    /** 发起工作流：input 为业务入参，trigger 可覆盖触发器类型 */
    public record RunRequest(Map<String, Object> input, String trigger) {
    }

    /** 编辑器内联试运行：直接提交画布 DSL，不要求先保存 */
    public record InlineRunRequest(String name, WorkflowDsl dsl, Map<String, Object> input) {
    }

    /** 人工确认决策 */
    public record ResumeRequest(boolean approved, String opinion) {
    }

    /** 节点运行态 */
    public record NodeDto(
            String nodeId,
            String nodeType,
            String label,
            int seq,
            String status,
            String startedAt,
            String finishedAt,
            long durationMs,
            int retryCount,
            String errorMessage
    ) {
    }

    /** 当前 HITL 待办摘要 */
    public record HitlDto(
            String taskId,
            String nodeId,
            String title,
            String workflowName,
            String applicant,
            String risk,
            String createdAt,
            String deadline,
            String payload,
            String status,
            String opinion
    ) {
    }

    /** 执行详情：前端画布、我的任务、执行记录抽屉共用 */
    public record ExecutionDto(
            String id,
            String workflowId,
            String workflowName,
            String status,
            String statusText,
            String trigger,
            String initiator,
            String currentNodeId,
            String currentNodeLabel,
            int progress,
            int totalNodes,
            int finishedNodes,
            String startedAt,
            String finishedAt,
            long durationMs,
            String errorMessage,
            List<NodeDto> nodes,
            HitlDto hitl
    ) {
    }

    /** 回放节点：在节点运行态基础上补上节点输出，便于复盘 */
    public record ReplayNode(
            String nodeId,
            String nodeType,
            String label,
            int seq,
            String status,
            String startedAt,
            String finishedAt,
            long durationMs,
            int retryCount,
            String errorMessage,
            JsonNode output
    ) {
    }

    /** 执行回放：冻结的 DSL 快照 + 按序节点轨迹 */
    public record ReplayView(
            String executionId,
            String workflowId,
            String workflowName,
            String status,
            String initiator,
            String startedAt,
            String finishedAt,
            long durationMs,
            JsonNode dsl,
            List<ReplayNode> nodes
    ) {
    }
}

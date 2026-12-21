package com.omnisynth.dispatch;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

/**
 * 智能体调度中心接口模型。
 *
 * <p>使用 Java record 保持不可变，字段与前端 TypeScript DTO 一一对应；
 * 形象相关字段只传编码，不传图片内容，便于后续扩展整套 IP。</p>
 */
public final class DispatchDtos {

    private DispatchDtos() {
    }

    /** 广场可选智能体（仅已上线） */
    public record AgentOption(
            String id, String name, String domain, String groupName, String form,
            String description, List<String> capabilities, String workflowId,
            String avatarSeries, String avatarShape, String avatarPalette,
            int avatarSeed, String avatarHash) {
    }

    /** 项目列表/详情视图 */
    public record ProjectView(
            String id, String name, String description, String ownerId, String goalJson,
            int goalVersion, String status, int memberCount, int agentCount, int taskCount,
            String myRole, String createdAt, String updatedAt) {
    }

    public record SaveProjectRequest(
            @NotBlank @Size(max = 120) String name,
            @Size(max = 500) String description,
            String goalJson) {
    }

    public record MemberView(String id, String projectId, String userId, String role, String createdAt) {
    }

    public record SaveMembersRequest(List<String> userIds, String role) {
    }

    public record AddAgentRequest(
            @NotBlank String agentId,
            @NotBlank @Size(max = 80) String roleName,
            @Size(max = 500) String responsibility,
            String avatarSeries,
            String avatarShape,
            String avatarPalette,
            Integer avatarSeed) {
    }

    /** 项目智能体池视图 */
    public record ProjectAgentView(
            String id, String projectId, String agentId, String agentName, String domain,
            String description, List<String> capabilities, String roleName, String responsibility,
            String status, String avatarSeries, String avatarShape, String avatarPalette,
            int avatarSeed, String avatarHash) {
    }

    public record CreateTaskRequest(
            @NotBlank @Size(max = 200) String title,
            String payloadJson,
            String mode,
            String assigneeType,
            String assigneeId,
            String roleCode,
            List<String> dependsOn,
            String workflowId,
            String nodeId,
            /* T-M7-03：定时调度配置，全部为空即手动任务 */
            String scheduleType,
            String cronExpression,
            Long intervalSeconds,
            String runAt,
            Boolean scheduleEnabled,
            String targetType,
            String skillId,
            String workspaceId,
            String scheduleZone) {

        /** 下发到执行器的目标类型：未显式指定时按任务模式推断 */
        public String effectiveTargetType() {
            if (targetType != null && !targetType.isBlank()) {
                return targetType.toUpperCase();
            }
            return "DAG".equalsIgnoreCase(mode) ? "WORKFLOW" : "AGENT";
        }
    }

    /** 任务载荷解析请求：自然语言描述 + 可选标题与模型（为空时用平台默认模型） */
    public record ParsePayloadRequest(
            @NotBlank @Size(max = 4000) String text,
            @Size(max = 200) String title,
            String modelId) {
    }

    /** 任务载荷解析结果：结构化载荷 JSON、所用模型与解析摘要 */
    public record PayloadParseResult(String payloadJson, String modelName, String summary) {
    }

    /** 任务视图（含 T-M7-03 调度字段，前端列表页据此展示启停与下次执行时间） */
    public record TaskView(
            String id, String projectId, String parentId, String title, String payloadJson,
            String mode, String assigneeType, String assigneeId, String assigneeName,
            String roleCode, List<String> dependsOn, String status, String workflowId,
            String executionId, String nodeId, String acceptJson, String createdBy,
            String createdAt, String updatedAt,
            String scheduleType, String cronExpression, Long intervalSeconds, String runAt,
            Boolean scheduleEnabled, String nextFireAt, String lastFireAt, int retryCount,
            String targetType, String skillId, String workspaceId, String scheduleZone) {
    }

    /** 调度预览请求：保存前先看 5 次执行时间，避免表达式写错 */
    public record SchedulePreviewRequest(
            @NotBlank String scheduleType,
            String cronExpression,
            Long intervalSeconds,
            String runAt,
            String scheduleZone,
            Integer count) {
    }

    /** 调度预览结果 */
    public record SchedulePreviewView(List<String> fireTimes, String nextFireAt, String zone) {
    }

    /** 调度开关请求 */
    public record ScheduleToggleRequest(@NotBlank String action) {
    }

    public record TransitionRequest(@NotBlank String status, String opinion) {
    }

    public record DelegateRequest(
            @NotBlank String assigneeType, @NotBlank String assigneeId,
            @Size(max = 2000) String content) {
    }

    public record CommentRequest(
            @NotBlank @Size(max = 2000) String content,
            String visibility,
            List<String> mentions) {
    }

    /** 任务事件视图，前端据此渲染群聊/委派/流转时间线 */
    public record EventView(
            String id, String taskId, String type, String actorType, String actorId,
            String actorName, String content, String evidenceJson, String visibility,
            String createdAt) {
    }

    public record NodeBindingItem(
            @NotBlank String nodeId, @NotBlank String agentId, String roleCode,
            Map<String, Object> inputMap, Map<String, Object> outputMap) {
    }

    public record SaveNodeBindingsRequest(
            @NotBlank String workflowId, List<NodeBindingItem> bindings) {
    }

    public record NodeBindingView(
            String id, String workflowId, String nodeId, String agentId,
            String roleCode, Map<String, Object> inputMap, Map<String, Object> outputMap, int orderNo) {
    }

    /** 阶段验收：必须带证据，避免空口验收 */
    public record AcceptStageRequest(
            @NotBlank String stage, @NotBlank String evidence, String opinion) {
    }

    /** 任务验收 */
    public record AcceptTaskRequest(@NotBlank String evidence, String opinion) {
    }

    /** 运行任务返回结果 */
    public record RunResult(String executionId, String status, String message) {
    }

    /* ---------------- 多智能体自主委派（T-M14） ---------------- */

    /** 启动多智能体运行：mode 取 GROUP / SUPERVISOR，rootAgentId 缺省用任务负责人 */
    public record StartRunRequest(String mode, String rootAgentId) {
    }

    /** 委派台账单条视图 */
    public record DelegationView(String id, Integer batchNo, Integer depth,
                                 String fromAgentId, String fromAgentName,
                                 String toAgentId, String toAgentName, String status,
                                 String resultText, Integer tokens, String errorMessage) {
    }

    /** 多智能体运行视图 */
    public record RunView(String id, String taskId, String projectId, String mode,
                          String rootAgentId, String rootAgentName, String status,
                          Integer batchSeq, Integer stallCount, Integer maxDepth, Integer maxAgents,
                          String summary, List<DelegationView> delegations) {
    }
}

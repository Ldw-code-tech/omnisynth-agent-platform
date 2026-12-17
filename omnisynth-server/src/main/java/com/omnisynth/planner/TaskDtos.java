package com.omnisynth.planner;

import java.util.List;

/**
 * M2 任务运行时的对外 DTO 集合（T-M2-01 / T-M2-03 / T-M2-06）。
 *
 * <p>全部使用 Java record 承载，字段命名与前端 camelCase 完全一致，
 * 不做二次映射。任务详情与步骤视图直接在 Controller 层返回，
 * 避免与一期 {@code ExecutionDtos} 混淆（一期是工作流视角，这里是任务视角）。</p>
 */
public final class TaskDtos {

    private TaskDtos() {
    }

    /* ============================================================
     * 请求体
     * ============================================================ */

    /**
     * 新建任务请求（只做规划，不执行）。
     *
     * @param goal         任务目标（自然语言，必填）
     * @param workspaceId  指定工作空间；为空时自动创建任务专属空间
     * @param modelRef     规划用模型引用；为空走默认模型路由
     * @param maxSteps     最大步数（控制闸，为空取默认 20）
     * @param tokenBudget  Token 预算（控制闸，为空取默认 200000）
     * @param timeoutSeconds 超时秒数（控制闸，为空取默认 1800）
     * @param outputFormat   产物输出格式（md/txt/json/html/docx/xlsx/pptx/pdf，为空由工具默认 Markdown）
     * @param agentId        绑定的智能体 ID（为空表示平台通用规划；仅已上线/灰度中可绑定）
     */
    public record CreateTaskRequest(String goal,
                                    String workspaceId,
                                    String modelRef,
                                    Integer maxSteps,
                                    Long tokenBudget,
                                    Integer timeoutSeconds,
                                    String outputFormat,
                                    String agentId) {
    }

    /** 智能体自动推荐结果（agentId 为空表示没有匹配到合适的智能体） */
    public record AgentRecommendView(String agentId, String agentName, String reason) {
    }

    /**
     * 计划干预请求（T-M2-03）。
     *
     * <p>三种干预方式共用一个请求体，按字段是否为空分派：</p>
     * <ul>
     *   <li>{@code action=UPDATE}：用 {@code steps} 整体覆盖步骤（修改内容/依赖/参数）；</li>
     *   <li>{@code action=REORDER}：只用 {@code order} 调整顺序（其余保持不变）；</li>
     *   <li>{@code action=CONFIRM}：确认计划，进入可执行状态。</li>
     * </ul>
     */
    public record PlanEditRequest(String action,
                                  List<TaskPlan.PlanStep> steps,
                                  List<String> order,
                                  String comment) {
    }

    /** 启动执行请求（计划确认后执行；可指定从第几步开始用于断点续跑 T-M2-13） */
    public record StartTaskRequest(Integer fromSeq) {
    }

    /** 人工确认结论（T-M2-08，复用一期 HITL 语义） */
    public record TaskHitlDecision(boolean approved, String opinion) {
    }

    /**
     * 阶段重跑请求（T-M2-11）。
     *
     * <p>{@code phase} 与 {@code stepId} 二选一：按阶段名重跑更符合「重跑当前阶段」的
     * 业务语义，按步骤 ID 重跑用于用户已经精确定位到某一步的场景。</p>
     */
    public record RerunStageRequest(String phase, String stepId, String reason) {
    }

    /** 派生分支请求（T-M2-12） */
    public record BranchTaskRequest(Integer fromSeq, String title) {
    }

    /** 批量删除任务入参 */
    public record BatchDeleteRequest(List<String> ids) {
    }

    /** 批量删除结果：deletedIds 实际删除的任务，skippedIds 因执行中/不可见被跳过的任务 */
    public record BatchDeleteResult(int deletedCount, List<String> deletedIds, List<String> skippedIds) {
    }

    /**
     * 分支血缘视图（T-M2-12）。
     *
     * <p>父任务详情里用这张表展示「这个任务派生了哪些分支、各自跑到哪一步」，
     * {@code branchFromSeq} 就是分叉点，配合父任务的步骤列表即可还原血缘。</p>
     */
    public record BranchView(String taskId,
                             String title,
                             String goal,
                             String status,
                             String statusText,
                             Integer branchFromSeq,
                             String startedAt) {
    }

    /** 产物下载请求（T-M2-10） */
    public record DeliverRequest(String fileName, String content, String contentFormat) {
    }

    /* ============================================================
     * 响应视图
     * ============================================================ */

    /** 步骤视图：由 {@code os_execution_node} 一行 + 计划定义合并而来 */
    public record StepView(String stepId,
                           String nodeId,
                           int seq,
                           String title,
                           String detail,
                           String stepType,
                           String toolName,
                           List<String> dependsOn,
                           String phase,
                           boolean risky,
                           String status,
                           String statusText,
                           long durationMs,
                           int retryCount,
                           String output,
                           String errorMessage,
                           String startedAt,
                           String finishedAt,
                           /* ---- T-M2-09 失败处理可见性 ---- */
                           boolean degraded,
                           String degradeType,
                           String degradeReason,
                           boolean degradeSucceeded,
                           /* ---- T-M2-10 产物交付 ---- */
                           List<ArtifactView> artifacts) {
    }

    /** 任务视图：任务列表与详情统一返回该结构 */
    public record TaskView(String id,
                           String goal,
                           String summary,
                           String status,
                           String statusText,
                           String planStatus,
                           String triggerType,
                           String initiator,
                           int progress,
                           int totalSteps,
                           int finishedSteps,
                           boolean taskMode,
                           String workspaceId,
                           String outputFormat,
                           String agentId,
                           String agentName,
                           String parentExecutionId,
                           int branchFromSeq,
                           long usedTokens,
                           long tokenBudget,
                           int maxSteps,
                           int timeoutSeconds,
                           String stopReason,
                           String errorMessage,
                           String startedAt,
                           String finishedAt,
                           String currentNodeLabel,
                           String hitlStepId,
                           boolean cancelRequested,
                           List<StepView> steps) {
    }

    /** 产物清单视图（T-M2-10 一键下载入口） */
    public record ArtifactView(String stepId,
                               String stepTitle,
                               String fileName,
                               String path,
                               long size,
                               String downloadUrl) {
    }

    /**
     * 控制闸快照（T-M2-07）：把「还剩多少额度」实时回给前端，
     * 让用户在触顶前就能看到预算逼近。
     */
    public record BudgetView(int maxSteps,
                             int usedSteps,
                             long tokenBudget,
                             long usedTokens,
                             int timeoutSeconds,
                             long elapsedSeconds,
                             boolean exhausted,
                             String exhaustedReason) {
    }
}

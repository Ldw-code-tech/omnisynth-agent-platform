package com.omnisynth.observe;

/**
 * 可观测中心 DTO（T-M10-03 / T-M10-05）。
 *
 * <p>与既有约定一致：DTO 用嵌套 record 集中声明，不散落多个文件。</p>
 */
public final class ObserveDtos {

    private ObserveDtos() {
    }

    /**
     * 一次调用的 trace 明细。
     *
     * @param stepId   节点 / 步骤 ID
     * @param label    步骤名称
     * @param type     调用类型：model / tool / skill / knowledge / deliver / control
     * @param target   模型名 / 工具名 / 技能别名 / 知识库 ID
     * @param status   步骤状态
     * @param input    入参摘要
     * @param output   出参摘要
     * @param error    失败原因
     * @param traceId  调用链 ID
     * @param latencyMs 耗时（毫秒）
     * @param startedAt 开始时间
     */
    public record TraceStep(String stepId, String label, String type, String target, String status,
                            String input, String output, String error, String traceId,
                            long latencyMs, long promptTokens, long completionTokens, String startedAt) {
    }

    /**
     * 一次执行（任务 / 工作流 / 会话）的 trace 视图。
     *
     * @param id        执行 ID
     * @param name      执行名称 / 目标
     * @param kind      维度：task / workflow
     * @param status    执行状态
     * @param tenantId  租户
     * @param userId    发起人
     * @param agentId   智能体
     * @param startedAt 开始时间
     * @param durationMs 总耗时
     * @param totalTokens 总 Token
     * @param steps     步骤明细（时间轴 + 调用树的数据源）
     */
    public record TraceRun(String id, String name, String kind, String status, String tenantId,
                           String userId, String agentId, String startedAt, long durationMs,
                           long totalTokens, java.util.List<TraceStep> steps) {
    }

    /** 成本归因汇总行：某一维度对象在账期内的调用与 Token */
    public record CostRow(String dimension, String dimensionId, long calls, long tokens) {
    }

    /** 成本看板：账期 + 各维度汇总 */
    public record CostSummary(String period, long totalCalls, long totalTokens,
                              java.util.List<CostRow> rows) {
    }

    /** 告警订阅状态 */
    public record SubscriptionView(String topic, boolean subscribed, String description) {
    }
}

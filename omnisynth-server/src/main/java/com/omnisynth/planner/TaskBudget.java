package com.omnisynth.planner;

/**
 * 任务控制闸配置（T-M2-07 的数据载体，随 T-M2-01 落库）。
 *
 * <p>三道闸的取舍：</p>
 * <ul>
 *   <li><b>最大步数</b>：防止 Planner 拆出无限步骤，或模型反复「再来一步」；
 *       步数是硬性上限，超限立即停止并汇报，不做软性放行；</li>
 *   <li><b>Token 预算</b>：单次任务的模型消耗上限，累计值由
 *       {@code os_execution.used_tokens} 承载，每次模型调用后回写。</li>
 * </ul>
 *
 * <p>任一闸门触顶都必须「停止 + 写入明确结论」（{@code stop_reason}），
 * 这是 T-M2-07 的验收口径 —— 不允许静默中断、不允许状态停在 RUNNING。</p>
 * <p>原「超时上限」闸已取消强制终止（不再参与判定），{@code timeoutSeconds}
 * 字段保留只为兼容历史任务的 budget_json 与接口结构。</p>
 *
 * @param maxSteps       最大步数
 * @param tokenBudget    Token 预算上限
 * @param timeoutSeconds 超时上限（秒，已不参与判定，仅保留兼容）
 */
public record TaskBudget(int maxSteps, long tokenBudget, int timeoutSeconds) {

    /** 默认最大步数：20 步足够覆盖「检索 → 分析 → 生成 → 交付」的常规任务 */
    public static final int DEFAULT_MAX_STEPS = 20;
    /** 默认 Token 预算：20 万 token，约等于数十轮常规模型调用 */
    public static final long DEFAULT_TOKEN_BUDGET = 200_000L;
    /** 默认超时：30 分钟 */
    public static final int DEFAULT_TIMEOUT_SECONDS = 1_800;

    /** 兜底配置：请求未指定控制闸时使用 */
    public static TaskBudget defaults() {
        return new TaskBudget(DEFAULT_MAX_STEPS, DEFAULT_TOKEN_BUDGET, DEFAULT_TIMEOUT_SECONDS);
    }

    /**
     * 归一化：任何非法值（null / 0 / 负数）一律回落默认值，
     * 并给一个上限保护，防止调用方传入极端值让控制闸形同虚设。
     */
    public static TaskBudget of(Integer maxSteps, Long tokenBudget, Integer timeoutSeconds) {
        TaskBudget base = defaults();
        int steps = maxSteps == null || maxSteps <= 0 ? base.maxSteps() : Math.min(maxSteps, 200);
        long tokens = tokenBudget == null || tokenBudget <= 0 ? base.tokenBudget() : Math.min(tokenBudget, 20_000_000L);
        int timeout = timeoutSeconds == null || timeoutSeconds <= 0 ? base.timeoutSeconds() : Math.min(timeoutSeconds, 24 * 3600);
        return new TaskBudget(steps, tokens, timeout);
    }
}

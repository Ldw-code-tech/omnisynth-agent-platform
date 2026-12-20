package com.omnisynth.planner;

import com.omnisynth.common.BizException;
import com.omnisynth.engine.ExecutionEntity;
import com.omnisynth.engine.ExecutionNodeEntity;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 任务控制闸（T-M2-07）。
 *
 * <h3>为什么需要独立的闸门组件</h3>
 * <p>步数 / Token 闸门的判定要出现在三个不同时机：
 * 启动前预检、每步执行前、每次模型调用后。如果判定逻辑散落在
 * {@link TaskExecutor} 各处，很容易出现「某个入口漏判」的漏洞 ——
 * 例如只在启动时检查步数，续跑时步数已经变了却没人管。</p>
 * <p>因此把「读配置 + 算用量 + 判触顶 + 出结论」四件事收敛到本类，
 * 让执行器在任何时点都只是问一句「还能不能继续」，判定口径永远一致。</p>
 *
 * <h3>闸门语义</h3>
 * <table border="1">
 *   <tr><th>闸门</th><th>计量口径</th><th>触顶时机</th></tr>
 *   <tr><td>最大步数</td><td>本次要执行的步骤数（排除断点前的已完成步骤）</td><td>启动前预检</td></tr>
 *   <tr><td>Token 预算</td><td>{@code os_execution.used_tokens} 累计值</td><td>启动前 + 每次模型调用后</td></tr>
 *   <tr><td>墙钟超时</td><td>{@code started_at} 到当前的秒数</td><td>每步开始前 + 工具调用前后</td></tr>
 * </table>
 *
 * <h3>超时闸为什么不打断工具调用本身</h3>
 * <p>曾经的实现只在步骤边界检查超时，于是「卡在某次 HTTP 抓取」的任务永远走不到检查点；
 * 反过来若在步骤边界无脑终止，又会误杀「等人工确认」「排队等模型配额」这类正常等待。
 * 现在的口径是：</p>
 * <ol>
 *   <li><b>等待型步骤不计时</b>：任务停在 WAITING_HITL 期间 {@code started_at} 被平移，
 *       人工确认耗时不进超时账（见 {@code TaskExecutionState#escalateToHuman} 的旁路补偿）；</li>
 *   <li><b>工具调用前后都查</b>：执行器在单次工具调用返回后立即复查一次，
 *       卡住的调用一旦返回就会被判定，不会拖到下一步；</li>
 *   <li><b>触顶即收口</b>：判定为超时后由执行器写入 stop_reason 并把任务置 FAILED，
 *       步骤流里能直接看到「因超时停止」。</li>
 * </ol>
 *
 * <h3>触顶处理原则</h3>
 * <p>「停止 + 写明结论」，绝不静默中断。所有触顶统一产生一个
 * {@link BudgetVerdict}，由执行器写入 {@code stop_reason} 并把任务置为
 * FAILED，前端据此展示「为什么停的、停在哪一闸」。</p>
 * <p>注意：触顶是<b>正常的业务终止</b>，不是代码异常。所以这里返回判定结果
 * 而不是直接抛异常，只有「启动前就已触顶、一步都跑不了」这种不允许启动的场景
 * 才用 {@link #requireStartable} 抛出 409。</p>
 */
@Component
public class TaskBudgetGuard {

    /** 累计用量的读取口径：优先节点行耗时之和，拿不到就退回墙钟 */
    private final TaskStore taskStore;

    public TaskBudgetGuard(TaskStore taskStore) {
        this.taskStore = taskStore;
    }

    /* ============================================================
     * 判定结果
     * ============================================================ */

    /**
     * 控制闸判定结果。
     *
     * @param exhausted 是否已触顶（true 表示必须停止）
     * @param gate      触顶的闸门名称（STEP / TOKEN / TIMEOUT），未触顶为 null
     * @param reason    触顶原因（写入 stop_reason，前端直接展示）
     */
    public record BudgetVerdict(boolean exhausted, String gate, String reason) {

        /** 放行 */
        public static BudgetVerdict pass() {
            return new BudgetVerdict(false, null, null);
        }

        /** 触顶 */
        public static BudgetVerdict stop(String gate, String reason) {
            return new BudgetVerdict(true, gate, reason);
        }
    }

    /** 闸门名称常量：便于审计与前端按闸门做不同提示 */
    public static final String GATE_STEP = "STEP";
    public static final String GATE_TOKEN = "TOKEN";
    public static final String GATE_TIMEOUT = "TIMEOUT";

    /* ============================================================
     * 启动前预检
     * ============================================================ */

    /**
     * 启动前预检：一步都跑不了就直接拒绝启动（抛 409）。
     *
     * <p>与 {@link #check} 的区别：这里的结果是「启动即触顶」，
     * 属于用户可感知的配置错误，用业务异常让接口直接返回明确提示，
     * 而不是让任务先进入 RUNNING 再立刻 FAILED。</p>
     */
    public void requireStartable(ExecutionEntity task, TaskPlan plan, TaskBudget budget, int resumeSeq) {
        BudgetVerdict verdict = check(task, plan, budget, resumeSeq);
        if (verdict.exhausted()) {
            throw BizException.conflict(verdict.reason() + "，请调整控制闸配置或精简计划后重新发起");
        }
    }

    /* ============================================================
     * 运行时判定
     * ============================================================ */

    /**
     * 全量判定：按「步数 → Token → 超时」顺序依次检查，命中即返回。
     *
     * @param resumeSeq 断点续跑位点（排除此前已完成的步骤，避免重复计数）
     */
    public BudgetVerdict check(ExecutionEntity task, TaskPlan plan, TaskBudget budget, int resumeSeq) {
        BudgetVerdict stepVerdict = checkSteps(task, plan, budget, resumeSeq);
        if (stepVerdict.exhausted()) {
            return stepVerdict;
        }
        BudgetVerdict tokenVerdict = checkTokens(task, budget);
        if (tokenVerdict.exhausted()) {
            return tokenVerdict;
        }
        return checkTimeout(task, budget);
    }

    /**
     * 墙钟超时闸（T-M2-07）。
     *
     * <p>时间从 {@code started_at} 起算，{@code timeoutSeconds <= 0} 视为不限时
     * （自动跑批的默认口径）。判定只做比较、不抛异常，便于执行器在
     * 「步骤开始前」与「工具调用返回后」两处复用同一套结论。</p>
     */
    public BudgetVerdict checkTimeout(ExecutionEntity task, TaskBudget budget) {
        long limit = budget.timeoutSeconds();
        if (limit <= 0 || task == null || task.getStartedAt() == null) {
            return BudgetVerdict.pass();
        }
        long elapsed = Duration.between(task.getStartedAt(), LocalDateTime.now()).getSeconds();
        if (elapsed > limit) {
            return BudgetVerdict.stop(GATE_TIMEOUT,
                    "执行超时：已运行 " + elapsed + " 秒，上限 " + limit + " 秒");
        }
        return BudgetVerdict.pass();
    }

    /**
     * 步数闸：本次待执行的步骤数不得超过上限。
     *
     * <p>口径说明：只统计「续跑位点之后」的步骤。假设计划 20 步、
     * 上限 20 步，已经成功跑了 5 步后中断，续跑时剩 15 步 —— 应当放行，
     * 而不是把 20 步全部计入导致永远无法续跑。</p>
     */
    public BudgetVerdict checkSteps(ExecutionEntity task, TaskPlan plan, TaskBudget budget, int resumeSeq) {
        long remaining = remainingStepCount(task, plan, resumeSeq);
        if (remaining > budget.maxSteps()) {
            return BudgetVerdict.stop(GATE_STEP,
                    "步数超出控制闸：待执行 " + remaining + " 步，上限 " + budget.maxSteps() + " 步");
        }
        return BudgetVerdict.pass();
    }

    /**
     * Token 闸：累计消耗达到预算即停止。
     *
     * <p>用 {@code >=} 而不是 {@code >}：预算就是「允许用这么多」，
     * 用满了就不该再发起新的模型调用。默认预算 20 万 token 时，
     * 这个边界差异对用户体验没有影响，但对「预算即承诺」的语义很重要。</p>
     */
    public BudgetVerdict checkTokens(ExecutionEntity task, TaskBudget budget) {
        long used = usedTokens(task);
        if (used >= budget.tokenBudget()) {
            return BudgetVerdict.stop(GATE_TOKEN,
                    "Token 预算已耗尽：" + used + " / " + budget.tokenBudget() + " token");
        }
        return BudgetVerdict.pass();
    }

    /* ============================================================
     * 用量与快照
     * ============================================================ */

    /** 待执行步骤数：断点位点之后、且尚未成功的步骤 */
    public long remainingStepCount(ExecutionEntity task, TaskPlan plan, int resumeSeq) {
        return plan.stepsOrEmpty().stream()
                .filter(step -> {
                    ExecutionNodeEntity row = taskStore.node(task.getId(), step.stepId()).orElse(null);
                    if (row == null) {
                        return true;
                    }
                    // 已成功的步骤无需再跑，不计入本次待执行步数
                    if ("SUCCESS".equals(row.getStatus())) {
                        return false;
                    }
                    return row.getSeq() >= resumeSeq;
                })
                .count();
    }

    /** 已消耗 Token：直接读主记录累计值 */
    public long usedTokens(ExecutionEntity task) {
        return task.getUsedTokens();
    }

    /** 已运行秒数：以实际开始执行时间（started_at，首次点「开始执行」时写入）为基准，未来时间按 0 处理避免负数 */
    public long elapsedSeconds(ExecutionEntity task) {
        if (task.getStartedAt() == null) {
            return 0L;
        }
        return Math.max(0, Duration.between(task.getStartedAt(), LocalDateTime.now()).getSeconds());
    }

    /**
     * 构造控制闸快照（T-M2-07 对前端暴露的实时额度视图）。
     *
     * <p>前端的价值在于「触顶前就能看到逼近」：进度条走到 90% 时
     * 用户就知道该调预算了，而不是等到任务 FAILED 才知道原因。</p>
     */
    public TaskDtos.BudgetView snapshot(ExecutionEntity task, TaskBudget budget, int resumeSeq) {
        TaskPlan plan = taskStore.readPlan(task).orElse(null);
        long remaining = plan == null ? 0 : remainingStepCount(task, plan, resumeSeq);
        long used = usedTokens(task);
        BudgetVerdict verdict = plan == null
                ? checkTokens(task, budget)
                : check(task, plan, budget, resumeSeq);
        return new TaskDtos.BudgetView(
                budget.maxSteps(),
                (int) remaining,
                budget.tokenBudget(),
                used,
                budget.timeoutSeconds(),
                elapsedSeconds(task),
                verdict.exhausted(),
                verdict.reason());
    }

    /**
     * 把触顶结论写入节点行：让「任务为什么停」在步骤层面也可见。
     *
     * <p>只在有步骤处于 RUNNING 时标记，避免任务级闸门把已完成步骤误标为失败。
     * 节点行直接走 {@link TaskStore#nodeRepository()} 出口保存，
     * 与 {@code TaskExecutionState} 的节点写入方式保持一致。</p>
     */
    public void markStopped(List<ExecutionNodeEntity> rows, BudgetVerdict verdict) {
        if (!verdict.exhausted() || rows == null) {
            return;
        }
        for (ExecutionNodeEntity row : rows) {
            if ("RUNNING".equals(row.getStatus())) {
                row.setStatus("FAILED");
                row.setErrorMessage(verdict.reason());
                row.setFinishedAt(LocalDateTime.now());
                taskStore.nodeRepository().save(row);
            }
        }
    }
}

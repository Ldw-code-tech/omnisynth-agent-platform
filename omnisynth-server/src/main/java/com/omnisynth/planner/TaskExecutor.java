package com.omnisynth.planner;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.document.DocumentExporter;
import com.omnisynth.engine.ExecutionEntity;
import com.omnisynth.engine.ExecutionNodeEntity;
import com.omnisynth.engine.ExecutionRepository;
import com.omnisynth.engine.HitlGate;
import com.omnisynth.knowledge.KnowledgeDtos;
import com.omnisynth.knowledge.KnowledgeService;
import com.omnisynth.mcp.McpDtos;
import com.omnisynth.mcp.McpGatewayService;
import com.omnisynth.model.ModelDtos;
import com.omnisynth.model.ModelRouterService;
import com.omnisynth.planner.tools.BuiltinTool;
import com.omnisynth.planner.tools.BuiltinToolRegistry;
import com.omnisynth.planner.tools.ToolContext;
import com.omnisynth.planner.tools.ToolException;
import com.omnisynth.planner.tools.ToolResult;
import com.omnisynth.sandbox.SandboxDtos;
import com.omnisynth.sandbox.SandboxService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 任务执行器（T-M2-04）。
 *
 * <h3>执行模型</h3>
 * <p>任务是一个「线性步骤流 + 显式依赖」的结构：按 {@code seq} 依次尝试每一步，
 * 每步执行前先做三件事：</p>
 * <ol>
 *   <li><b>取消感知</b>：每步开头重读任务主记录，若已被取消 / 失败 / 成功则立即停止
 *       （用户点「取消」后不会等整轮跑完）；</li>
 *   <li><b>控制闸预检</b>：步数与墙钟超时超限即停止并写入明确结论
 *       （完整的三闸控制见 T-M2-07，这里先保证「不会无限跑」）；</li>
 *   <li><b>依赖校验</b>：依赖步骤未成功则该步记为 SKIPPED 并向下游传染，
 *       这是断点续跑（T-M2-13）正确的基础。</li>
 * </ol>
 *
 * <h3>步骤类型分派</h3>
 * <ul>
 *   <li>{@code model}：调模型路由，提示词支持 {{goal}} / {{prev}} 占位符；</li>
 *   <li>{@code knowledge}：RAG 检索知识库，命中片段作为上下文；</li>
 *   <li>{@code tool}：从 {@link BuiltinToolRegistry} 取工具执行，产物清单落节点行；</li>
 *   <li>{@code hitl}：需要人工确认，任务停在 WAITING_HITL（完整交互见 T-M2-08）；</li>
 *   <li>{@code deliver}：把上游内容归档到工作空间（完整交付见 T-M2-10）。</li>
 * </ul>
 *
 * <h3>失败处理</h3>
 * <p>可重试错误（{@link ToolException#retryable()}）做指数退避重试
 * （500ms 起，逐次翻倍，上限 step.retries()）；确定性失败或重试耗尽后，
 * 任务直接置 FAILED 并写明是第几步、什么原因，便于用户续跑或改计划
 * （完整的「降级 → 人工介入」链路在 T-M2-09 增量补齐）。</p>
 *
 * <h3>线程与上下文</h3>
 * <p>执行在 {@code engineExecutor} 线程池中进行，不占用 HTTP 线程。
 * 执行器不持有任何请求级状态：租户与操作人由任务主记录携带，
 * 工作空间归属由 {@link com.omnisynth.workspace.WorkspaceService} 从数据行推断，
 * 因此异步线程不需要 ThreadLocal 透传。</p>
 */
@Service("taskExecutor")
public class TaskExecutor {

    private static final Logger log = LoggerFactory.getLogger(TaskExecutor.class);

    /** 模型步骤默认提示词：未配置 prompt 时也能跑出有意义的结果 */
    private static final String DEFAULT_MODEL_PROMPT = "请完成以下任务目标，并输出可直接交付的内容：{{goal}}\n已完成的步骤结果：{{prev}}";
    /** 重试退避基数（毫秒）：500 → 1000 → 2000 … */
    private static final long RETRY_BACKOFF_MS = 500L;
    /** 重试退避上限（毫秒）：避免一次退避就吃光任务超时预算 */
    private static final long RETRY_BACKOFF_CAP_MS = 8_000L;

    private final TaskStore taskStore;
    private final TaskViewAssembler assembler;
    private final TaskExecutionState state;
    /** 控制闸（T-M2-07）：步数 / Token / 超时三道闸的统一判定入口 */
    private final TaskBudgetGuard budgetGuard;
    /** 人工确认闸（T-M14-06）：判定哪些动作必须先经人工确认 */
    private final HitlGate hitlGate;
    private final BuiltinToolRegistry toolRegistry;
    private final ModelRouterService modelRouterService;
    private final KnowledgeService knowledgeService;
    private final SandboxService sandboxService;
    /** 工作空间服务：任务未指定工作空间时落个人空间，保证沙箱有真实挂载目录 */
    private final com.omnisynth.workspace.WorkspaceService workspaceService;
    private final AuditService auditService;
    /** 步骤流推送器（T-M2-06）：执行过程中的关键节点实时推给前端 */
    private final TaskEventPublisher eventPublisher;
    /** 执行线程池（一期引擎同池：任务与工作流共用并发配额，避免任务把机器打满） */
    private final org.springframework.core.task.TaskExecutor enginePool;
    /** 产物交付服务（T-M2-10）：统一交付命名与落点 */
    private final TaskArtifactService artifactService;
    /** MCP 网关（T-M3-01）：执行智能体绑定的外部工具（「服务码.工具名」） */
    private final McpGatewayService mcpGatewayService;

    /** Step 级 trace 采集器（T-M10-02）：模型/工具/知识/交付四类调用全量埋点 */
    private final com.omnisynth.engine.TraceCollector traceCollector;
    /**
     * 「请停止」标记：任务 ID → 已请求停止。
     *
     * <p>人工确认放行时会先停掉可能仍在活的原线程，再以新位点续跑；
     * 没有这个标记时两条线程会并发写同一批节点行，把已成功的步骤改成失败。</p>
     */
    private final java.util.Set<String> cancelFlags = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /**
     * 正在跑的任务 ID：本进程内真实持有执行线程的任务。
     *
     * <p>数据库里的 {@code plan_status=EXECUTING} 只是「曾经启动过」的痕迹，
     * 线程可能已经退出（异常、重启）。判断「请勿重复启动」必须以这张内存表为准，
     * 否则残留状态会把任务永久锁死。</p>
     */
    private final java.util.Set<String> activeTasks = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public TaskExecutor(TaskStore taskStore,
                        TaskViewAssembler assembler,
                        TaskExecutionState state,
                        TaskBudgetGuard budgetGuard,
                        HitlGate hitlGate,
                        BuiltinToolRegistry toolRegistry,
                        ModelRouterService modelRouterService,
                        KnowledgeService knowledgeService,
                        SandboxService sandboxService,
                        com.omnisynth.workspace.WorkspaceService workspaceService,
                        AuditService auditService,
                        TaskEventPublisher eventPublisher,
                        TaskArtifactService artifactService,
                        McpGatewayService mcpGatewayService,
                        com.omnisynth.engine.TraceCollector traceCollector,
                        @Qualifier("engineExecutor") org.springframework.core.task.TaskExecutor engineExecutor) {
        this.taskStore = taskStore;
        this.assembler = assembler;
        this.state = state;
        this.budgetGuard = budgetGuard;
        this.hitlGate = hitlGate;
        this.toolRegistry = toolRegistry;
        this.modelRouterService = modelRouterService;
        this.knowledgeService = knowledgeService;
        this.sandboxService = sandboxService;
        this.workspaceService = workspaceService;
        this.auditService = auditService;
        this.eventPublisher = eventPublisher;
        this.artifactService = artifactService;
        this.mcpGatewayService = mcpGatewayService;
        this.traceCollector = traceCollector;
        this.enginePool = engineExecutor;
    }

    /**
     * 启动任务执行（T-M2-04 入口）。
     *
     * <p>前置校验全部同步完成，异常直接抛给接口调用方：
     * 计划必须已确认、任务不能处在终态或执行中、控制闸未耗尽。
     * 校验通过后立即返回，真正的逐步推进在后台线程中进行。</p>
     *
     * @param taskId  任务 ID
     * @param fromSeq 从第几步开始（<=0 或为空表示按断点续跑位点自动推断）
     * @return 提交线程池后的任务视图（前端据此立即刷新为「执行中」）
     */
    public TaskDtos.TaskView start(String taskId, Integer fromSeq) {
        ExecutionEntity task = taskStore.require(taskId);
        TaskPlan plan = taskStore.readPlan(task)
                .orElseThrow(() -> BizException.conflict("任务尚无计划，请先生成计划并确认"));

        // 计划闸：未确认不允许执行（「计划预览与干预」的核心约束）
        if (PlanStatus.DRAFT.equals(task.getPlanStatus())) {
            throw BizException.conflict("计划尚未确认，请先确认计划后再执行");
        }
        // 真·重复启动判定：必须「状态为执行中」且「本进程确有一条线程在跑」。
        // 只看 planStatus=EXECUTING 会把已经没有任何线程的任务永久锁死——
        // 例如放行后线程意外退出、进程重启后状态残留在 EXECUTING，
        // 此时用户再点执行只会一直拿到 409，任务永远收不了口。
        if (PlanStatus.EXECUTING.equals(task.getPlanStatus())
                && TaskStatus.RUNNING.name().equals(task.getStatus())
                && activeTasks.contains(taskId)) {
            throw BizException.conflict("任务正在执行中，请勿重复启动");
        }
        // 断点续跑（T-M2-13）：被取消的任务允许恢复执行，其余终态（成功/失败）仍拒绝重启。
        // 失败任务应走「阶段重跑」（T-M2-11），成功的任务没有续跑意义。
        TaskStatus current = TaskStatus.parse(task.getStatus());
        // 恢复标记：用于审计与 SSE 文案，必须在改写状态之前确定
        boolean resumed = TaskStatus.CANCELLED == current;
        if (resumed) {
            task.setStatus(TaskStatus.RUNNING.name());
            task.setStopReason(null);
            task.setFinishedAt(null);
            task.setDurationMs(0L);
            taskStore.save(task);
            log.info("恢复已取消的任务（断点续跑）：taskId={}", taskId);
        } else if (current.terminal()) {
            throw BizException.conflict("任务已结束（" + current.text()
                    + "），请重新发起任务、重跑指定阶段或从失败处派生分支");
        }
        int resumeSeq = fromSeq != null && fromSeq > 0 ? fromSeq
                : Math.max(nextResumeSeq(task, plan), task.getResumeSeq());
        TaskBudget budget = assembler.readBudget(task);
        // 控制闸预检（T-M2-07）：步数 / Token / 超时任一触顶即拒绝启动，并写明是哪一闸
        budgetGuard.requireStartable(task, plan, budget, resumeSeq);

        // 计时起点：任务创建时只是生成了计划，用户可能隔很久才确认计划并点「开始执行」，
        // 这段等待时间不能计入运行时长。以「是否有步骤真正开始过」判定首次启动，首次启动时重置开始时间。
        boolean neverStarted = taskStore.nodes(taskId).stream()
                .allMatch(row -> row.getStartedAt() == null);
        if (neverStarted) {
            task.setStartedAt(java.time.LocalDateTime.now());
            taskStore.save(task);
        }
        // 先同步落库为 EXECUTING：保证前端「点执行」的响应里就能看到状态变化
        state.markExecuting(taskId, resumeSeq);
        // 新线程起跑即清掉上一轮留下的「请停止」标记，否则本轮会在第一个检查点直接退出
        cancelFlags.remove(taskId);
        String actor = ActorContext.get();
        ExecutionEntity fresh = taskStore.require(taskId);

        // 后台推进：用任务发起人身份运行，审计与配额归属才正确
        activeTasks.add(taskId);
        enginePool.execute(() -> {
            ActorContext.set(actor);
            try {
                run(fresh, plan, budget, resumeSeq);
            } catch (Exception e) {
                log.error("任务执行线程异常退出，taskId={}", taskId, e);
                failSafe(taskId, "执行线程异常：" + e.getMessage());
            } finally {
                activeTasks.remove(taskId);
                ActorContext.clear();
            }
        });
        auditService.success("启动任务", taskId, "任务",
                "从第 " + resumeSeq + " 步开始 · 共 " + plan.stepsOrEmpty().size() + " 步 · 操作人 " + actor
                        + (resumed ? " · 断点续跑" : ""));
        eventPublisher.task(taskId, resumed
                ? "任务已恢复，从第 " + resumeSeq + " 步继续执行（已完成的步骤不会重复执行）"
                : "任务已启动，从第 " + resumeSeq + " 步开始执行（已完成的步骤不会重复执行）");
        return assembler.toView(taskStore.require(taskId));
    }

    /* ============================================================
     * 执行主循环
     * ============================================================ */

    /**
     * 请求停止该任务当前正在跑的线程（人工确认放行、重新启动前必调）。
     *
     * <p>不做强制中断，只置标记：执行线程在每个步骤开始前检查该标记并退出，
     * 避免「中途打断」把步骤留在 RUNNING 的半截状态。停止后由调用方
     * 立即用 {@link #start} 以新的续跑位点接续执行。</p>
     */
    public void stop(String taskId) {
        cancelFlags.add(taskId);
    }

    /**
     * 是否已被要求停止。
     *
     * <p>只读不移除：旧线程可能在多处检查点反复判定，若首次检查就把标记消费掉，
     * 后面的检查点会以为「没被叫停」而继续把任务收口成终态。
     * 标记由新线程在 {@code start} 时清空。</p>
     */
    private boolean cancelled(String taskId) {
        return cancelFlags.contains(taskId);
    }

    /**
     * 逐步推进任务（后台线程入口）。
     *
     * <p>本方法只负责「线程级兜底」：任何逃逸出主循环的异常都在这里转成明确失败结论，
     * 保证任务不会因为线程静默死亡而永远停在执行中。</p>
     */
    public void run(ExecutionEntity task, TaskPlan plan, TaskBudget budget, int resumeSeq) {
        try {
            runSteps(task, plan, budget, resumeSeq);
        } catch (Throwable t) {
            log.error("任务执行线程异常退出，按失败收口：taskId={}", task.getId(), t);
            failSafe(task.getId(), "执行线程异常：" + t.getMessage());
        }
    }

    /**
     * 主循环 + 收口。
     */
    private void runSteps(ExecutionEntity task, TaskPlan plan, TaskBudget budget, int resumeSeq) {
        String taskId = task.getId();
        // 执行上下文簿：步骤输出按 stepId 存档，供依赖引用与占位符替换
        Map<String, String> outputs = new LinkedHashMap<>();
        // 工具运行上下文：沙箱按需分配，只分配一次
        MutableContext ctx = new MutableContext(taskId, task.getWorkspaceId(), outputs,
                DocumentExporter.normalize(taskStore.outputFormat(task)), TaskStore.titleOf(task.getGoal()));
        // trace 归因维度（T-M10-04）：租户与智能体取自任务主记录，用户取当前操作人
        ctx.traceTenantId = task.getTenantId();
        ctx.traceAgentId = task.getAgentId();
        ctx.traceUserId = com.omnisynth.common.ActorContext.get();
        String failReason = null;

        // 恢复历史输出：断点续跑时下游步骤仍能引用已成功步骤的结果
        for (ExecutionNodeEntity row : taskStore.nodes(taskId)) {
            if ("SUCCESS".equals(row.getStatus()) && row.getOutputJson() != null) {
                outputs.put(row.getNodeId(), row.getOutputJson());
            }
        }

        try {
            for (TaskPlan.PlanStep step : plan.stepsOrEmpty()) {
                // ⓪ 已被要求停止（人工放行/重启前会调用 stop）：立即退出，不做收口，
                //    由接续的新线程从新位点继续，避免两条线程并发改同一批节点。
                if (cancelled(taskId)) {
                    log.info("收到停止指令，执行线程退出：taskId={}", taskId);
                    return;
                }
                // ① 取消感知：每步开头重读任务，用户取消后立刻退出
                ExecutionEntity latest = taskStore.find(taskId).orElse(null);
                if (latest == null) {
                    failReason = "任务记录已不存在";
                    break;
                }
                if (!TaskStatus.RUNNING.name().equals(latest.getStatus())) {
                    log.info("任务状态已变更为 {}，停止推进：taskId={}", latest.getStatus(), taskId);
                    return;
                }
                // ② 断点：序号小于续跑位点的步骤视为已完成，直接跳过
                if (resumeSeq > 0) {
                    ExecutionNodeEntity row = taskStore.node(taskId, step.stepId()).orElse(null);
                    if (row != null && row.getSeq() < resumeSeq) {
                        continue;
                    }
                }
                // ②' 幂等：已成功的步骤不再执行。续跑位点是「按 seq 推出来的」，
                //     人工确认通过等路径无法保证位点与节点状态严格一致；
                //     这里以节点真实状态兜底，避免「已经 SUCCESS 的步骤被再跑一遍」。
                //     必须在「高风险 → 等确认」之前生效，否则放行过的 risky 步骤会再挂一次确认。
                ExecutionNodeEntity existing = taskStore.node(taskId, step.stepId()).orElse(null);
                if (existing != null && "SUCCESS".equals(existing.getStatus())) {
                    continue;
                }
                // ③ 控制闸（T-M2-07）：步数 / Token / 超时任一触顶即停止，并写明结论
                //    用量取最新的任务记录：上一步的模型调用可能刚把 Token 用满
                TaskBudgetGuard.BudgetVerdict verdict =
                        budgetGuard.check(latest, plan, budget, resumeSeq);
                if (verdict.exhausted()) {
                    // 结论必须落到任务主记录上（stopReason），否则「被闸门拦停」与
                    // 「还在跑」在前端看起来完全一样，任务会永远显示执行中。
                    failReason = verdict.reason();
                    log.warn("任务控制闸触顶：taskId={} gate={} reason={}", taskId, verdict.gate(), verdict.reason());
                    auditService.record("任务控制闸触顶", taskId, "任务", "停止",
                            "闸门 " + verdict.gate() + " · " + verdict.reason());
                    // 步骤层面也留痕：把仍处于 RUNNING 的节点标记失败，避免前端显示「永远执行中」
                    budgetGuard.markStopped(taskStore.nodes(taskId), verdict);
                    break;
                }
                // ④ 依赖校验：依赖未成功则跳过并向下游传染
                List<String> pending = unfinishedDependencies(taskId, step);
                if (!pending.isEmpty()) {
                    state.skipNode(taskId, step.stepId(), "依赖步骤未成功，已跳过：" + String.join("、", pending));
                    log.info("步骤依赖未满足，跳过：taskId={} stepId={} deps={}", taskId, step.stepId(), pending);
                    continue;
                }

                // ⑤ 执行该步
                state.currentStep(taskId, step.title());
                // executeStep 返回 true 表示「本步让主循环停下」，有两种成因：
                //   a) 高风险步骤已停在 WAITING_HITL 等确认 —— 应原地退出，等放行后续跑；
                //   b) 重试与降级都没挽回，节点已 FAILED —— 应带失败结论收口。
                // 旧实现把两者都当成「暂停等确认」直接 return，任务因此永远停在执行中。
                boolean paused = executeStep(ctx, step, outputs);
                if (paused) {
                    if (cancelled(taskId)) {
                        log.info("收到停止指令，执行线程退出：taskId={}", taskId);
                        return;
                    }
                    ExecutionEntity after = taskStore.find(taskId).orElse(null);
                    if (after != null && TaskStatus.WAITING_HITL.name().equals(after.getStatus())) {
                        // 高风险步骤需要人工确认：已停在 WAITING_HITL，等确认后从该步续跑
                        auditService.record("任务暂停待确认", taskId, "任务", "等待",
                                "步骤 " + step.stepId() + "（" + step.title() + "）需要人工确认");
                        log.info("任务停在人工确认点，等放行后从下一步续跑：taskId={} stepId={}",
                                taskId, step.stepId());
                        return;
                    }
                    ExecutionNodeEntity failedRow = taskStore.node(taskId, step.stepId()).orElse(null);
                    failReason = "步骤 " + step.stepId() + "（" + step.title() + "）失败："
                            + (failedRow == null || failedRow.getErrorMessage() == null
                            ? "重试与降级均未成功" : failedRow.getErrorMessage());
                    break;
                }
                // 成功推进续跑位点：位点只增不减，保证下一次人工确认停点不会回流到已完成的步骤
                advanceResumeSeq(taskId, step.stepId());
            }
        } catch (BizException e) {
            log.warn("任务执行因业务异常终止：taskId={} 原因：{}", taskId, e.getMessage());
            failReason = e.getMessage();
        } catch (Exception e) {
            log.error("任务执行出现未预期异常，taskId={}", taskId, e);
            failReason = "执行异常：" + e.getMessage();
        } finally {
            // 断点续跑/停止重启时执行线程会退出但任务未结束：此时不能回收沙箱，
            // 否则接续线程会在同一工作空间上重新创建一个，原容器成孤儿。
            if (!cancelled(taskId)) {
                releaseSandbox(ctx);
            }
        }
        log.info("任务主循环结束：taskId={} failReason={} resumeSeq={}", taskId, failReason, resumeSeq);

        // 收口前重读任务：执行期间用户可能已取消/驳回，或上一轮（人工确认后的续跑）
        // 线程已把任务收口。此时既不能再做状态迁移（会抛非法迁移），
        // 也不能把已有终态覆盖成别的结论。
        // 另：被 stop() 主动叫停的线程不做收口，由接续线程继续推进。
        if (cancelled(taskId)) {
            log.info("执行线程已被叫停，跳过收口：taskId={}", taskId);
            return;
        }
        ExecutionEntity current = taskStore.find(taskId).orElse(null);
        if (current == null) {
            log.warn("任务记录已不存在，跳过收口：taskId={}", taskId);
            return;
        }
        if (TaskStatus.parse(current.getStatus()).terminal()) {
            log.info("任务已处于终态 {}，跳过收口：taskId={}", current.getStatus(), taskId);
            return;
        }

        if (failReason == null) {
            // 全部步骤走完：成功（被跳过或人工驳回报的失败会通过 failReason 反映）
            state.finish(taskId, TaskStatus.SUCCESS, null);
            auditService.success("任务执行完成", taskId, "任务",
                    "共 " + plan.stepsOrEmpty().size() + " 步 · 消耗 " + taskStore.require(taskId).getUsedTokens() + " token");
            // 步骤流：任务成功收口，推送终态并关闭长连接
            eventPublisher.done(taskId, "任务执行完成");
            return;
        }
        log.warn("任务执行失败：taskId={} 原因={}", taskId, failReason);
        state.finish(taskId, TaskStatus.FAILED, failReason);
        auditService.record("任务执行失败", taskId, "任务", "失败", failReason);
        eventPublisher.done(taskId, "任务执行失败：" + failReason);
    }

    /**
     * 执行单个步骤。
     *
     * <p>失败处理三级链路（T-M2-09）：</p>
     * <ol>
     *   <li><b>指数退避重试</b>：只对瞬时性错误（{@link ToolException#retryable()}）生效；</li>
     *   <li><b>降级方案</b>：重试耗尽后，若计划为该步配置了降级方案，则换一种执行方式再跑一次；</li>
     *   <li><b>人工介入</b>：高风险动作执行前强制停在人工确认点，由人决定放行或驳回。</li>
     * </ol>
     * <p>重试次数、降级路径、失败原因分别落到节点的 {@code retry_count} /
     * {@code degrade_json} / {@code error_message}，前端可完整还原失败现场。</p>
     *
     * @return true 表示需要主循环立即停止推进；调用方必须再读任务主状态判断
     *         是「真在等人工确认」还是「因失败已终止」
     */
    private boolean executeStep(MutableContext ctx, TaskPlan.PlanStep step, Map<String, String> outputs) {
        String taskId = ctx.taskId;
        String stepType = step.stepType() == null ? TaskPlan.PlanStep.TYPE_MODEL : step.stepType();

        // 高风险 / 外部发送 / 不可逆动作：执行前强制停在人工确认点（T-M14-06 + T-M2-08）
        HitlGate.RiskVerdict risk = evaluateRisk(step);
        if (risk.hitlRequired()) {
            state.waitForHitl(taskId, step, risk.reason());
            return true;
        }
        // 已因人工确认放行而成功的步骤不再执行：放行接口会同时启动新线程，
        // 旧线程若正好走到这里，会把这步重跑一遍并覆盖人工结论。
        if (state.succeeded(taskId, step.stepId())) {
            log.info("步骤已被人工放行，跳过重复执行：taskId={} stepId={}", taskId, step.stepId());
            return false;
        }

        state.startNode(taskId, step.stepId(), step.title());
        ToolResult result;
        int retryCount = 0;
        try {
            result = dispatch(ctx, step, stepType, outputs);
            // 工具调用返回后复查超时（T-M2-07）：卡住的调用一旦返回就立刻判定，
            // 不再等到下一步边界，避免「慢但成功的调用」把任务拖成无限长。
            TaskBudgetGuard.BudgetVerdict timeout = budgetGuard.checkTimeout(
                    taskStore.require(taskId), assembler.readBudget(taskStore.require(taskId)));
            if (timeout.exhausted()) {
                throw BizException.conflict(timeout.reason());
            }
        } catch (BizException e) {
            // 控制闸触顶等确定性终止：不重试、不降级，直接收口
            state.failNode(taskId, step.stepId(), e.getMessage(), 0);
            throw e;
        } catch (RuntimeException e) {
            // 执行失败（ToolException 也是 RuntimeException）：先落 FAILED，再走「重试 → 降级」链路
            // 注意节点此时可能已是 SUCCESS（高风险步骤刚被人工放行，旧线程才跑回来看到异常），
            // failNode 内部会保护已成功节点，不会把放行结果改回失败。
            state.failNode(taskId, step.stepId(), lastFailure(e), 0);
            StepOutcome outcome = handleFailure(ctx, step, stepType, outputs, e);
            if (outcome == null) {
                // 重试与降级都没能挽回：节点保持 FAILED，交由主循环带失败结论收口。
                // 此前这里直接让任务停在 WAITING_HITL，但并没有对应的待确认记录，
                // 用户无从「继续」，任务就会永远停在执行中。
                return true;
            }
            result = outcome.result();
            retryCount = outcome.retryCount();
        }

        state.succeedNode(taskId, step.stepId(), result, retryCount);
        outputs.put(step.stepId(), result.summary());
        auditService.success("任务步骤完成", taskId, "任务",
                "步骤 " + step.stepId() + "（" + step.title() + "）· " + summarize(result.summary())
                        + (retryCount > 0 ? " · 重试 " + retryCount + " 次" : ""));
        return false;
    }

    /** 步骤执行成功的统一结果（含累计重试次数，用于落库与前端展示） */
    private record StepOutcome(ToolResult result, int retryCount) {
    }

    /**
     * 失败处理总入口：重试 → 降级。
     *
     * @return 成功时的结果；返回 null 表示重试与降级均未挽回，由主循环把任务收口为「失败」
     */
    private StepOutcome handleFailure(MutableContext ctx, TaskPlan.PlanStep step, String stepType,
                                      Map<String, String> outputs, RuntimeException error) {
        // 一级：指数退避重试。返回值里带回「最后一次失败原因」，供降级展示
        RetryOutcome tried = retry(ctx, step, stepType, outputs, error);
        if (tried.succeeded != null) {
            return tried.succeeded;
        }
        // 二级：重试不可用或已耗尽 → 降级
        StepOutcome degraded = degrade(ctx, step, outputs, tried.lastMessage);
        if (degraded != null) {
            return degraded;
        }
        // 降级不可用 → 先把失败现场固化为一条可人工决策的待办，再由主循环收口为「失败」。
        // T-M2-09 第三级：escale 不是状态迁移，只写待确认记录，因此不会让任务停在执行中；
        // 用户在待办里点「继续」即走 hitl 接口从下一步续跑，点「驳回」则保持失败结论。
        escalateIfConfigured(ctx.taskId, step, tried.lastMessage);
        log.warn("步骤重试与降级均失败，任务将按失败收口：taskId={} stepId={} 原因：{}",
                ctx.taskId, step.stepId(), tried.lastMessage);
        return null;
    }

    /**
     * 失败链路的人工介入登记（T-M2-09 第三级）。
     *
     * <p>与旧实现的关键差异：<b>不迁移任务状态</b>。旧代码会把任务置 WAITING_HITL，
     * 但自动跑批无人值守时任务会永久挂起；现在的做法是保留 FAILED 终态，
     * 只在待办里留一条「失败待决策」，让值守的人有机会补跑，不值守也不会卡住队列。</p>
     *
     * <p>为空的 {@code hitlPolicy} 或策略为「不转人工」时整段跳过，
     * 因此默认行为仍是「失败即失败」，不改变既有任务语义。</p>
     */
    private void escalateIfConfigured(String taskId, TaskPlan.PlanStep step, String failureReason) {
        if (!shouldEscalate(step)) {
            return;
        }
        try {
            state.registerFailureHitl(taskId, step, failureReason);
        } catch (Exception e) {
            // 登记待办是旁路能力：失败不能反过来影响主流程的收口
            log.warn("失败待人工决策登记失败（不影响任务收口）：taskId={} stepId={} 原因：{}",
                    taskId, step.stepId(), e.getMessage());
        }
    }

    /** 是否需要为该步骤登记人工决策待办 */
    private boolean shouldEscalate(TaskPlan.PlanStep step) {
        return step != null && step.hitlPolicyOrNone().escalateOnFailure();
    }

    /** 重试结果：成功时带结果；失败时带最后一次错误文案（降级要用） */
    private record RetryOutcome(StepOutcome succeeded, String lastMessage) {
    }

    /**
     * 该步骤是否还值得继续重试。
     *
     * <p>返回 false 的两种情况：节点已 SUCCESS（人工放行把挂起步骤直接置成功），
     * 或任务主状态已不在执行中（用户取消、任务收口）。
     * 二者任一成立时继续重试都是有害的：前者会覆盖人工结论，后者会写出终态之后的数据。</p>
     */
    private boolean stillExecutable(String taskId, String stepId) {
        if (cancelled(taskId)) {
            return false;
        }
        if ("SUCCESS".equals(taskStore.node(taskId, stepId)
                .map(ExecutionNodeEntity::getStatus).orElse(null))) {
            return false;
        }
        return taskStore.find(taskId)
                .map(t -> TaskStatus.RUNNING.name().equals(t.getStatus()))
                .orElse(false);
    }

    /**
     * 推进续跑位点到「该步之后」。
     *
     * <p>位点只增不减。人工确认停点会让任务停在 WAITING_HITL，
     * 放行后重新启动时若位点没跨过已完成步骤，就会把同一批步骤再跑一遍。</p>
     */
    private void advanceResumeSeq(String taskId, String stepId) {
        taskStore.node(taskId, stepId).ifPresent(row -> state.advanceResumeSeq(taskId, row.getSeq()));
    }

    /** 取失败原因文案：ToolException 优先，其余退回异常消息 */
    private String lastFailure(RuntimeException error) {
        if (error == null) {
            return "未知错误";
        }
        String message = error.getMessage();
        return message == null || message.isBlank() ? error.getClass().getSimpleName() : message;
    }

    /**
     * 重试包装：可重试错误按指数退避重试；不可重试或重试耗尽返回失败原因，
     * 交由上层走降级（不在此处判死任务）。
     */
    private RetryOutcome retry(MutableContext ctx, TaskPlan.PlanStep step, String stepType,
                               Map<String, String> outputs, RuntimeException first) {
        // 只有 ToolException 且标记可重试才走退避；业务异常（参数非法、被拦截）重试无意义
        if (!(first instanceof ToolException toolError) || !toolError.retryable()) {
            log.info("步骤失败且不可重试：taskId={} stepId={} 原因：{}", ctx.taskId, step.stepId(), lastFailure(first));
            return new RetryOutcome(null, lastFailure(first));
        }
        int retries = Math.max(0, step.retries());
        String lastMessage = lastFailure(toolError);
        for (int i = 1; i <= retries; i++) {
            long backoff = Math.min(RETRY_BACKOFF_CAP_MS, RETRY_BACKOFF_MS << (i - 1));
            try {
                Thread.sleep(backoff);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                state.failNode(ctx.taskId, step.stepId(), "执行被中断", i - 1);
                throw BizException.conflict("任务执行被中断");
            }
            // 休眠期间任务可能已被人工放行（挂起步骤直接置成功）或被叫停：
            // 此时重试只会把「人工已放行的结果」覆盖掉，必须立刻收手。
            if (!stillExecutable(ctx.taskId, step.stepId())) {
                throw BizException.conflict("步骤已被人工放行或任务已停止，不再重试");
            }
            try {
                ToolResult result = dispatch(ctx, step, stepType, outputs);
                log.info("步骤重试成功：taskId={} stepId={} 第 {} 次重试", ctx.taskId, step.stepId(), i);
                return new RetryOutcome(new StepOutcome(result, i), null);
            } catch (BizException e) {
                throw e;
            } catch (RuntimeException e) {
                // ToolException 也属于 RuntimeException，这里统一按「本次重试失败」处理
                lastMessage = lastFailure(e);
                log.warn("步骤重试失败：taskId={} stepId={} 第 {} 次，原因：{}", ctx.taskId, step.stepId(), i, lastMessage);
            }
        }
        log.warn("步骤重试耗尽：taskId={} stepId={} 重试 {} 次，原因：{}", ctx.taskId, step.stepId(), retries, lastMessage);
        // 重试次数落库，前端「重试 N 次仍失败」可见（任务清单验收口径）
        state.failNode(ctx.taskId, step.stepId(), lastMessage, retries);
        return new RetryOutcome(null, lastMessage);
    }

    /**
     * 降级执行（T-M2-09 第二级）。
     *
     * <p>降级只跑一次、不参与重试：避免「降级失败→再降级」的递归放大。
     * 降级结果无论成败都写入 {@code degrade_json}，让用户在步骤流里看到
     * 「原方式失败 → 换用哪种方式 → 最终是否成功」。</p>
     *
     * @return 降级成功的结果；无降级方案或降级也失败时返回 null
     */
    private StepOutcome degrade(MutableContext ctx, TaskPlan.PlanStep step, Map<String, String> outputs,
                                String originalError) {
        TaskPlan.Fallback fallback = step.fallback();
        if (fallback == null || !fallback.usable()) {
            return null;
        }
        String type = fallback.type().strip().toLowerCase();
        String label = switch (type) {
            case TaskPlan.PlanStep.TYPE_KNOWLEDGE -> "知识检索";
            case TaskPlan.PlanStep.TYPE_TOOL -> "工具「" + fallback.toolName() + "」";
            default -> "模型生成";
        };
        // 降级步骤 = 原步骤的副本 + 降级字段覆盖（stepId/title/dependsOn 保持不变）
        TaskPlan.PlanStep alternative = new TaskPlan.PlanStep(
                step.stepId(),
                step.title(),
                step.detail(),
                type,
                TaskPlan.PlanStep.TYPE_TOOL.equals(type) ? fallback.toolName() : null,
                step.toolArgs(),
                step.modelRef(),
                fallback.prompt() == null || fallback.prompt().isBlank() ? step.prompt() : fallback.prompt(),
                TaskPlan.PlanStep.TYPE_KNOWLEDGE.equals(type) ? fallback.knowledgeIds() : step.knowledgeIdsOrEmpty(),
                step.dependsOnOrEmpty(),
                step.phase(),
                step.risky(),
                step.retries(),
                null);
        String reasonText = (fallback.reason() == null || fallback.reason().isBlank() ? "步骤失败后降级" : fallback.reason())
                + "；原失败原因：" + originalError;
        try {
            ToolResult result = dispatch(ctx, alternative, type, outputs);
            state.recordDegrade(ctx.taskId, step.stepId(), type, fallback.toolName(), reasonText, true);
            auditService.record("任务步骤降级成功", ctx.taskId, "任务", "降级",
                    "步骤 " + step.stepId() + "（" + step.title() + "）降级为" + label + " · " + summarize(reasonText));
            log.info("步骤降级成功：taskId={} stepId={} 降级为{}", ctx.taskId, step.stepId(), type);
            return new StepOutcome(result, Math.max(0, step.retries()));
        } catch (BizException e) {
            throw e;
        } catch (RuntimeException e) {
            String message = reasonText + "；降级失败：" + lastFailure(e);
            state.recordDegrade(ctx.taskId, step.stepId(), type, fallback.toolName(), message, false);
            log.warn("步骤降级失败：taskId={} stepId={} 降级为{}，原因：{}", ctx.taskId, step.stepId(), type, lastFailure(e));
            return null;
        }
    }

    /**
     * 转人工介入（T-M2-09 第三级，当前未被失败链路调用）。
     *
     * <p>保留该能力用于「高风险动作等人类拍板」，不要改回失败路径：
     * 失败步骤一旦转成 WAITING_HITL，用户只能靠待确认待办继续，
     * 而自动跑批场景无人值守时任务会永久挂起 —— 失败应如实收口为 FAILED。</p>
     */
    private void escalate(String taskId, TaskPlan.PlanStep step, String failureReason) {
        ExecutionNodeEntity row = taskStore.node(taskId, step.stepId()).orElse(null);
        if (row == null) {
            throw BizException.conflict("步骤「" + step.title() + "」失败，且无法定位执行节点");
        }
        String reason = "步骤失败待人工决策：" + (failureReason == null || failureReason.isBlank()
                ? (row.getErrorMessage() == null ? "执行失败" : row.getErrorMessage())
                : failureReason);
        log.warn("步骤失败转人工介入：taskId={} stepId={}", taskId, step.stepId());
        state.escalateToHuman(taskId, row, reason);
    }

    /** 按步骤类型分派 */
    private ToolResult dispatch(MutableContext ctx, TaskPlan.PlanStep step, String stepType,
                                Map<String, String> outputs) {
        return switch (stepType) {
            case TaskPlan.PlanStep.TYPE_TOOL -> runTool(ctx, step, outputs);
            case TaskPlan.PlanStep.TYPE_KNOWLEDGE -> runKnowledge(ctx, step);
            case TaskPlan.PlanStep.TYPE_DELIVER -> runDeliver(ctx, step, outputs);
            case TaskPlan.PlanStep.TYPE_HITL -> ToolResult.text("人工确认占位步骤已自动通过");
            default -> runModel(ctx, step, outputs);
        };
    }

    /**
     * 采集一步的 trace（T-M10-02）。
     *
     * <p>trace 是旁路观测：任何异常都只记日志、不打断执行，
     * 否则「看得见」的能力会变成「跑不通」的风险。</p>
     */
    private void trace(MutableContext ctx, String stepId, com.omnisynth.engine.TraceCollector.TraceCall call) {
        try {
            state.traceNode(ctx.taskId, stepId, traceCollector, call,
                    ctx.traceTenantId, ctx.traceUserId, ctx.traceAgentId);
        } catch (Exception e) {
            log.warn("trace 采集失败（不影响执行）：taskId={} stepId={} 原因：{}",
                    ctx.taskId, stepId, e.getMessage());
        }
    }

    /**
     * 模型步骤输出预算梯度：推理模型的思考链同样计入 max_tokens，
     * 单次固定预算在长输入步骤下会被思考链吃光、正文被截断为空，
     * 因此正文为空时逐级放大预算重试。
     *
     * <p>平台不再对输出长度设固定上限，梯度只用于「先省后用」地试探，
     * 最后一档之后继续按倍数放大，直到产出正文。</p>
     */
    private static final int[] MODEL_STEP_MAX_TOKENS = {8000, 16000, 32000, 64000, 128000};

    /** 模型生成步骤：占位符替换后调用模型路由，Token 计入任务预算 */
    private ToolResult runModel(MutableContext ctx, TaskPlan.PlanStep step, Map<String, String> outputs) {
        String prompt = step.prompt() == null || step.prompt().isBlank() ? DEFAULT_MODEL_PROMPT : step.prompt();
        String rendered = render(prompt, step, outputs);
        String system = "你是任务执行助手，正在完成自主规划任务中的第「" + step.title() + "」步。"
                + "请精简思考过程，直接输出这一步的成果，不要输出与任务无关的解释。";
        // trace 累计（T-M10-02）：一步内可能因空产物放大预算重试多次，
        // Token 需跨轮次累加，trace 只写最终一条，避免同一节点被多次覆盖成最后一轮
        long promptTokens = 0;
        long completionTokens = 0;
        String lastModel = step.modelRef();
        String lastError = null;
        try {
            long tokens = 0;
            for (int i = 0; i < MODEL_STEP_MAX_TOKENS.length; i++) {
                int maxTokens = MODEL_STEP_MAX_TOKENS[i];
                ModelDtos.ChatResult result = modelRouterService.chat(
                        step.modelRef(), system, rendered, step.knowledgeIdsOrEmpty(), 5, 0.3, maxTokens);
                long used = result.usage() == null ? 0 : result.usage().totalTokens();
                tokens += used;
                if (result.usage() != null) {
                    promptTokens += result.usage().promptTokens();
                    completionTokens += result.usage().completionTokens();
                }
                if (result.modelName() != null && !result.modelName().isBlank()) {
                    lastModel = result.modelName();
                }
                ExecutionEntity fresh = taskStore.require(ctx.taskId);
                state.addTokens(fresh, used);

                // Token 实时护栏（T-M2-07）：本次调用可能刚好把预算用穿，
                // 此时不应再进入下一步（下一步可能还要调模型/工具），
                // 立即以业务异常终止，由主循环统一收口为「预算耗尽」。
                TaskBudget config = assembler.readBudget(fresh);
                TaskBudgetGuard.BudgetVerdict verdict = budgetGuard.checkTokens(fresh, config);
                if (verdict.exhausted()) {
                    throw BizException.conflict(verdict.reason());
                }
                // 超时护栏（T-M2-07）：模型调用是耗时最长的一环，返回后立即复查，
                // 避免任务在「每次调用都很慢但都没报错」的情况下无限拖长。
                TaskBudgetGuard.BudgetVerdict timeout = budgetGuard.checkTimeout(fresh, config);
                if (timeout.exhausted()) {
                    throw BizException.conflict(timeout.reason());
                }

                String content = result.content() == null ? "" : result.content().strip();
                if (!content.isEmpty()) {
                    trace(ctx, step.stepId(), com.omnisynth.engine.TraceCollector.TraceCall.model(
                            lastModel, promptTokens, completionTokens, rendered, content, null, null));
                    return ToolResult.of(content, List.of(),
                            Map.of("model", result.modelName() == null ? "" : result.modelName(),
                                    "tokens", tokens, "maxTokens", maxTokens));
                }
                // 空产物绝不能当成功写库：下游步骤会据「上游有输出」继续推进，
                // 最终交付一份全是占位符的报告，且失败点被推到很远的地方难以定位。
                boolean hasThinking = result.thinking() != null && !result.thinking().isBlank();
                if (!hasThinking) {
                    // 没有思考链却空响应，多半是上游瞬时异常，交给外层重试
                    throw ToolException.retryable("模型步骤产出为空（模型未返回内容），请重试");
                }
                if (i < MODEL_STEP_MAX_TOKENS.length - 1) {
                    log.warn("模型步骤正文为空（仅返回思考），放大输出预算重试：taskId={} stepId={} 当前预算={}",
                            ctx.taskId, step.stepId(), maxTokens);
                }
            }
            // 思考链把最大预算也吃光仍无正文：同参数重试无意义，直接判失败（仍可走降级）
            throw ToolException.fatal("模型步骤产出为空（模型仅返回思考过程，输出预算已放大至 "
                    + MODEL_STEP_MAX_TOKENS[MODEL_STEP_MAX_TOKENS.length - 1]
                    + " 仍未产出正文），请简化该步骤要求或更换模型");
        } catch (BizException e) {
            // 控制闸触顶是确定性终止，不参与重试
            lastError = e.getMessage();
            throw e;
        } catch (ToolException e) {
            // 已是步骤级异常，原样抛出，避免被下面的兜底再包一层「模型调用失败」
            lastError = e.getMessage();
            throw e;
        } catch (Exception e) {
            // 模型调用失败通常是上游瞬时不可用，按可重试处理
            lastError = "模型调用失败：" + e.getMessage();
            throw ToolException.retryable("模型调用失败：" + e.getMessage());
        } finally {
            // 失败分支也留 trace：没有失败记录就无法回答「这一步为什么慢/为什么贵」
            if (lastError != null) {
                trace(ctx, step.stepId(), com.omnisynth.engine.TraceCollector.TraceCall.model(
                        lastModel, promptTokens, completionTokens, rendered, null, lastError, null));
            }
        }
    }

    /** 知识检索步骤：命中片段既是本步产物，也回填到上下文供下游模型使用 */
    private ToolResult runKnowledge(MutableContext ctx, TaskPlan.PlanStep step) {
        List<String> kbIds = step.knowledgeIdsOrEmpty();
        if (kbIds.isEmpty()) {
            throw ToolException.fatal("知识检索步骤未配置知识库（knowledgeIds）");
        }
        String query = step.detail() == null || step.detail().isBlank() ? step.title() : step.detail();
        List<KnowledgeDtos.HitView> hits;
        try {
            hits = knowledgeService.retrieveForRuntime(kbIds, query, 5);
        } catch (RuntimeException e) {
            trace(ctx, step.stepId(), com.omnisynth.engine.TraceCollector.TraceCall.knowledge(
                    String.join(",", kbIds), query, null, e.getMessage(), null));
            throw e;
        }
        if (hits == null || hits.isEmpty()) {
            trace(ctx, step.stepId(), com.omnisynth.engine.TraceCollector.TraceCall.knowledge(
                    String.join(",", kbIds), query, query, "未命中相关内容", null));
            return ToolResult.of("知识库未命中相关内容（问题：" + query + "）", List.of(),
                    Map.of("hits", 0));
        }
        StringBuilder text = new StringBuilder("检索到 " + hits.size() + " 条相关片段：\n");
        for (KnowledgeDtos.HitView hit : hits) {
            text.append("- [").append(hit.docName()).append(" #").append(hit.chunkNo()).append("] ")
                    .append(truncate(hit.text(), 400)).append('\n');
        }
        trace(ctx, step.stepId(), com.omnisynth.engine.TraceCollector.TraceCall.knowledge(
                String.join(",", kbIds), query, text.toString(), null, null));
        return ToolResult.of(text.toString(), List.of(), Map.of("hits", hits.size()));
    }

    /**
     * 工具步骤：注入上下文（工作空间 / 沙箱 / 上一步输出）后交给注册表执行。
     *
     * <p>参数补全策略：计划里的 toolArgs 是静态的，常见场景需要「把上一步结果写进文件」，
     * 因此当参数里出现 {@code $prev} 或 {@code {{prev}}} 时替换为上一步输出。</p>
     */
    private ToolResult runTool(MutableContext ctx, TaskPlan.PlanStep step, Map<String, String> outputs) {
        String toolName = step.toolName();
        if (toolName == null || toolName.isBlank()) {
            throw ToolException.fatal("工具步骤缺少 toolName");
        }
        // 委派工具只在多智能体运行上下文里可用：工作流侧没有 runId，直接确定性失败并给出清晰原因
        if ("delegate_work".equals(toolName)) {
            throw ToolException.fatal("委派工具仅在多智能体运行中可用，工作流步骤不支持委派");
        }
        // MCP 工具（T-M3-01）：工具名形如「服务码.工具名」且不在内置注册表内时，走 MCP 网关调用
        if (toolName.indexOf('.') > 0 && toolRegistry.get(toolName).isEmpty()) {
            return invokeMcp(ctx, step, outputs);
        }
        // 代码执行类工具需要沙箱：执行前按需分配一次，分配失败由工具给出明确失败原因
        ensureSandbox(ctx, toolName);
        BuiltinTool tool = toolRegistry.require(toolName);
        Map<String, Object> args = resolveArgs(step, outputs);
        ToolContext toolCtx = ctx.toToolContext(step.stepId());
        long begin = System.currentTimeMillis();
        try {
            ToolResult result = tool.invoke(toolCtx, args);
            trace(ctx, step.stepId(), com.omnisynth.engine.TraceCollector.TraceCall.tool(
                    toolName, args, result == null ? null : result.summary(), null, null,
                    System.currentTimeMillis() - begin));
            return result;
        } catch (RuntimeException e) {
            trace(ctx, step.stepId(), com.omnisynth.engine.TraceCollector.TraceCall.tool(
                    toolName, args, null, lastFailure(e), null, System.currentTimeMillis() - begin));
            throw e;
        }
    }

    /**
     * MCP 工具调用（T-M3-01）：把「服务码.工具名」拆成服务码与工具名，经网关执行。
     *
     * <p>参数来自计划里的 toolArgs（已做 $prev 占位替换）；
     * 调用失败属于确定性错误，直接 fatal 不重试，让用户看到明确原因。</p>
     */
    private ToolResult invokeMcp(MutableContext ctx, TaskPlan.PlanStep step, Map<String, String> outputs) {
        String ref = step.toolName();
        int dot = ref.indexOf('.');
        String serviceRef = ref.substring(0, dot);
        String toolName = ref.substring(dot + 1);
        Map<String, Object> args = resolveArgs(step, outputs);
        McpDtos.InvokeResult result;
        long begin = System.currentTimeMillis();
        try {
            result = mcpGatewayService.invokeByRef(serviceRef, toolName, args);
        } catch (Exception e) {
            // 服务/工具不存在、已停用等确定性错误：转成步骤级 fatal，让用户看到明确原因
            trace(ctx, step.stepId(), com.omnisynth.engine.TraceCollector.TraceCall.tool(
                    ref, args, null, e.getMessage(), null, System.currentTimeMillis() - begin));
            throw ToolException.fatal("MCP 工具 " + ref + " 调用失败：" + e.getMessage());
        }
        if (!result.ok()) {
            trace(ctx, step.stepId(), com.omnisynth.engine.TraceCollector.TraceCall.tool(
                    ref, args, null, result.error(), result.traceId(), System.currentTimeMillis() - begin));
            throw ToolException.fatal("MCP 工具 " + ref + " 调用失败：" + result.error());
        }
        String summary = "已调用 MCP 工具 " + ref + "：" + AgentBindingService.resultText(result);
        trace(ctx, step.stepId(), com.omnisynth.engine.TraceCollector.TraceCall.tool(
                ref, args, summary, null, result.traceId(), System.currentTimeMillis() - begin));
        return ToolResult.text(summary);
    }

    /**
     * 交付步骤：把上游内容归档进任务工作空间，产物清单落节点行（T-M2-10）。
     *
     * <p>内容来源优先级：本步 toolArgs.content → 直接依赖的输出 → 全流程最后一段输出。</p>
     *
     * <p>命名与落点统一由 {@link TaskArtifactService} 负责（写入「/交付物」目录、
     * 统一「标题_时间戳.扩展名」规范），保证执行期自动交付与用户手动一键交付
     * 产出的文件名风格一致，且多次重跑不会互相覆盖。</p>
     */
    private ToolResult runDeliver(MutableContext ctx, TaskPlan.PlanStep step, Map<String, String> outputs) {
        String content = step.toolArgs() == null ? "" : String.valueOf(step.toolArgs().getOrDefault("content", ""));
        if (content.isBlank()) {
            content = lastOutput(step, outputs);
        }
        if (content.isBlank()) {
            return ToolResult.text("交付步骤没有可归档的内容，已跳过落盘");
        }
        ExecutionEntity task = taskStore.require(ctx.taskId);
        String contentFormat = step.toolArgs() == null ? ""
                : String.valueOf(step.toolArgs().getOrDefault("contentFormat", ""));
        // 未显式指定交付格式时沿用任务选定的产物格式
        if (contentFormat == null || contentFormat.isBlank()) {
            contentFormat = ctx.outputFormat;
        }
        TaskDtos.DeliverRequest request = new TaskDtos.DeliverRequest(
                step.toolArgs() == null ? null : String.valueOf(step.toolArgs().getOrDefault("fileName", "")),
                content,
                contentFormat);
        TaskDtos.ArtifactView artifact;
        try {
            artifact = artifactService.deliver(task, request);
        } catch (RuntimeException e) {
            trace(ctx, step.stepId(), com.omnisynth.engine.TraceCollector.TraceCall.deliver(
                    request.fileName(), Map.of("contentFormat", contentFormat), null, e.getMessage()));
            throw e;
        }
        String normalized = DocumentExporter.normalize(contentFormat);
        String mime = normalized.isEmpty() ? "text/markdown" : DocumentExporter.mimeOf(normalized);
        ToolResult delivered = new ToolResult("已交付产物：" + artifact.fileName() + "（" + content.length() + " 字）",
                List.of(new ToolResult.Artifact(artifact.fileName(), artifact.path(), artifact.size(), mime)),
                Map.of("delivered", artifact.path()));
        trace(ctx, step.stepId(), com.omnisynth.engine.TraceCollector.TraceCall.deliver(
                artifact.fileName(), Map.of("contentFormat", contentFormat),
                Map.of("path", artifact.path(), "size", artifact.size()), null));
        return delivered;
    }

    /* ============================================================
     * 辅助
     * ============================================================ */

    /**
     * 高风险判定（T-M14-06 + T-M2-08）。
     *
     * <p>判定统一走 {@link HitlGate}：计划标记、工具不可逆、工具名属外部发送、
     * 参数含外部发送字段，任一命中都要求人工确认。此前的实现只看两个条件，
     * 会漏掉「名字叫 mail_send 但没标 irreversible」这类对外动作。</p>
     */
    private HitlGate.RiskVerdict evaluateRisk(TaskPlan.PlanStep step) {
        boolean irreversible = false;
        if (TaskPlan.PlanStep.TYPE_TOOL.equals(step.stepType()) && step.toolName() != null) {
            irreversible = toolRegistry.get(step.toolName()).map(BuiltinTool::irreversible).orElse(false);
            // code_run 按脚本内容判定：只读脚本直接放行，写/删/发等破坏性命令仍需人工确认，
            // 否则生成报告这类任务会在每一步都被迫停下来等确认，实际无法自动执行
            if ("code_run".equals(step.toolName()) && step.toolArgs() != null) {
                String code = String.valueOf(step.toolArgs().getOrDefault("code",
                        step.toolArgs().getOrDefault("command", "")));
                irreversible = com.omnisynth.planner.tools.CodeRunTool.isDestructive(code);
            }
        }
        return hitlGate.evaluate(step, irreversible, step.toolArgs());
    }

    /** 依赖校验：返回尚未成功的依赖步骤 ID */
    private List<String> unfinishedDependencies(String taskId, TaskPlan.PlanStep step) {
        List<String> pending = new ArrayList<>();
        for (String dep : step.dependsOnOrEmpty()) {
            ExecutionNodeEntity row = taskStore.node(taskId, dep).orElse(null);
            if (row == null || !"SUCCESS".equals(row.getStatus())) {
                pending.add(dep);
            }
        }
        return pending;
    }

    /** 占位符渲染：{{goal}} 目标原文 / {{prev}} 上游输出 / {{step}} 步骤标题 */
    private String render(String template, TaskPlan.PlanStep step, Map<String, String> outputs) {
        if (template == null) {
            return "";
        }
        String prev = lastOutput(step, outputs);
        String goal = step.detail() == null ? "" : step.detail();
        return template
                .replace("{{prev}}", prev)
                .replace("{{goal}}", goal)
                .replace("{{step}}", step.title() == null ? "" : step.title());
    }

    /** 上游输出：优先直接依赖，其次全流程最后一段输出 */
    private String lastOutput(TaskPlan.PlanStep step, Map<String, String> outputs) {
        StringBuilder buffer = new StringBuilder();
        for (String dep : step.dependsOnOrEmpty()) {
            String text = outputs.get(dep);
            if (text != null && !text.isBlank()) {
                buffer.append(text).append("\n\n");
            }
        }
        if (!buffer.isEmpty()) {
            return truncate(buffer.toString().strip(), 8_000);
        }
        String last = "";
        for (String value : outputs.values()) {
            last = value;
        }
        return truncate(last, 8_000);
    }

    /** 工具参数补全：静态参数里的占位符替换为上一步输出 */
    private Map<String, Object> resolveArgs(TaskPlan.PlanStep step, Map<String, String> outputs) {
        Map<String, Object> args = new LinkedHashMap<>();
        if (step.toolArgs() != null) {
            step.toolArgs().forEach((key, value) -> {
                if (value instanceof String text) {
                    args.put(key, text.replace("$prev", lastOutput(step, outputs))
                            .replace("{{prev}}", lastOutput(step, outputs)));
                } else {
                    args.put(key, value);
                }
            });
        }
        return args;
    }

    /** 断点续跑位点：取第一个未成功的步骤序号；全部成功时从头开始（重新执行场景） */
    /**
     * 推断断点续跑位点（T-M2-13）：返回第一个「未成功且未跳过」节点的序号。
     *
     * <p>步骤按 seq 升序推进，第一个未成功步骤之前的步骤必然全部成功，
     * 因此它自己就是最合理的续跑起点；全部完成时返回 1，由上层决定是否拒绝启动。</p>
     */
    private int nextResumeSeq(ExecutionEntity task, TaskPlan plan) {
        List<ExecutionNodeEntity> rows = taskStore.nodes(task.getId());
        int maxSeq = 0;
        for (ExecutionNodeEntity row : rows) {
            maxSeq = Math.max(maxSeq, row.getSeq());
            if (!"SUCCESS".equals(row.getStatus()) && !"SKIPPED".equals(row.getStatus())) {
                return Math.max(1, row.getSeq());
            }
        }
        // 所有节点都已完成：续跑位点指向计划末尾之后（计划步数 + 1），
        // 保证主循环不会因为「resumeSeq 回落到 1」而把已成功的步骤全部重跑。
        return maxSeq + 1;
    }

    /** 兜底失败收口：执行线程异常时也必须把任务置为 FAILED，禁止停在 RUNNING */
    private void failSafe(String taskId, String reason) {
        try {
            // 已处于终态的任务不能再迁移（会抛 409 并把真实原因吞掉），先判断一次
            ExecutionEntity current = taskStore.find(taskId).orElse(null);
            if (current == null || TaskStatus.parse(current.getStatus()).terminal()) {
                log.warn("任务已不存在或已是终态，跳过失败收口：taskId={} status={}",
                        taskId, current == null ? "null" : current.getStatus());
                return;
            }
            state.finish(taskId, TaskStatus.FAILED, reason);
        } catch (Exception e) {
            log.error("任务失败收口异常，taskId={}，原因：{}", taskId, e.getMessage());
        }
    }

    /** 产物与沙箱收尾：任务结束后回收沙箱，工作空间数据保留 */
    private void releaseSandbox(MutableContext ctx) {
        if (ctx.sandboxId == null) {
            return;
        }
        try {
            sandboxService.recycle(ctx.sandboxId);
        } catch (Exception e) {
            log.warn("回收沙箱失败（不影响任务结果）：sandboxId={}，原因：{}", ctx.sandboxId, e.getMessage());
        }
    }

    /** 按需分配沙箱：只有代码执行类工具才需要，避免白占配额 */
    private void ensureSandbox(MutableContext ctx, String toolName) {
        if (ctx.sandboxId != null || !"code_run".equals(toolName)) {
            return;
        }
        try {
            if (ctx.workspaceId == null || ctx.workspaceId.isBlank()) {
                // 任务未指定工作空间时，显式落到用户个人空间，保证沙箱数据卷有真实挂载目录，
                // 而不是匿名沙箱（前端沙箱页会把它显示为「未绑定」，也无法在文件中心找到产物）
                ctx.workspaceId = workspaceService.ensureDefaultWorkspace().id();
            }
            SandboxDtos.SandboxView view = sandboxService.allocate(ctx.workspaceId, ctx.taskId);
            ctx.sandboxId = view.id();
        } catch (Exception e) {
            // 沙箱分配失败不阻断整条链路：code_run 会以参数缺失的形式给出明确失败
            log.warn("分配沙箱失败：taskId={}，原因：{}", ctx.taskId, e.getMessage());
        }
    }

    /** 审计文案截断 */
    private String summarize(String text) {
        return truncate(text == null ? "" : text.replaceAll("\\s+", " ").strip(), 120);
    }

    private String truncate(String text, int limit) {
        if (text == null) {
            return "";
        }
        return text.length() > limit ? text.substring(0, limit) + "…" : text;
    }

    /**
     * 执行期可变上下文。
     *
     * <p>单独定义而不是复用 {@link ToolContext}：沙箱是按需分配的，
     * 记录不可变，而执行器需要在运行中回填 sandboxId。</p>
     */
    private class MutableContext {
        private final String taskId;
        /** 工作空间 ID：任务未指定时在分配沙箱前回填为个人空间，故不可为 final */
        private String workspaceId;
        /** 步骤输出簿（执行器维护，按 stepId 存档）；工具运行时取最近一条作为「上一步结果」 */
        private final Map<String, String> outputs;
        /** 沙箱 ID：按需分配后回填 */
        private String sandboxId;
        /** 任务选定的产物输出格式（已规范化，空表示未指定） */
        private final String outputFormat;
        /** 任务标题：产物按任务名称归目录用 */
        private final String taskTitle;
        /** trace 归因维度（T-M10-04）：租户 / 用户 / 智能体，由主循环按任务记录回填 */
        private String traceTenantId;
        private String traceUserId;
        private String traceAgentId;

        MutableContext(String taskId, String workspaceId, Map<String, String> outputs,
                       String outputFormat, String taskTitle) {
            this.taskId = taskId;
            this.workspaceId = workspaceId;
            this.outputs = outputs;
            this.outputFormat = outputFormat == null ? "" : outputFormat;
            this.taskTitle = taskTitle == null ? "" : taskTitle;
        }

        /** 转成工具契约上下文：变量表放「上一步结果」与任务产物格式，工具可按需取用 */
        ToolContext toToolContext(String stepId) {
            Map<String, Object> variables = new LinkedHashMap<>();
            variables.put("prevOutput", lastValue());
            variables.put("outputFormat", outputFormat);
            return new ToolContext(taskId, workspaceId, sandboxId, stepId, taskTitle, variables);
        }

        /**
         * 最近一次「有实质内容」的步骤输出。
         *
         * <p>不能简单取最后一条：人工确认步骤只写「人工确认占位步骤已自动通过」这类过程话术，
         * 若把它当上一步结果传下去，生成文档的工具会把这句话当成正文填进第一章，
         * 真正的上游内容（大纲、素材）反而丢失。这里跳过不足 20 字的过程性输出。</p>
         */
        private String lastValue() {
            if (outputs.isEmpty()) {
                return "";
            }
            String last = "";
            for (String value : outputs.values()) {
                last = value;
            }
            String meaningful = "";
            for (String value : outputs.values()) {
                if (value != null && value.strip().length() >= 20) {
                    meaningful = value;
                }
            }
            return meaningful.isBlank() ? last : meaningful;
        }
    }
}
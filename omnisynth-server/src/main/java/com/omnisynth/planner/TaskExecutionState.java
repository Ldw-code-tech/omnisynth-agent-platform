package com.omnisynth.planner;

import com.omnisynth.engine.ExecutionEntity;
import com.omnisynth.engine.ExecutionNodeEntity;
import com.omnisynth.engine.ExecutionRepository;
import com.omnisynth.planner.tools.ToolResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 任务执行状态写入器（T-M2-04）。
 *
 * <p><b>为什么单独抽一个类</b>：执行线程本身不开启事务（一步可能要跑几分钟，
 * 长事务会拖住连接池并造成锁等待），但每次状态变更又必须立即落库，
 * 否则前端 SSE 看不到进度。因此把「开事务写一行」的职责集中在这里，
 * 由执行器按需调用 —— 这是 Spring 自调用（this.xxx）不走代理的规避写法。</p>
 *
 * <p>本类只做数据面写入，不含任何业务判断：状态是否允许迁移由
 * {@link TaskStore#transition} 的守卫负责。</p>
 */
public class TaskExecutionState {

    private static final Logger log = LoggerFactory.getLogger(TaskExecutionState.class);

    private final TaskStore taskStore;
    private final ExecutionRepository executionRepository;
    /** 步骤流推送器（T-M2-06）：每次落库后推一条事件，前端无需轮询 */
    private final TaskEventPublisher eventPublisher;

    public TaskExecutionState(TaskStore taskStore, ExecutionRepository executionRepository,
                              TaskEventPublisher eventPublisher) {
        this.taskStore = taskStore;
        this.executionRepository = executionRepository;
        this.eventPublisher = eventPublisher;
    }

    /**
     * Spring 装配入口（T-M2-04）。
     *
     * <p>本类刻意不加 {@code @Service}：执行器希望它只被当作「事务写入器」使用，
     * 由配置类显式声明 Bean，避免被其它组件误注入后绕过执行器的调用时序。</p>
     */
    public static TaskExecutionState of(TaskStore taskStore, ExecutionRepository executionRepository,
                                        TaskEventPublisher eventPublisher) {
        return new TaskExecutionState(taskStore, executionRepository, eventPublisher);
    }

    /**
     * 标记任务进入执行态：planStatus = EXECUTING，并指定当前步骤与断点序号。
     *
     * <p>同时把主状态拉回 RUNNING（若此前因 HITL 停在 WAITING_HITL），
     * 由 {@link TaskStatus#requireTransition} 守卫合法性。</p>
     */
    @Transactional
    public void markExecuting(String taskId, int resumeSeq) {
        var task = taskStore.find(taskId).orElse(null);
        if (task == null) {
            return;
        }
        task.setPlanStatus(PlanStatus.EXECUTING);
        task.setResumeSeq(Math.max(0, resumeSeq));
        task.setHitlNodeId(null);
        task.setHitlApproved(null);
        task.setHitlOpinion(null);
        task.setErrorMessage(null);
        // 主状态：RUNNING 直接沿用；WAITING_HITL 走合法迁移回 RUNNING；终态不允许再启动（上游已拦）
        if (!TaskStatus.RUNNING.name().equals(task.getStatus())
                && !TaskStatus.parse(task.getStatus()).terminal()) {
            TaskStatus.requireTransition(task.getStatus(), TaskStatus.RUNNING.name());
            task.setStatus(TaskStatus.RUNNING.name());
        }
        if (TaskStatus.RUNNING.name().equals(task.getStatus())) {
            // 重新开跑后旧的停止原因不再成立，清空避免误导
            task.setStopReason(null);
        }
        executionRepository.save(task);
    }

    /** 写入「当前正在执行哪一步」，前端顶部进度条据此显示 */
    @Transactional
    public void currentStep(String taskId, String label) {
        taskStore.find(taskId).ifPresent(task -> {
            task.setCurrentNodeLabel(label);
            executionRepository.save(task);
        });
        // 步骤流：告知前端「现在在跑哪一步」（快照级摘要，不重发全部步骤）
        eventPublisher.task(taskId, "正在执行：" + label);
    }

    /** 累加 Token 消耗（复用 TaskStore 的口径，异常不打断执行） */
    public void addTokens(ExecutionEntity task, long tokens) {
        try {
            taskStore.addTokens(task, tokens);
        } catch (Exception e) {
            log.warn("累计任务 Token 失败，taskId={}，原因：{}", task.getId(), e.getMessage());
        }
    }

    /**
     * 把步骤置为执行中：分配节点行 ID（若是首次执行）、刷新开始时间。
     *
     * @return 真正落库的节点行（可能带新分配的 id）
     */
    @Transactional
    public ExecutionNodeEntity startNode(String taskId, String stepId, String label) {
        ExecutionNodeEntity row = taskStore.node(taskId, stepId).orElseGet(() -> {
            // 计划同步时理论上已建行；这里兜底，防止用户在执行中手工加了步骤
            ExecutionNodeEntity created = new ExecutionNodeEntity();
            created.setId(com.omnisynth.common.Ids.next("taskn"));
            created.setExecutionId(taskId);
            created.setNodeId(stepId);
            return created;
        });
        row.setNodeLabel(label);
        row.setStatus("RUNNING");
        row.setStartedAt(LocalDateTime.now());
        row.setFinishedAt(null);
        row.setDurationMs(0);
        row.setErrorMessage(null);
        ExecutionNodeEntity saved = saveNode(row);
        eventPublisher.step(taskId, stepId, "RUNNING");
        return saved;
    }

    /**
     * 把步骤置为成功：写入输出摘要（作为下游步骤的上下文来源）、产物清单与耗时。
     *
     * @param result 工具 / 模型 / 检索统一结果
     */
    @Transactional
    public ExecutionNodeEntity succeedNode(String taskId, String stepId, ToolResult result, int retryCount) {
        ExecutionNodeEntity row = requireRow(taskId, stepId);
        row.setStatus("SUCCESS");
        row.setRetryCount(retryCount);
        row.setOutputJson(result.summary());
        row.setArtifactsJson(toJson(result.artifacts()));
        row.setFinishedAt(LocalDateTime.now());
        row.setDurationMs(durationOf(row.getStartedAt()));
        row.setErrorMessage(null);
        ExecutionNodeEntity saved = saveNode(row);
        refreshFinishedCount(taskId);
        eventPublisher.step(taskId, stepId, "SUCCESS");
        return saved;
    }

    /**
     * 把步骤置为失败。失败同样保留输出（便于定位），但状态明确标 FAILED，
     * 且下游步骤执行前的依赖校验会拦住它（断点续跑正确性）。
     */
    @Transactional
    public ExecutionNodeEntity failNode(String taskId, String stepId, String message, int retryCount) {
        ExecutionNodeEntity row = requireRow(taskId, stepId);
        row.setStatus("FAILED");
        row.setRetryCount(retryCount);
        row.setErrorMessage(truncate(message, 480));
        row.setFinishedAt(LocalDateTime.now());
        row.setDurationMs(durationOf(row.getStartedAt()));
        ExecutionNodeEntity saved = saveNode(row);
        eventPublisher.step(taskId, stepId, "FAILED");
        return saved;
    }

    /** 跳过步骤（依赖失败 / 人工驳回后不再推进下游） */
    @Transactional
    public void skipNode(String taskId, String stepId, String reason) {
        ExecutionNodeEntity row = taskStore.node(taskId, stepId).orElse(null);
        if (row == null || "SUCCESS".equals(row.getStatus()) || "SKIPPED".equals(row.getStatus())) {
            return;
        }
        row.setStatus("SKIPPED");
        row.setErrorMessage(truncate(reason, 480));
        row.setFinishedAt(LocalDateTime.now());
        saveNode(row);
        refreshFinishedCount(taskId);
        eventPublisher.step(taskId, stepId, "SKIPPED");
    }

    /**
     * 进入人工确认停点：步骤置 WAITING、任务置 WAITING_HITL 并记录挂起步骤。
     *
     * <p>三步写入放在同一事务里，避免出现「步骤等待但任务已失败」这类矛盾状态。
     * 确认/驳回的处理在 T-M2-08 增量补齐。</p>
     */
    @Transactional
    public void waitForHitl(String taskId, TaskPlan.PlanStep step, String reason) {
        ExecutionNodeEntity row = requireRow(taskId, step.stepId());
        row.setStatus("WAITING");
        row.setErrorMessage(truncate(reason, 480));
        saveNode(row);
        taskStore.find(taskId).ifPresent(task -> {
            TaskStatus.requireTransition(task.getStatus(), TaskStatus.WAITING_HITL.name());
            task.setStatus(TaskStatus.WAITING_HITL.name());
            task.setPlanStatus(PlanStatus.CONFIRMED);
            task.setHitlNodeId(step.stepId());
            task.setHitlApproved(null);
            task.setHitlOpinion(reason);
            // 续跑位点指向挂起步骤：确认后从这里继续
            task.setResumeSeq(row.getSeq());
            executionRepository.save(task);
        });
        // 步骤流：前端据此弹出人工确认卡片（完整确认交互在 T-M2-08）
        eventPublisher.step(taskId, step.stepId(), "WAITING");
        eventPublisher.task(taskId, "等待人工确认：" + step.title());
    }

    /** 任务主记录同步：已确认 / 已停止 */
    @Transactional
    public void finish(String taskId, TaskStatus target, String stopReason) {
        taskStore.find(taskId).ifPresent(task -> taskStore.transition(task, target, stopReason));
    }

    /** 手工保存任务主记录（执行器改字段后用） */
    @Transactional
    public void saveTask(ExecutionEntity task) {
        executionRepository.save(task);
    }

    /* ============================================================
     * 内部工具
     * ============================================================ */

    private ExecutionNodeEntity requireRow(String taskId, String stepId) {
        return taskStore.node(taskId, stepId).orElseThrow(() ->
                new IllegalStateException("执行节点不存在：" + taskId + "/" + stepId));
    }

    private ExecutionNodeEntity saveNode(ExecutionNodeEntity row) {
        return taskStore.nodeRepository().save(row);
    }

    /**
     * 刷新任务主记录的已完成步骤数。
     *
     * <p>口径与 {@link TaskViewAssembler#progress} 对齐：SUCCESS 与 SKIPPED 都算推进，
     * FAILED / WAITING 不算，保证列表页进度条与详情页步骤流一致。</p>
     */
    private void refreshFinishedCount(String taskId) {
        taskStore.find(taskId).ifPresent(task -> {
            List<ExecutionNodeEntity> rows = taskStore.nodes(taskId);
            int finished = (int) rows.stream()
                    .filter(r -> "SUCCESS".equals(r.getStatus()) || "SKIPPED".equals(r.getStatus()))
                    .count();
            task.setFinishedNodes(finished);
            task.setTotalNodes(rows.size());
            executionRepository.save(task);
        });
    }

    private long durationOf(LocalDateTime startedAt) {
        return startedAt == null ? 0 : Math.max(0, Duration.between(startedAt, LocalDateTime.now()).toMillis());
    }

    private String truncate(String text, int limit) {
        if (text == null) {
            return null;
        }
        String normalized = text.strip();
        return normalized.length() > limit ? normalized.substring(0, limit) + "…" : normalized;
    }

    /** 产物清单序列化：失败不影响主流程（产物写不进 JSON 只是前端少个下载入口） */
    private String toJson(List<ToolResult.Artifact> artifacts) {
        if (artifacts == null || artifacts.isEmpty()) {
            return null;
        }
        try {
            return taskStore.toJson(artifacts);
        } catch (Exception e) {
            log.warn("步骤产物清单序列化失败：{}", e.getMessage());
            return null;
        }
    }
}
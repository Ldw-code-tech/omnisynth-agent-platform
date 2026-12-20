package com.omnisynth.dispatch;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.developer.DeveloperService;
import com.omnisynth.engine.ExecutionDtos;
import com.omnisynth.engine.ExecutionService;
import com.omnisynth.notification.NotificationService;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 定时调度注册与执行服务（T-M7-01 / 05 / 06 / 07 / 08 / 10 / 11）。
 *
 * <p>注册、执行、治理集中在一个入口，避免「注册在 A 类、执行在 B 类、重试在 C 类」
 * 造成状态不一致：</p>
 * <ul>
 *   <li>注册：把 os_dispatch_task 的调度配置写进 Quartz，JobKey 由任务 ID 派生，天然幂等；</li>
 *   <li>执行：到点后复用既有执行链路（DAG 走 ExecutionService，ROLE 走调度执行服务），
 *       产物回写同一条任务与执行记录，不新建并行执行表；</li>
 *   <li>治理：失败指数退避重试、超上限停机并通知、同租户并发排队、调度计量并入开发者账单。</li>
 * </ul>
 */
@Service
public class DispatchScheduleService {

    private static final Logger log = LoggerFactory.getLogger(DispatchScheduleService.class);
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Set<String> TERMINAL = Set.of("SUCCESS", "FAILED", "CANCELLED");

    /** 调度执行不是外部应用调用，单独建账便于运营核算（T-M7-10） */
    public static final String USAGE_APP_ID = "dispatch-center";

    private final DispatchTaskRepository taskRepository;
    private final DispatchService dispatchService;
    private final DispatchExecutionService executionService;
    private final ExecutionService engineExecutionService;
    private final TriggerFactory triggerFactory;
    private final NotificationService notificationService;
    private final ObjectProvider<Scheduler> schedulerProvider;
    private final DispatchQuotaService quotaService;
    private final DeveloperService developerService;
    private final ObjectMapper objectMapper;
    private final TaskExecutor engineExecutor;

    public DispatchScheduleService(DispatchTaskRepository taskRepository,
                                   DispatchService dispatchService,
                                   DispatchExecutionService executionService,
                                   ExecutionService engineExecutionService,
                                   TriggerFactory triggerFactory,
                                   NotificationService notificationService,
                                   ObjectProvider<Scheduler> schedulerProvider,
                                   DispatchQuotaService quotaService,
                                   DeveloperService developerService,
                                   ObjectMapper objectMapper,
                                   @Qualifier("engineExecutor") TaskExecutor engineExecutor) {
        this.taskRepository = taskRepository;
        this.dispatchService = dispatchService;
        this.executionService = executionService;
        this.engineExecutionService = engineExecutionService;
        this.triggerFactory = triggerFactory;
        this.notificationService = notificationService;
        this.schedulerProvider = schedulerProvider;
        this.quotaService = quotaService;
        this.developerService = developerService;
        this.objectMapper = objectMapper;
        this.engineExecutor = engineExecutor;
    }

    /* ============================================================
     * 注册 / 注销 / 启停
     * ============================================================ */

    /**
     * 注册任务调度：先清旧触发器与旧 Job 再注册新的，保证改配置后不残留旧计划。
     *
     * <p>Quartz 不可用时只保留库内配置不抛错——用户保存动作不应因调度器异常失败，
     * 等调度器恢复后由启动补偿重新注册。</p>
     */
    public void register(DispatchTaskEntity task) {
        if (task == null) {
            return;
        }
        if (task.getScheduleType() == null || task.getScheduleType().isBlank()) {
            unregister(task);
            return;
        }
        Scheduler scheduler = scheduler();
        if (scheduler == null) {
            log.warn("Quartz 调度器不可用，调度配置已保存但未注册：taskId={}", task.getId());
            return;
        }
        try {
            JobKey jobKey = new JobKey(triggerFactory.jobKey(task), TriggerFactory.GROUP);
            for (Trigger existing : scheduler.getTriggersOfJob(jobKey)) {
                scheduler.unscheduleJob(existing.getKey());
            }
            scheduler.deleteJob(jobKey);
            if (Boolean.TRUE.equals(task.getScheduleEnabled())) {
                scheduler.scheduleJob(triggerFactory.buildJobDetail(task), triggerFactory.buildTrigger(task));
            }
            refreshNextFireAt(task);
            log.info("调度任务已注册：taskId={} type={} enabled={}",
                    task.getId(), task.getScheduleType(), task.getScheduleEnabled());
        } catch (SchedulerException | RuntimeException e) {
            log.error("调度注册失败：taskId={}", task.getId(), e);
            throw new BizException(500, "调度注册失败：" + e.getMessage());
        }
    }

    /** 注销调度：任务删除或改回手动任务时调用 */
    public void unregister(DispatchTaskEntity task) {
        if (task == null) {
            return;
        }
        Scheduler scheduler = scheduler();
        if (scheduler == null) {
            return;
        }
        try {
            scheduler.deleteJob(new JobKey(triggerFactory.jobKey(task), TriggerFactory.GROUP));
        } catch (SchedulerException e) {
            log.warn("注销调度失败：taskId={}", task.getId(), e);
        }
    }

    /** 暂停：保留触发器定义，恢复时无需重建 */
    public void pause(DispatchTaskEntity task) {
        Scheduler scheduler = scheduler();
        if (scheduler == null) {
            return;
        }
        try {
            scheduler.pauseJob(new JobKey(triggerFactory.jobKey(task), TriggerFactory.GROUP));
        } catch (SchedulerException e) {
            throw new BizException(500, "暂停调度失败：" + e.getMessage());
        }
    }

    /** 恢复：Job 已在调度器中则直接恢复，否则重建 */
    public void resume(DispatchTaskEntity task) {
        Scheduler scheduler = scheduler();
        if (scheduler == null) {
            return;
        }
        try {
            JobKey jobKey = new JobKey(triggerFactory.jobKey(task), TriggerFactory.GROUP);
            if (scheduler.checkExists(jobKey)) {
                scheduler.resumeJob(jobKey);
            } else {
                register(task);
            }
        } catch (SchedulerException e) {
            throw new BizException(500, "恢复调度失败：" + e.getMessage());
        }
    }

    /** 立即触发一次（不影响周期计划），用于前端「立即执行」 */
    public void fireNow(DispatchTaskEntity task) {
        LocalDateTime now = LocalDateTime.now();
        Trigger once = TriggerBuilder.newTrigger()
                .withIdentity("dispatch-once-" + task.getId() + "-" + System.nanoTime(), TriggerFactory.GROUP)
                .forJob(new JobKey(triggerFactory.jobKey(task), TriggerFactory.GROUP))
                .startAt(toDate(now))
                .build();
        Scheduler scheduler = scheduler();
        if (scheduler == null) {
            triggerAsync(task, "调度器不可用，改由应用线程直接执行");
            return;
        }
        try {
            JobKey jobKey = new JobKey(triggerFactory.jobKey(task), TriggerFactory.GROUP);
            if (scheduler.checkExists(jobKey)) {
                scheduler.scheduleJob(once);
            } else {
                scheduler.scheduleJob(triggerFactory.buildJobDetail(task), once);
            }
        } catch (SchedulerException e) {
            throw new BizException(500, "立即执行失败：" + e.getMessage());
        }
    }

    /**
     * 启动补偿（T-M7-06）：应用就绪后以数据库为准，把启用调度的任务全部重新注册，
     * 保证「库里开着 = 调度器里跑着」；并补跑宕机期间错过的执行。
     *
     * <p>注册动作本身幂等，多实例各自注册同一份 JobKey 不会产生重复触发器；
     * 补跑则会真正执行任务，因此按分片归属处理后交给 {@link #compensateMissed}。</p>
     */
    @EventListener(ApplicationReadyEvent.class)
    public void restoreOnStartup() {
        if (scheduler() == null) {
            return;
        }
        List<DispatchTaskEntity> tasks = taskRepository.findByScheduleEnabledTrue();
        int restored = 0;
        for (DispatchTaskEntity task : tasks) {
            if (task.getScheduleType() == null || task.getScheduleType().isBlank()) {
                continue;
            }
            try {
                register(task);
                restored++;
            } catch (RuntimeException e) {
                log.warn("启动恢复调度失败：taskId={}", task.getId(), e);
            }
        }
        log.info("定时调度启动恢复完成：{} / {}（分片 {}/{}）", restored, tasks.size(),
                quotaService.shardIndex() + 1, quotaService.shardTotal());
        compensateMissed(tasks);
    }

    /**
     * 错过任务补偿：下次执行时间已过期的启用任务立即补跑一次。
     *
     * <p>补跑绕过 Quartz 直接扫库，多实例同时启动会各自补一遍，因此先按任务 ID 分片
     * （T-M7-06），每个实例只处理归属自己的那一份；单分片部署时全部归属当前实例，
     * 行为与分片前一致。</p>
     */
    void compensateMissed(List<DispatchTaskEntity> tasks) {
        LocalDateTime now = LocalDateTime.now();
        int skipped = 0;
        for (DispatchTaskEntity task : tasks) {
            LocalDateTime next = task.getNextFireAt();
            if (next == null || next.isAfter(now)) {
                continue;
            }
            if (!quotaService.ownsShard(task.getId())) {
                skipped++;
                continue;
            }
            log.info("补充执行错过的调度任务：taskId={} 原计划 {}", task.getId(), next);
            triggerAsync(task, "补充执行：计划时间 " + next.format(TIME_FMT));
        }
        if (skipped > 0) {
            log.info("错过任务补偿：{} 条归属其它分片，由对应实例补跑", skipped);
        }
    }

    /* ============================================================
     * 到点执行
     * ============================================================ */

    /**
     * Quartz 触发入口：每次到点执行一次。
     *
     * <p>执行前先占任务租约（T-M7-06）：租约被存活实例持有时直接跳过，避免故障转移
     * 判定期间同一任务被两个实例各跑一遍；成功清零失败计数并推进下次执行时间；
     * 失败按指数退避安排重试，超过上限置 blocked 并停机通知，避免任务无限重试拖垮配额。</p>
     */
    public void fire(String taskId, String tenantId) {
        DispatchTaskEntity task = findTask(taskId, tenantId);
        if (task == null) {
            log.warn("调度任务不存在，忽略本次触发：taskId={}", taskId);
            return;
        }
        if (task.getScheduleType() == null || !Boolean.TRUE.equals(task.getScheduleEnabled())) {
            log.info("调度任务已停用，跳过本次触发：taskId={}", taskId);
            return;
        }
        if (!quotaService.tryAcquireLease(taskId)) {
            log.info("调度任务已由其它实例执行中，跳过本次触发：taskId={}", taskId);
            return;
        }
        try {
            quotaService.acquire(task.getTenantId());
        } catch (BizException queued) {
            quotaService.releaseLease(taskId);
            // 同租户并发达上限：排队重排，不消耗重试次数
            LocalDateTime retryAt = LocalDateTime.now().plusSeconds(quotaService.busyRetrySeconds());
            task.setNextFireAt(retryAt);
            task.setUpdatedAt(LocalDateTime.now());
            taskRepository.save(task);
            log.warn("租户调度并发达上限，任务排队：taskId={} retryAt={}", taskId, retryAt);
            return;
        }
        try {
            task.setLastFireAt(LocalDateTime.now());
            String summary = execute(task);
            task.setRetryCount(0);
            task.setStatus("review");
            advanceNextFireAt(task);
            appendSchedulerEvent(task, "SCHEDULE", "定时触发成功" + summary);
            recordUsage(task);
            notifyOwner(task, "定时任务执行完成",
                    "任务「" + task.getTitle() + "」已按计划执行完成，等待验收。");
        } catch (Exception error) {
            handleFailure(task, error);
        } finally {
            quotaService.release(task.getTenantId());
            quotaService.releaseLease(taskId);
        }
    }

    /** 统一执行分派：DAG 走工作流引擎，其余走既有调度执行链路 */
    private String execute(DispatchTaskEntity task) {
        if ("DAG".equals(task.getMode()) && task.getWorkflowId() != null) {
            Map<String, Object> input = parseInput(task.getPayloadJson());
            input.put("taskId", task.getId());
            input.put("title", task.getTitle());
            input.put("trigger", "定时");
            ExecutionDtos.ExecutionDto execution = engineExecutionService.run(
                    task.getWorkflowId(), new ExecutionDtos.RunRequest(input, "定时"));
            dispatchService.markExecutionStarted(task.getId(), execution.id());
            task.setExecutionId(execution.id());
            watchExecution(task, execution.id());
            return "，执行 ID：" + execution.id();
        }
        DispatchDtos.RunResult result = executionService.run(task.getId());
        if (result == null || result.executionId() == null) {
            return "";
        }
        // 手动派发的执行 ID 同样要回写给任务，前端「产物入口」才能跳到对应执行记录
        task.setExecutionId(result.executionId());
        return "，执行 ID：" + result.executionId();
    }

    /** 工作流异步推进：引擎在后台跑，这里轮询终态并幂等回写任务 */
    private void watchExecution(DispatchTaskEntity task, String executionId) {
        String actor = task.getCreatedBy();
        String taskId = task.getId();
        engineExecutor.execute(() -> {
            ActorContext.set(actor == null || actor.isBlank() ? "scheduler" : actor);
            try {
                for (int attempt = 0; attempt < 90; attempt++) {
                    ExecutionDtos.ExecutionDto detail = engineExecutionService.detail(executionId);
                    if (detail != null && TERMINAL.contains(detail.status())) {
                        boolean success = "SUCCESS".equals(detail.status());
                        dispatchService.markExecutionFinished(taskId, success ? "review" : "blocked",
                                "定时执行" + detail.statusText(),
                                "{\"executionId\":\"" + executionId + "\",\"status\":\"" + detail.status() + "\"}");
                        if (!success) {
                            notifyOwner(task, "定时任务执行失败",
                                    "任务「" + task.getTitle() + "」工作流执行失败，请到执行记录排查。");
                        }
                        return;
                    }
                    Thread.sleep(2000L);
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException ignored) {
                // 轮询异常不影响任务本身，执行记录页可查详情
            } finally {
                ActorContext.clear();
            }
        });
    }

    /** 失败处理：指数退避重试，超上限置 blocked、停机并通知 */
    private void handleFailure(DispatchTaskEntity task, Exception error) {
        int retry = task.getRetryCount() == null ? 0 : task.getRetryCount();
        int maxRetry = quotaService.maxRetry();
        String message = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
        if (retry < maxRetry) {
            int nextAttempt = retry + 1;
            long delay = quotaService.retryDelaySeconds(nextAttempt);
            LocalDateTime retryAt = LocalDateTime.now().plusSeconds(delay);
            task.setRetryCount(nextAttempt);
            task.setNextFireAt(retryAt);
            task.setUpdatedAt(LocalDateTime.now());
            taskRepository.save(task);
            appendSchedulerEvent(task, "SCHEDULE_RETRY",
                    "第 " + nextAttempt + " 次执行失败：" + message + "，" + delay + " 秒后（"
                            + retryAt.format(TIME_FMT) + "）重试");
            scheduleRetryOnce(task, retryAt);
            log.warn("定时任务执行失败，安排重试：taskId={} attempt={} delay={}s retryAt={}",
                    task.getId(), nextAttempt, delay, retryAt);
            return;
        }
        task.setStatus("blocked");
        task.setScheduleEnabled(false);
        task.setNextFireAt(null);
        task.setUpdatedAt(LocalDateTime.now());
        taskRepository.save(task);
        unregister(task);
        appendSchedulerEvent(task, "SCHEDULE_FAILED",
                "连续失败 " + (retry + 1) + " 次，已停止调度：" + message);
        notifyOwner(task, "定时任务已停止",
                "任务「" + task.getTitle() + "」连续失败 " + (retry + 1) + " 次，已自动停止调度，请排查后重新启用。");
        log.error("定时任务超过重试上限，停止调度：taskId={}", task.getId(), error);
    }

    /** 单次重试触发器：独立 key，不影响周期计划 */
    private void scheduleRetryOnce(DispatchTaskEntity task, LocalDateTime at) {
        Scheduler scheduler = scheduler();
        if (scheduler == null) {
            return;
        }
        try {
            JobKey jobKey = new JobKey(triggerFactory.jobKey(task), TriggerFactory.GROUP);
            Trigger once = TriggerBuilder.newTrigger()
                    .withIdentity("dispatch-retry-" + task.getId() + "-" + System.nanoTime(), TriggerFactory.GROUP)
                    .forJob(jobKey)
                    .startAt(toDate(at))
                    .build();
            if (scheduler.checkExists(jobKey)) {
                scheduler.scheduleJob(once);
            } else {
                scheduler.scheduleJob(triggerFactory.buildJobDetail(task), once);
            }
        } catch (SchedulerException e) {
            log.warn("安排重试触发失败：taskId={}", task.getId(), e);
        }
    }

    /** 补偿执行：跳过 Quartz 直接异步跑一次，用于启动补偿与调度器降级场景 */
    void triggerAsync(DispatchTaskEntity task, String reason) {
        String taskId = task.getId();
        String tenantId = task.getTenantId();
        String actor = task.getCreatedBy();
        engineExecutor.execute(() -> {
            ActorContext.set(actor == null || actor.isBlank() ? "scheduler" : actor);
            try {
                log.info("补充执行调度任务：taskId={} reason={}", taskId, reason);
                fire(taskId, tenantId);
            } finally {
                ActorContext.clear();
            }
        });
    }

    /* ============================================================
     * 内部工具
     * ============================================================ */

    /** 成功执行后推进下次执行时间；一次性任务执行完自动停机 */
    private void advanceNextFireAt(DispatchTaskEntity task) {
        LocalDateTime next = triggerFactory.nextFireTime(task, LocalDateTime.now());
        task.setNextFireAt(next);
        if (TriggerFactory.TYPE_ONCE.equalsIgnoreCase(task.getScheduleType()) && next == null) {
            task.setScheduleEnabled(false);
            unregister(task);
        }
        task.setUpdatedAt(LocalDateTime.now());
        taskRepository.save(task);
    }

    /** 注册后回写下次执行时间，供列表页展示 */
    void refreshNextFireAt(DispatchTaskEntity task) {
        task.setNextFireAt(Boolean.TRUE.equals(task.getScheduleEnabled())
                ? triggerFactory.nextFireTime(task, LocalDateTime.now()) : null);
        task.setUpdatedAt(LocalDateTime.now());
        taskRepository.save(task);
    }

    /**
     * 调度计量（T-M7-10）：一次调度执行计 1 次调用，写入开发者月度账期同一张
     * omni_dev_usage 表（appId=dispatch-center，keyId=租户 ID），不重复计量；
     * 计量失败只告警不回滚执行结果。
     */
    private void recordUsage(DispatchTaskEntity task) {
        try {
            boolean recorded = developerService.recordScheduleUsage(task.getTenantId(), 0L);
            if (!recorded) {
                log.warn("租户调度计量已达配额上限，任务照常运行：taskId={} tenant={}",
                        task.getId(), task.getTenantId());
            }
        } catch (RuntimeException e) {
            log.warn("调度计量写入失败：taskId={}", task.getId(), e);
        }
    }

    private DispatchTaskEntity findTask(String taskId, String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            return taskRepository.findById(taskId).orElse(null);
        }
        return taskRepository.findByIdAndTenantId(taskId, tenantId).orElse(null);
    }

    private Scheduler scheduler() {
        try {
            return schedulerProvider.getIfAvailable();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void appendSchedulerEvent(DispatchTaskEntity task, String type, String content) {
        try {
            dispatchService.appendExecutionEvent(task.getId(), type, "SYSTEM", "scheduler", content, null);
        } catch (RuntimeException e) {
            log.warn("调度事件留痕失败：taskId={}", task.getId(), e);
        }
    }

    private void notifyOwner(DispatchTaskEntity task, String title, String content) {
        try {
            notificationService.notify(task.getCreatedBy(), title, content, "调度中心", "dispatch", task.getId());
        } catch (RuntimeException e) {
            log.warn("调度通知失败：taskId={}", task.getId(), e);
        }
    }

    private Map<String, Object> parseInput(String json) {
        Map<String, Object> input = new LinkedHashMap<>();
        if (json == null || json.isBlank()) {
            return input;
        }
        try {
            Map<String, Object> parsed = objectMapper.readValue(json,
                    new TypeReference<LinkedHashMap<String, Object>>() {
                    });
            return parsed == null ? input : parsed;
        } catch (Exception e) {
            input.put("raw", json);
            return input;
        }
    }

    private Date toDate(LocalDateTime time) {
        return Date.from(time.atZone(ZoneId.systemDefault()).toInstant());
    }
}

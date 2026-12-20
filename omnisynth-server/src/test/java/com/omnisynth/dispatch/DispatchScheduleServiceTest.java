package com.omnisynth.dispatch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.developer.DeveloperService;
import com.omnisynth.engine.ExecutionDtos;
import com.omnisynth.engine.ExecutionService;
import com.omnisynth.notification.NotificationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.task.TaskExecutor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T-M7-05 / 06 / 07 / 08 / 10 / 11：调度执行治理回归。
 *
 * <p>重点验证四类容易被漏掉的行为：</p>
 * <ul>
 *   <li>失败按指数退避重试，超过上限停机并通知（T-M7-07 / 08）；</li>
 *   <li>同租户并发超限时排队重排，不消耗重试次数（T-M7-11）；</li>
 *   <li>启动补偿只补跑真正错过执行的任务（T-M7-06）；</li>
 *   <li>一次成功执行只计量一次，且写进开发者同一张账期表（T-M7-10）。</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DispatchScheduleServiceTest {

    @Mock
    private DispatchTaskRepository taskRepository;
    @Mock
    private DispatchService dispatchService;
    @Mock
    private DispatchExecutionService executionService;
    @Mock
    private ExecutionService engineExecutionService;
    @Mock
    private NotificationService notificationService;
    @Mock
    private ObjectProvider<Scheduler> schedulerProvider;
    @Mock
    private DeveloperService developerService;
    @Mock
    private TaskExecutor engineExecutor;

    private DispatchQuotaService quotaService;
    private DispatchScheduleService service;

    /** 同步执行器：把异步补偿/轮询直接跑在当前线程，便于断言 */
    private final TaskExecutor directExecutor = Runnable::run;

    @BeforeEach
    void setUp() {
        quotaService = new DispatchQuotaService(2, 3, 60, 30);
        service = new DispatchScheduleService(taskRepository, dispatchService, executionService,
                engineExecutionService, new TriggerFactory(), notificationService,
                schedulerProvider, quotaService, developerService, new ObjectMapper(), directExecutor);
        ActorContext.set("刘董");
    }

    @AfterEach
    void tearDown() {
        ActorContext.clear();
    }

    private ExecutionDtos.ExecutionDto execution(String status, String statusText) {
        return new ExecutionDtos.ExecutionDto("e-10", "wf-1", "周会流程", status, statusText,
                "定时", "刘董", "n-1", "会议通知", 50, 2, 1,
                "2026-12-18 09:00:00", null, 0L, null, List.of(), null);
    }

    private DispatchTaskEntity cronTask(String id) {
        DispatchTaskEntity task = new DispatchTaskEntity();
        task.setId(id);
        task.setTenantId("t-1");
        task.setProjectId("dp-1");
        task.setTitle("每日巡检");
        task.setMode("ROLE");
        task.setStatus("active");
        task.setScheduleType(TriggerFactory.TYPE_CRON);
        task.setCronExpression("0 0 9 * * ?");
        task.setScheduleEnabled(true);
        task.setScheduleZone("Asia/Shanghai");
        task.setRetryCount(0);
        task.setCreatedBy("刘董");
        task.setCreatedAt(LocalDateTime.now());
        task.setUpdatedAt(LocalDateTime.now());
        return task;
    }

    @Test
    void successfulFireClearsRetryAndAdvancesNextFire() {
        DispatchTaskEntity task = cronTask("dt-1");
        task.setRetryCount(2);
        when(taskRepository.findByIdAndTenantId("dt-1", "t-1")).thenReturn(Optional.of(task));
        when(executionService.run("dt-1")).thenReturn(new DispatchDtos.RunResult("e-1", "SUCCESS", "完成"));

        service.fire("dt-1", "t-1");

        assertEquals(0, task.getRetryCount());
        assertEquals("review", task.getStatus());
        assertEquals("e-1", task.getExecutionId());
        assertTrue(task.getNextFireAt().isAfter(LocalDateTime.now()), "下次执行时间应被推进");
        verify(developerService).recordScheduleUsage("t-1", 0L);
        verify(notificationService).notify(eq("刘董"), contains("执行完成"), anyString(), anyString(),
                anyString(), eq("dt-1"));
    }

    @Test
    void failureSchedulesRetryWithBackoff() {
        DispatchTaskEntity task = cronTask("dt-2");
        when(taskRepository.findByIdAndTenantId("dt-2", "t-1")).thenReturn(Optional.of(task));
        when(executionService.run("dt-2")).thenThrow(new IllegalStateException("模型网关超时"));

        service.fire("dt-2", "t-1");

        assertEquals(1, task.getRetryCount(), "第一次失败应记一次重试");
        assertEquals("active", task.getStatus(), "未达上限不应停机");
        assertTrue(task.getNextFireAt().isAfter(LocalDateTime.now()));
        verify(dispatchService).appendExecutionEvent(eq("dt-2"), eq("SCHEDULE_RETRY"), eq("SYSTEM"),
                eq("scheduler"), contains("模型网关超时"), any());
        verify(notificationService, never()).notify(anyString(), contains("已停止"), anyString(), anyString(),
                anyString(), anyString());
    }

    @Test
    void exceedingMaxRetryStopsScheduleAndNotifies() {
        DispatchTaskEntity task = cronTask("dt-3");
        task.setRetryCount(3);
        when(taskRepository.findByIdAndTenantId("dt-3", "t-1")).thenReturn(Optional.of(task));
        when(executionService.run("dt-3")).thenThrow(new IllegalStateException("持续失败"));

        service.fire("dt-3", "t-1");

        assertEquals("blocked", task.getStatus());
        assertFalse(task.getScheduleEnabled(), "超过上限必须停止调度");
        assertNull(task.getNextFireAt());
        verify(notificationService).notify(eq("刘董"), contains("已停止"), anyString(), anyString(),
                anyString(), eq("dt-3"));
    }

    @Test
    void tenantConcurrencyLimitQueuesInsteadOfFailing() {
        DispatchTaskEntity first = cronTask("dt-a");
        DispatchTaskEntity second = cronTask("dt-b");
        DispatchTaskEntity third = cronTask("dt-c");
        // 前两个占满配额，第三个必须进入排队
        when(taskRepository.findByIdAndTenantId("dt-a", "t-1")).thenReturn(Optional.of(first));
        when(taskRepository.findByIdAndTenantId("dt-b", "t-1")).thenReturn(Optional.of(second));
        when(taskRepository.findByIdAndTenantId("dt-c", "t-1")).thenReturn(Optional.of(third));
        when(executionService.run(anyString())).thenAnswer(invocation -> {
            // 执行期间不释放许可，模拟并发占用
            return new DispatchDtos.RunResult("e-" + invocation.getArgument(0), "SUCCESS", "完成");
        });

        quotaService.acquire("t-1");
        quotaService.acquire("t-1");
        service.fire("dt-c", "t-1");

        assertEquals(0, third.getRetryCount(), "排队不应消耗重试次数");
        assertTrue(third.getNextFireAt().isAfter(LocalDateTime.now()));
        verify(executionService, never()).run("dt-c");
        quotaService.release("t-1");
        quotaService.release("t-1");
    }

    @Test
    void quotaRejectsBeyondLimitWith429() {
        quotaService.acquire("t-9");
        quotaService.acquire("t-9");

        BizException error = assertThrows(BizException.class, () -> quotaService.acquire("t-9"));

        assertEquals(429, error.getCode());
        assertEquals(2, quotaService.inFlight("t-9"));
        quotaService.release("t-9");
        quotaService.release("t-9");
        assertEquals(0, quotaService.inFlight("t-9"));
    }

    @Test
    void retryDelayGrowsExponentiallyAndCapsAtFiveMinutes() {
        assertEquals(60, quotaService.retryDelaySeconds(1));
        assertEquals(120, quotaService.retryDelaySeconds(2));
        assertEquals(240, quotaService.retryDelaySeconds(3));
        assertEquals(300, quotaService.retryDelaySeconds(4));
        assertEquals(300, quotaService.retryDelaySeconds(10));
    }

    @Test
    void shardAssignmentIsStableAndPartitioned() {
        DispatchQuotaService sharded = new DispatchQuotaService(2, 3, 60, 30, 3, 1, 300);
        int owned = 0;
        for (int i = 0; i < 30; i++) {
            String taskId = "dt-" + i;
            // 同一任务在任何时刻的归属必须稳定，否则补偿会被重复执行
            assertEquals(sharded.ownsShard(taskId), sharded.ownsShard(taskId));
            if (sharded.ownsShard(taskId)) {
                owned++;
            }
        }
        assertTrue(owned > 0 && owned < 30, "三分片时应有任务归属本实例，但不是全部");
        assertEquals(1, sharded.shardIndex());
        assertEquals(3, sharded.shardTotal());
        assertTrue(new DispatchQuotaService(2, 3, 60, 30).ownsShard("any"),
                "单分片部署时所有任务都归属当前实例");
    }

    @Test
    void missedCompensationSkipsTasksOwnedByOtherShards() {
        DispatchQuotaService sharded = new DispatchQuotaService(2, 3, 60, 30, 2, 0, 300);
        DispatchScheduleService shardedService = new DispatchScheduleService(taskRepository, dispatchService,
                executionService, engineExecutionService, new TriggerFactory(), notificationService,
                schedulerProvider, sharded, developerService, new ObjectMapper(), directExecutor);
        DispatchTaskEntity missed = cronTask("dt-21");
        missed.setNextFireAt(LocalDateTime.now().minusHours(1));
        // 找一个明确不属于本分片的任务 ID
        String foreignId = "dt-22";
        while (sharded.ownsShard(foreignId)) {
            foreignId += "x";
        }
        final String foreignTaskId = foreignId;
        DispatchTaskEntity foreign = cronTask(foreignTaskId);
        foreign.setNextFireAt(LocalDateTime.now().minusHours(1));
        when(taskRepository.findByIdAndTenantId(anyString(), anyString())).thenAnswer(invocation -> {
            String id = invocation.getArgument(0);
            if (id.equals("dt-21")) {
                return Optional.of(missed);
            }
            if (id.equals(foreignTaskId)) {
                return Optional.of(foreign);
            }
            return Optional.empty();
        });
        when(executionService.run(anyString())).thenReturn(new DispatchDtos.RunResult("e-21", "SUCCESS", "完成"));

        shardedService.compensateMissed(List.of(missed, foreign));

        verify(executionService).run("dt-21");
        verify(executionService, never()).run(foreignTaskId);
    }

    @Test
    void leaseBlocksConcurrentOwnerAndAllowsTakeoverAfterExpiry() {
        // TTL≈0 的租约等价于「持有者已失联」，用于验证接管路径
        DispatchQuotaService expiring = new DispatchQuotaService(2, 3, 60, 30, 1, 0, 0);
        assertTrue(expiring.tryAcquireLease("dt-30"));
        assertTrue(expiring.tryAcquireLease("dt-30"), "同一持有者重复占用视为重入");

        DispatchQuotaService normal = new DispatchQuotaService(2, 3, 60, 30, 1, 0, 300);
        assertTrue(normal.tryAcquireLease("dt-30"), "租约已过期，其它实例可接管");
        assertFalse(normal.renewLease("dt-31"), "未持有的租约不能续期");
        normal.releaseLease("dt-30");
        assertEquals(0, normal.activeLeases());
        assertFalse(normal.renewLease("dt-30"), "已释放的租约不能再续期");
    }

    @Test
    void fireSkippedWhenLeaseHeldElsewhere() {
        DispatchQuotaService busyQuota = new DispatchQuotaService(2, 3, 60, 30) {
            @Override
            public boolean tryAcquireLease(String taskId) {
                return false;
            }
        };
        DispatchScheduleService leasedService = new DispatchScheduleService(taskRepository, dispatchService,
                executionService, engineExecutionService, new TriggerFactory(), notificationService,
                schedulerProvider, busyQuota, developerService, new ObjectMapper(), directExecutor);
        DispatchTaskEntity task = cronTask("dt-31");
        when(taskRepository.findByIdAndTenantId("dt-31", "t-1")).thenReturn(Optional.of(task));

        leasedService.fire("dt-31", "t-1");

        verify(executionService, never()).run("dt-31");
        assertEquals(0, task.getRetryCount(), "被其它实例占用不算失败，不消耗重试");
    }

    @Test
    void disabledOrMissingTaskIsSkipped() {
        DispatchTaskEntity task = cronTask("dt-4");
        task.setScheduleEnabled(false);
        when(taskRepository.findByIdAndTenantId("dt-4", "t-1")).thenReturn(Optional.of(task));

        service.fire("dt-4", "t-1");
        service.fire("dt-missing", "t-1");

        verify(executionService, never()).run(anyString());
        verify(taskRepository, never()).save(any(DispatchTaskEntity.class));
    }

    @Test
    void maskedTaskIsTreatedAsManualInRegister() throws SchedulerException {
        DispatchTaskEntity manual = cronTask("dt-5");
        manual.setScheduleType(null);
        Scheduler scheduler = org.mockito.Mockito.mock(Scheduler.class);
        when(schedulerProvider.getIfAvailable()).thenReturn(scheduler);

        service.register(manual);

        verify(scheduler).deleteJob(any(org.quartz.JobKey.class));
        verify(scheduler, never()).scheduleJob(any(org.quartz.JobDetail.class), any(org.quartz.Trigger.class));
    }

    @Test
    void registerWritesNextFireTimeBackForListPage() throws SchedulerException {
        DispatchTaskEntity task = cronTask("dt-6");
        Scheduler scheduler = org.mockito.Mockito.mock(Scheduler.class);
        when(schedulerProvider.getIfAvailable()).thenReturn(scheduler);
        when(scheduler.getTriggersOfJob(any(org.quartz.JobKey.class))).thenReturn(List.of());
        when(taskRepository.save(any(DispatchTaskEntity.class))).thenAnswer(i -> i.getArgument(0));

        service.register(task);

        ArgumentCaptor<DispatchTaskEntity> captor = ArgumentCaptor.forClass(DispatchTaskEntity.class);
        verify(taskRepository).save(captor.capture());
        assertTrue(captor.getValue().getNextFireAt().isAfter(LocalDateTime.now()));
    }

    @Test
    void startupCompensationOnlyReplaysMissedTasks() {
        DispatchTaskEntity missed = cronTask("dt-7");
        missed.setNextFireAt(LocalDateTime.now().minusHours(1));
        DispatchTaskEntity upcoming = cronTask("dt-8");
        upcoming.setNextFireAt(LocalDateTime.now().plusHours(1));
        when(taskRepository.findByIdAndTenantId("dt-7", "t-1")).thenReturn(Optional.of(missed));
        when(executionService.run(anyString())).thenReturn(new DispatchDtos.RunResult("e-9", "SUCCESS", "完成"));

        service.compensateMissed(List.of(missed, upcoming));

        verify(executionService).run("dt-7");
        verify(executionService, never()).run("dt-8");
    }

    @Test
    void onceTaskStopsAfterSingleExecution() {
        DispatchTaskEntity task = cronTask("dt-9");
        task.setScheduleType(TriggerFactory.TYPE_ONCE);
        task.setCronExpression(null);
        task.setRunAt(LocalDateTime.now().plusMinutes(1));
        when(taskRepository.findByIdAndTenantId("dt-9", "t-1")).thenReturn(Optional.of(task));
        when(executionService.run("dt-9")).thenReturn(new DispatchDtos.RunResult("e-9", "SUCCESS", "完成"));

        service.fire("dt-9", "t-1");

        assertFalse(task.getScheduleEnabled(), "一次性任务执行完应自动停机");
        assertNull(task.getNextFireAt());
    }

    @Test
    void dagTaskRunsThroughWorkflowEngineAndBindsExecution() {
        DispatchTaskEntity task = cronTask("dt-10");
        task.setMode("DAG");
        task.setWorkflowId("wf-1");
        task.setPayloadJson("{\"topic\":\"周会\"}");
        when(taskRepository.findByIdAndTenantId("dt-10", "t-1")).thenReturn(Optional.of(task));
        when(engineExecutionService.run(eq("wf-1"), any(ExecutionDtos.RunRequest.class)))
                .thenReturn(execution("RUNNING", "运行中"));
        when(engineExecutionService.detail("e-10")).thenReturn(execution("SUCCESS", "成功"));

        service.fire("dt-10", "t-1");

        verify(engineExecutionService).run(eq("wf-1"), any(ExecutionDtos.RunRequest.class));
        verify(dispatchService).markExecutionStarted("dt-10", "e-10");
        verify(dispatchService).markExecutionFinished(eq("dt-10"), eq("review"), anyString(), contains("e-10"));
        verify(executionService, never()).run(anyString());
    }

    @Test
    void registerFailureIsReportedAsBizError() throws SchedulerException {
        DispatchTaskEntity task = cronTask("dt-11");
        Scheduler scheduler = org.mockito.Mockito.mock(Scheduler.class);
        when(schedulerProvider.getIfAvailable()).thenReturn(scheduler);
        doThrow(new SchedulerException("db down")).when(scheduler).deleteJob(any(org.quartz.JobKey.class));

        BizException error = assertThrows(BizException.class, () -> service.register(task));

        assertEquals(500, error.getCode());
        assertTrue(error.getMessage().contains("调度注册失败"));
    }

    @Test
    void usageFailureDoesNotBreakExecution() {
        DispatchTaskEntity task = cronTask("dt-12");
        when(taskRepository.findByIdAndTenantId("dt-12", "t-1")).thenReturn(Optional.of(task));
        when(executionService.run("dt-12")).thenReturn(new DispatchDtos.RunResult("e-12", "SUCCESS", "完成"));
        when(developerService.recordScheduleUsage(anyString(), anyLong()))
                .thenThrow(new IllegalStateException("计量库不可用"));

        service.fire("dt-12", "t-1");

        assertEquals("review", task.getStatus(), "计量失败不应影响任务状态");
    }
}


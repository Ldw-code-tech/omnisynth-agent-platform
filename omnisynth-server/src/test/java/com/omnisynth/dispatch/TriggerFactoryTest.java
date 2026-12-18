package com.omnisynth.dispatch;

import com.omnisynth.common.BizException;
import org.junit.jupiter.api.Test;
import org.quartz.CronTrigger;
import org.quartz.JobDetail;
import org.quartz.SimpleTrigger;
import org.quartz.Trigger;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T-M7-01 / 02：定时触发器工厂回归。
 *
 * <p>这里覆盖「表达式校验 → 执行时间预览 → 触发器构建」全链路，
 * 确保非法配置在保存阶段就被拦下，而不是等到运行时静默不触发。</p>
 */
class TriggerFactoryTest {

    private final TriggerFactory factory = new TriggerFactory();

    private DispatchTaskEntity task(String type) {
        DispatchTaskEntity task = new DispatchTaskEntity();
        task.setId("dt-1");
        task.setTenantId("t-1");
        task.setScheduleType(type);
        task.setScheduleEnabled(true);
        task.setScheduleZone("Asia/Shanghai");
        return task;
    }

    @Test
    void cronPreviewReturnsRequestedCount() {
        List<String> times = factory.preview(TriggerFactory.TYPE_CRON, "0 0 9 * * ?", null, null, 3);

        assertEquals(3, times.size());
        assertTrue(times.get(0).contains("09:00:00"), "预览时间应落在 9 点：" + times.get(0));
    }

    @Test
    void intervalPreviewStepsByInterval() {
        List<String> times = factory.preview(TriggerFactory.TYPE_INTERVAL, null, 120L, null, 2);

        assertEquals(2, times.size());
        LocalDateTime first = LocalDateTime.parse(times.get(0).replace(' ', 'T'));
        LocalDateTime second = LocalDateTime.parse(times.get(1).replace(' ', 'T'));
        assertEquals(120, java.time.Duration.between(first, second).getSeconds());
    }

    @Test
    void intervalBelowMinimumIsRejected() {
        BizException error = assertThrows(BizException.class,
                () -> factory.assertValid(TriggerFactory.TYPE_INTERVAL, null, 5L, null));

        assertEquals(400, error.getCode());
        assertTrue(error.getMessage().contains("60"));
    }

    @Test
    void invalidCronIsRejectedAtSaveTime() {
        BizException error = assertThrows(BizException.class,
                () -> factory.assertValid(TriggerFactory.TYPE_CRON, "not-a-cron", null, null));

        assertEquals(400, error.getCode());
    }

    @Test
    void unknownScheduleTypeIsRejected() {
        assertThrows(BizException.class,
                () -> factory.assertValid("EVERY_DAY", null, null, null));
    }

    @Test
    void onceWithoutRunAtIsRejected() {
        assertThrows(BizException.class,
                () -> factory.assertValid(TriggerFactory.TYPE_ONCE, null, null, null));
    }

    @Test
    void cronTriggerGetsStableJobKeyAndGroup() {
        DispatchTaskEntity task = task(TriggerFactory.TYPE_CRON);
        task.setCronExpression("0 0/5 * * * ?");

        Trigger trigger = factory.buildTrigger(task);
        JobDetail detail = factory.buildJobDetail(task);

        assertTrue(trigger instanceof CronTrigger);
        assertEquals("0 0/5 * * * ?", ((CronTrigger) trigger).getCronExpression());
        assertEquals("dispatch-job-dt-1", detail.getKey().getName());
        assertEquals(TriggerFactory.GROUP, detail.getKey().getGroup());
        assertEquals("dt-1", detail.getJobDataMap().getString(ScheduledDispatchJob.DATA_TASK_ID));
        assertEquals("t-1", detail.getJobDataMap().getString(ScheduledDispatchJob.DATA_TENANT_ID));
    }

    @Test
    void intervalTriggerUsesSeconds() {
        DispatchTaskEntity task = task(TriggerFactory.TYPE_INTERVAL);
        task.setIntervalSeconds(300L);

        Trigger trigger = factory.buildTrigger(task);

        assertTrue(trigger instanceof SimpleTrigger);
        assertEquals(300_000L, ((SimpleTrigger) trigger).getRepeatInterval());
    }

    @Test
    void nextFireTimeForOnceTaskIsNullAfterRunAtPassed() {
        DispatchTaskEntity task = task(TriggerFactory.TYPE_ONCE);
        task.setRunAt(LocalDateTime.now().minusMinutes(1));

        assertNull(factory.nextFireTime(task, LocalDateTime.now()));
        assertTrue(factory.validate(TriggerFactory.TYPE_ONCE, null, null, task.getRunAt()).contains("不能早于"));
    }

    @Test
    void onceTriggerFiresAtSpecifiedTime() {
        DispatchTaskEntity task = task(TriggerFactory.TYPE_ONCE);
        LocalDateTime runAt = LocalDateTime.now().plusMinutes(10);
        task.setRunAt(runAt);

        Trigger trigger = factory.buildTrigger(task);

        assertTrue(trigger instanceof SimpleTrigger);
        assertEquals(0, ((SimpleTrigger) trigger).getRepeatCount());
        assertEquals(runAt, factory.nextFireTime(task, LocalDateTime.now()));
    }

    @Test
    void nextFireTimeForCronIsInFuture() {
        DispatchTaskEntity task = task(TriggerFactory.TYPE_CRON);
        task.setCronExpression("0 0 9 * * ?");

        LocalDateTime next = factory.nextFireTime(task, LocalDateTime.now());

        assertNotNull(next);
        assertTrue(next.isAfter(LocalDateTime.now()));
    }

    @Test
    void manualTaskHasNoNextFireTime() {
        DispatchTaskEntity task = task(null);

        assertNull(factory.nextFireTime(task, LocalDateTime.now()));
        assertNull(task.getScheduleType());
    }

    @Test
    void invalidZoneFallsBackToShanghai() {
        DispatchTaskEntity task = task(TriggerFactory.TYPE_CRON);
        task.setCronExpression("0 0 9 * * ?");
        task.setScheduleZone("Mars/Olympus");

        assertNotNull(factory.nextFireTime(task, LocalDateTime.now()));
    }
}


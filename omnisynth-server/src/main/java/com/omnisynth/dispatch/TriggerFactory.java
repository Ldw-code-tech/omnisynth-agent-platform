package com.omnisynth.dispatch;

import com.omnisynth.common.BizException;
import org.quartz.CronExpression;
import org.quartz.CronScheduleBuilder;
import org.quartz.CronTrigger;
import org.quartz.JobBuilder;
import org.quartz.JobDetail;
import org.quartz.SimpleScheduleBuilder;
import org.quartz.SimpleTrigger;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.text.ParseException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Date;

/**
 * 三种触发方式工厂（T-M7-02）。
 *
 * <p>把任务上的调度配置翻译成 Quartz Trigger，同时承担「表达式校验」与
 * 「下次执行时间预览」两件事——前端创建表单必须能在保存前拿到 5 次预览，
 * 否则用户无法判断 cron 是否写对。</p>
 *
 * <p>约定：</p>
 * <ul>
 *   <li>CRON：Quartz 6/7 段表达式，支持秒级；</li>
 *   <li>INTERVAL：固定间隔秒数，最小 60 秒（低于 1 分钟的轮询会打爆配额）；</li>
 *   <li>ONCE：指定时间点执行一次，过去时间直接拒绝。</li>
 * </ul>
 */
@Component
public class TriggerFactory {

    private static final Logger log = LoggerFactory.getLogger(TriggerFactory.class);

    public static final String GROUP = "omnisynth-dispatch";
    public static final String TYPE_CRON = "CRON";
    public static final String TYPE_INTERVAL = "INTERVAL";
    public static final String TYPE_ONCE = "ONCE";

    /** 最小间隔：60 秒，避免误配成秒级轮询 */
    public static final long MIN_INTERVAL_SECONDS = 60L;

    private static final DateTimeFormatter PREVIEW_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /**
     * 校验调度配置并返回规范化后的结果。
     *
     * @return 校验通过返回 null；不通过返回面向用户的错误提示
     */
    public String validate(String scheduleType, String cron, Long intervalSeconds, LocalDateTime runAt) {
        if (scheduleType == null || scheduleType.isBlank()) {
            return "请选择触发方式：Cron / 固定间隔 / 一次性";
        }
        switch (scheduleType.toUpperCase()) {
            case TYPE_CRON -> {
                if (cron == null || cron.isBlank()) {
                    return "Cron 表达式不能为空";
                }
                if (!CronExpression.isValidExpression(cron)) {
                    return "Cron 表达式不合法：" + cron + "（示例：0 0 9 * * ? 表示每天 9 点）";
                }
                return null;
            }
            case TYPE_INTERVAL -> {
                if (intervalSeconds == null || intervalSeconds <= 0) {
                    return "固定间隔必须为正整数秒";
                }
                if (intervalSeconds < MIN_INTERVAL_SECONDS) {
                    return "固定间隔不能小于 " + MIN_INTERVAL_SECONDS + " 秒";
                }
                return null;
            }
            case TYPE_ONCE -> {
                if (runAt == null) {
                    return "一次性任务必须指定执行时间";
                }
                if (runAt.isBefore(LocalDateTime.now())) {
                    return "一次性执行时间不能早于当前时间";
                }
                return null;
            }
            default -> {
                return "不支持的触发方式：" + scheduleType;
            }
        }
    }

    /** 保存前调用：校验失败直接抛 400，避免脏配置落库 */
    public void assertValid(String scheduleType, String cron, Long intervalSeconds, LocalDateTime runAt) {
        String error = validate(scheduleType, cron, intervalSeconds, runAt);
        if (error != null) {
            throw BizException.badRequest(error);
        }
    }

    /**
     * 预览接下来 n 次执行时间，供前端表单实时回显。
     *
     * @param count 预览条数，通常 5
     */
    public java.util.List<String> preview(String scheduleType, String cron, Long intervalSeconds,
                                          LocalDateTime runAt, int count) {
        String error = validate(scheduleType, cron, intervalSeconds, runAt);
        if (error != null) {
            throw BizException.badRequest(error);
        }
        java.util.List<String> result = new java.util.ArrayList<>();
        LocalDateTime now = LocalDateTime.now();
        switch (scheduleType.toUpperCase()) {
            case TYPE_CRON -> {
                CronExpression expression = parseCron(cron);
                Date cursor = new Date();
                for (int i = 0; i < count; i++) {
                    Date next = expression.getNextValidTimeAfter(cursor);
                    if (next == null) {
                        break;
                    }
                    result.add(toLocal(next).format(PREVIEW_FORMAT));
                    cursor = next;
                }
            }
            case TYPE_INTERVAL -> {
                // 第一个触发点按「注册时刻 + 间隔」计算，与 Quartz 行为一致
                LocalDateTime cursor = now.plusSeconds(intervalSeconds);
                for (int i = 0; i < count; i++) {
                    result.add(cursor.format(PREVIEW_FORMAT));
                    cursor = cursor.plusSeconds(intervalSeconds);
                }
            }
            case TYPE_ONCE -> result.add(runAt.format(PREVIEW_FORMAT));
            default -> {
                // validate 已拦截，此处不可达
            }
        }
        return result;
    }

    /** 计算下一次执行时间，用于列表页展示；已达终态返回 null */
    public LocalDateTime nextFireTime(DispatchTaskEntity task, LocalDateTime after) {
        if (!Boolean.TRUE.equals(task.getScheduleEnabled()) || task.getScheduleType() == null) {
            return null;
        }
        LocalDateTime base = after == null ? LocalDateTime.now() : after;
        return switch (task.getScheduleType().toUpperCase()) {
            case TYPE_CRON -> {
                CronExpression expression = parseCron(task.getCronExpression());
                Date next = expression.getNextValidTimeAfter(toDate(base));
                yield next == null ? null : toLocal(next);
            }
            case TYPE_INTERVAL -> {
                Long seconds = task.getIntervalSeconds();
                yield seconds == null || seconds <= 0 ? null : base.plusSeconds(seconds);
            }
            case TYPE_ONCE -> {
                LocalDateTime runAt = task.getRunAt();
                // 一次性任务执行过就不再产生下次时间
                yield runAt != null && runAt.isAfter(base) && task.getLastFireAt() == null ? runAt : null;
            }
            default -> null;
        };
    }

    /**
     * 构建 Quartz JobDetail 与 Trigger。
     *
     * <p>JobKey 用任务 ID，天然幂等：同一任务重复注册只会覆盖旧调度，
     * 不会产生多条并行触发。</p>
     */
    public Trigger buildTrigger(DispatchTaskEntity task) {
        LocalDateTime now = LocalDateTime.now();
        ZoneId zone = resolveZone(task.getScheduleZone());
        switch (task.getScheduleType() == null ? "" : task.getScheduleType().toUpperCase()) {
            case TYPE_CRON -> {
                CronTrigger trigger = TriggerBuilder.newTrigger()
                        .withIdentity(triggerKey(task), GROUP)
                        .withSchedule(CronScheduleBuilder.cronSchedule(parseCron(task.getCronExpression()))
                                .inTimeZone(java.util.TimeZone.getTimeZone(zone))
                                // 错过执行：补跑一次，不因短时宕机漏掉关键任务
                                .withMisfireHandlingInstructionFireAndProceed())
                        .startAt(new Date())
                        .build();
                return trigger;
            }
            case TYPE_INTERVAL -> {
                SimpleTrigger trigger = TriggerBuilder.newTrigger()
                        .withIdentity(triggerKey(task), GROUP)
                        .withSchedule(SimpleScheduleBuilder.simpleSchedule()
                                .withIntervalInSeconds(task.getIntervalSeconds().intValue())
                                .repeatForever()
                                .withMisfireHandlingInstructionNextWithRemainingCount())
                        .startAt(new Date(System.currentTimeMillis() + task.getIntervalSeconds() * 1000L))
                        .build();
                return trigger;
            }
            case TYPE_ONCE -> {
                LocalDateTime runAt = task.getRunAt() == null ? now : task.getRunAt();
                return TriggerBuilder.newTrigger()
                        .withIdentity(triggerKey(task), GROUP)
                        // 一次性任务：不重复，错过也补跑（用户明确指定的时间点不应被静默丢弃）
                        .withSchedule(SimpleScheduleBuilder.simpleSchedule()
                                .withRepeatCount(0)
                                .withMisfireHandlingInstructionFireNow())
                        .startAt(toDate(runAt))
                        .build();
            }
            default -> throw BizException.badRequest("不支持的任务调度类型：" + task.getScheduleType());
        }
    }

    public JobDetail buildJobDetail(DispatchTaskEntity task) {
        return JobBuilder.newJob(ScheduledDispatchJob.class)
                .withIdentity(jobKey(task), GROUP)
                .withDescription("定时调度：" + task.getTitle())
                .usingJobData(ScheduledDispatchJob.DATA_TASK_ID, task.getId())
                .usingJobData(ScheduledDispatchJob.DATA_TENANT_ID, task.getTenantId())
                // 调度线程没有登录态，把创建人带过去，下游权限与审计才能落到正确的人身上
                .usingJobData(ScheduledDispatchJob.DATA_ACTOR, task.getCreatedBy())
                // 持久化后即使没有触发器也保留，便于故障转移时找回
                .storeDurably()
                .build();
    }

    public String jobKey(DispatchTaskEntity task) {
        return "dispatch-job-" + task.getId();
    }

    public String triggerKey(DispatchTaskEntity task) {
        return "dispatch-trigger-" + task.getId();
    }

    private CronExpression parseCron(String cron) {
        try {
            return new CronExpression(cron);
        } catch (ParseException e) {
            // 正常路径已在 validate 拦截，这里只防御并发修改导致的脏数据
            log.warn("Cron 解析失败：{}", cron, e);
            throw BizException.badRequest("Cron 表达式不合法：" + cron);
        }
    }

    private ZoneId resolveZone(String zone) {
        if (zone == null || zone.isBlank()) {
            return ZoneId.of("Asia/Shanghai");
        }
        try {
            return ZoneId.of(zone);
        } catch (Exception e) {
            return ZoneId.of("Asia/Shanghai");
        }
    }

    private LocalDateTime toLocal(Date date) {
        return LocalDateTime.ofInstant(date.toInstant(), ZoneId.systemDefault());
    }

    private Date toDate(LocalDateTime time) {
        return Date.from(time.atZone(ZoneId.systemDefault()).toInstant());
    }
}

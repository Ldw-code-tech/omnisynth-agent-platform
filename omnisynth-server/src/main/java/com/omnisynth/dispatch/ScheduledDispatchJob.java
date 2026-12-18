package com.omnisynth.dispatch;

import com.omnisynth.common.ActorContext;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.quartz.PersistJobDataAfterExecution;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.quartz.QuartzJobBean;

/**
 * 定时调度执行体（T-M7-05 / 06 / 07 / 08）。
 *
 * <p>Quartz 只负责「到点叫醒」，真正的执行全部复用既有链路：
 * ROLE 任务走 {@link DispatchExecutionService} 的智能体会话，DAG 任务走
 * {@link com.omnisynth.engine.ExecutionService} 的工作流引擎，因此调度产物与
 * 手动执行落在同一工作空间、同一条执行记录里，不存在第二套执行表。</p>
 *
 * <p>集群语义（T-M7-06）：{@code @DisallowConcurrentExecution} 保证同一任务
 * 在多实例下不会并行触发；JobDataMap 里的租户与操作人在触发瞬间还原到
 * {@link ActorContext}，使下游所有带租户过滤的服务在调度线程里同样生效。</p>
 */
@DisallowConcurrentExecution
@PersistJobDataAfterExecution
public class ScheduledDispatchJob extends QuartzJobBean {

    private static final Logger log = LoggerFactory.getLogger(ScheduledDispatchJob.class);

    /** 任务主键，注册调度时写入 */
    public static final String DATA_TASK_ID = "taskId";
    /** 任务所属租户，注册调度时写入 */
    public static final String DATA_TENANT_ID = "tenantId";
    /** 任务创建人，作为调度执行的操作人（用于权限与审计留痕） */
    public static final String DATA_ACTOR = "actor";

    private DispatchScheduleService scheduleService;

    @Autowired
    public void setScheduleService(DispatchScheduleService scheduleService) {
        this.scheduleService = scheduleService;
    }

    @Override
    protected void executeInternal(JobExecutionContext context) throws JobExecutionException {
        String taskId = context.getMergedJobDataMap().getString(DATA_TASK_ID);
        String tenantId = context.getMergedJobDataMap().getString(DATA_TENANT_ID);
        String actor = context.getMergedJobDataMap().getString(DATA_ACTOR);
        if (taskId == null || taskId.isBlank()) {
            log.warn("调度任务缺少 taskId，跳过本次触发：jobKey={}", context.getJobDetail().getKey());
            return;
        }
        String previousActor = ActorContext.get();
        ActorContext.set(actor == null || actor.isBlank() ? "scheduler" : actor);
        try {
            scheduleService.fire(taskId, tenantId);
        } catch (Exception error) {
            // 触发失败交给调度服务记录并安排重试，不向 Quartz 抛错，
            // 避免 Quartz 自带的 refire 与平台重试策略叠加造成重复执行
            log.error("定时调度触发失败：taskId={}", taskId, error);
        } finally {
            if (previousActor == null) {
                ActorContext.clear();
            } else {
                ActorContext.set(previousActor);
            }
        }
    }
}

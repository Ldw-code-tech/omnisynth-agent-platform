package com.omnisynth.dispatch;

import com.omnisynth.common.ActorContext;
import com.omnisynth.common.Ids;
import com.omnisynth.workflow.WorkflowEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/**
 * T-M7-04：工作流定时触发与调度中心的接线。
 *
 * <p>此前工作流编辑器的「触发方式 = 定时」只是把一个字符串写进触发器节点配置，
 * 后台从未注册过任何调度，属于典型假开关。这里把它接到真实调度链路上：</p>
 *
 * <ul>
 *   <li>工作流定时触发 → 维护一条 mode=DAG 的 {@link DispatchTaskEntity}，一个工作流只对应一条，
 *       通过 workflow_id 幂等匹配，不新建并行表；</li>
 *   <li>Cron 表达式、时区、产物工作空间全部取自 DSL，与画布上看到的一致；</li>
 *   <li>改成手动后自动停机并注销调度，不残留后台任务。</li>
 * </ul>
 */
@Service
public class WorkflowScheduleSyncService {

    private static final Logger log = LoggerFactory.getLogger(WorkflowScheduleSyncService.class);

    private final DispatchTaskRepository taskRepository;
    private final DispatchProjectRepository projectRepository;
    private final TriggerFactory triggerFactory;
    private final ObjectProvider<DispatchScheduleService> scheduleServiceProvider;

    public WorkflowScheduleSyncService(DispatchTaskRepository taskRepository,
                                       DispatchProjectRepository projectRepository,
                                       TriggerFactory triggerFactory,
                                       ObjectProvider<DispatchScheduleService> scheduleServiceProvider) {
        this.taskRepository = taskRepository;
        this.projectRepository = projectRepository;
        this.triggerFactory = triggerFactory;
        this.scheduleServiceProvider = scheduleServiceProvider;
    }

    /**
     * 同步工作流的定时配置。
     *
     * @param workflow    已保存的工作流实体
     * @param enabled     DSL 中是否选了「定时」且填了 Cron
     * @param cron        Cron 表达式
     * @param workspaceId 产物工作空间，可为空（为空则沿用工作流默认）
     */
    @Transactional
    public void syncWorkflowSchedule(WorkflowEntity workflow, boolean enabled, String cron, String workspaceId) {
        List<DispatchTaskEntity> existing = taskRepository
                .findByTenantIdAndWorkflowId(workflow.getTenantId(), workflow.getId());
        DispatchTaskEntity task = existing.isEmpty() ? null : existing.get(0);
        if (!enabled) {
            if (task != null && task.getScheduleType() != null) {
                task.setScheduleType(null);
                task.setScheduleEnabled(false);
                task.setNextFireAt(null);
                task.setUpdatedAt(LocalDateTime.now());
                taskRepository.save(task);
                scheduleService().unregister(task);
                log.info("工作流取消定时触发，已注销调度：workflowId={}", workflow.getId());
            }
            return;
        }
        // 表达式先校验，写错时明确报错，而不是静默存下一个永远不会触发的任务
        triggerFactory.assertValid(TriggerFactory.TYPE_CRON, cron, null, null);
        if (task == null) {
            task = new DispatchTaskEntity();
            task.setId(Ids.next("dt"));
            task.setTenantId(workflow.getTenantId());
            task.setProjectId(ensureScheduleProject(workflow));
            task.setMode("DAG");
            task.setAssigneeType("AGENT");
            task.setCreatedBy(ActorContext.get());
            task.setCreatedAt(LocalDateTime.now());
        }
        task.setTitle("定时执行：" + workflow.getName());
        task.setWorkflowId(workflow.getId());
        task.setScheduleType(TriggerFactory.TYPE_CRON);
        task.setCronExpression(cron);
        task.setIntervalSeconds(null);
        task.setRunAt(null);
        task.setScheduleEnabled(true);
        task.setScheduleZone("Asia/Shanghai");
        task.setTargetType("WORKFLOW");
        task.setWorkspaceId(workspaceId);
        task.setStatus("active");
        task.setUpdatedAt(LocalDateTime.now());
        taskRepository.save(task);
        scheduleService().register(task);
        log.info("工作流定时触发已登记：workflowId={} taskId={} cron={}", workflow.getId(), task.getId(), cron);
    }

    /**
     * 工作流没有显式项目时，落到租户的「定时调度」系统项目里，
     * 保证调度任务始终有项目归属，列表页不会出现孤立的无主任务。
     */
    private String ensureScheduleProject(WorkflowEntity workflow) {
        String tenantId = workflow.getTenantId();
        String name = "工作流定时调度";
        for (DispatchProjectEntity project : projectRepository.findAllByTenantIdOrderByUpdatedAtDesc(tenantId)) {
            if (Objects.equals(name, project.getName())) {
                return project.getId();
            }
        }
        DispatchProjectEntity project = new DispatchProjectEntity();
        project.setId(Ids.next("dp"));
        project.setTenantId(tenantId);
        project.setName(name);
        project.setDescription("工作流「定时」触发生成的调度任务归属项目，可在此查看执行记录与产物");
        project.setOwnerId(workflow.getOwner());
        project.setStatus("active");
        project.setGoalVersion(1);
        project.setCreatedAt(LocalDateTime.now());
        project.setUpdatedAt(LocalDateTime.now());
        projectRepository.save(project);
        return project.getId();
    }

    private DispatchScheduleService scheduleService() {
        DispatchScheduleService service = scheduleServiceProvider.getIfAvailable();
        if (service == null) {
            throw new IllegalStateException("定时调度服务不可用");
        }
        return service;
    }
}

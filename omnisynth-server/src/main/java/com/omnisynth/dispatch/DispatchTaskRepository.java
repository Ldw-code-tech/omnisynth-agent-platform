package com.omnisynth.dispatch;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 调度任务仓储。
 */
public interface DispatchTaskRepository extends JpaRepository<DispatchTaskEntity, String> {

    List<DispatchTaskEntity> findByProjectIdAndTenantIdOrderByUpdatedAtDesc(String projectId, String tenantId);

    Optional<DispatchTaskEntity> findByIdAndTenantId(String id, String tenantId);

    Optional<DispatchTaskEntity> findByExecutionIdAndTenantId(String executionId, String tenantId);

    long countByProjectIdAndTenantIdAndStatus(String projectId, String tenantId, String status);

    /** T-M7-06：启动补偿需要按全库扫描启用调度的任务（跨租户，调度器视角） */
    List<DispatchTaskEntity> findByScheduleEnabledTrue();

    /** 列表页按租户查启用调度的任务，供「定时任务」视图使用 */
    List<DispatchTaskEntity> findByTenantIdAndScheduleTypeIsNotNullOrderByUpdatedAtDesc(String tenantId);

    /** T-M7-04：一个工作流对应一条定时调度任务，用于幂等同步 */
    List<DispatchTaskEntity> findByTenantIdAndWorkflowId(String tenantId, String workflowId);
}

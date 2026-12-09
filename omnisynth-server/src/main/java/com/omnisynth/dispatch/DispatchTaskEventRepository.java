package com.omnisynth.dispatch;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * 任务事件流仓储：只追加，按时间正序还原沟通与流转过程。
 */
public interface DispatchTaskEventRepository extends JpaRepository<DispatchTaskEventEntity, String> {

    List<DispatchTaskEventEntity> findByTaskIdAndTenantIdOrderByCreatedAtAsc(String taskId, String tenantId);

    List<DispatchTaskEventEntity> findByProjectIdAndTenantIdOrderByCreatedAtDesc(String projectId, String tenantId);

    boolean existsByTaskIdAndType(String taskId, String type);

    boolean existsByTaskIdAndTypeAndTenantId(String taskId, String type, String tenantId);
}

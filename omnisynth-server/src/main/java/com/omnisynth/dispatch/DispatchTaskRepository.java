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
}

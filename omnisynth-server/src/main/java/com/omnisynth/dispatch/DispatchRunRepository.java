package com.omnisynth.dispatch;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 多智能体运行仓储。
 */
public interface DispatchRunRepository extends JpaRepository<DispatchRunEntity, String> {

    Optional<DispatchRunEntity> findByIdAndTenantId(String id, String tenantId);

    List<DispatchRunEntity> findByTaskIdAndTenantIdOrderByCreatedAtDesc(String taskId, String tenantId);

    List<DispatchRunEntity> findByTenantIdAndStatusOrderByUpdatedAtDesc(String tenantId, String status);

    List<DispatchRunEntity> findByProjectIdAndTenantId(String projectId, String tenantId);
}

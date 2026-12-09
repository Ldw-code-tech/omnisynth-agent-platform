package com.omnisynth.dispatch;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 调度项目仓储，所有查询按租户隔离。
 */
public interface DispatchProjectRepository extends JpaRepository<DispatchProjectEntity, String> {

    List<DispatchProjectEntity> findAllByTenantIdOrderByUpdatedAtDesc(String tenantId);

    Optional<DispatchProjectEntity> findByIdAndTenantId(String id, String tenantId);

    List<DispatchProjectEntity> findByOwnerIdAndTenantIdOrderByUpdatedAtDesc(String ownerId, String tenantId);
}

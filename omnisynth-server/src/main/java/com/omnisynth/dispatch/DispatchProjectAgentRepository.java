package com.omnisynth.dispatch;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 项目智能体池仓储。
 */
public interface DispatchProjectAgentRepository extends JpaRepository<DispatchProjectAgentEntity, String> {

    List<DispatchProjectAgentEntity> findByProjectIdAndTenantId(String projectId, String tenantId);

    List<DispatchProjectAgentEntity> findByProjectIdAndTenantIdAndStatus(
            String projectId, String tenantId, String status);

    Optional<DispatchProjectAgentEntity> findByProjectIdAndAgentIdAndTenantId(
            String projectId, String agentId, String tenantId);
}

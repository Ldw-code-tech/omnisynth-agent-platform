package com.omnisynth.prompt;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ExpertRepository extends JpaRepository<ExpertEntity, String> {

    List<ExpertEntity> findByTenantIdOrderByUsageCountDescUpdatedAtDesc(String tenantId);

    List<ExpertEntity> findByTenantIdAndStatusOrderByUsageCountDescUpdatedAtDesc(String tenantId, String status);

    Optional<ExpertEntity> findByIdAndTenantId(String id, String tenantId);

    Optional<ExpertEntity> findFirstByTenantIdAndAlias(String tenantId, String alias);

    Optional<ExpertEntity> findFirstByTenantIdAndName(String tenantId, String name);
}

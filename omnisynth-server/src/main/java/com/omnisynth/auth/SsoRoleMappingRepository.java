package com.omnisynth.auth;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SsoRoleMappingRepository extends JpaRepository<SsoRoleMappingEntity, String> {

    List<SsoRoleMappingEntity> findAllByTenantIdOrderByProtocolAscIdpGroupAsc(String tenantId);

    List<SsoRoleMappingEntity> findAllByEnabledTrueAndTenantId(String tenantId);
}

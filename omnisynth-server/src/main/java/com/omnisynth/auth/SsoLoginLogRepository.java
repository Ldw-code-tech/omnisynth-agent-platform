package com.omnisynth.auth;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SsoLoginLogRepository extends JpaRepository<SsoLoginLogEntity, String> {

    List<SsoLoginLogEntity> findAllByOrderByCreatedAtDesc(Pageable pageable);

    List<SsoLoginLogEntity> findAllByTenantIdOrderByCreatedAtDesc(String tenantId, Pageable pageable);
}

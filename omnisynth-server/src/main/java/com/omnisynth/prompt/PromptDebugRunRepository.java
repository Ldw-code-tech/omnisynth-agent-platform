package com.omnisynth.prompt;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PromptDebugRunRepository extends JpaRepository<PromptDebugRunEntity, String> {

    List<PromptDebugRunEntity> findByTenantIdOrderByCreatedAtDesc(String tenantId);

    Optional<PromptDebugRunEntity> findByIdAndTenantId(String id, String tenantId);
}

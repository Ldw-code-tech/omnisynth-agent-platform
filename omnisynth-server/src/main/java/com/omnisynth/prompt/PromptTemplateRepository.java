package com.omnisynth.prompt;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PromptTemplateRepository extends JpaRepository<PromptTemplateEntity, String> {

    List<PromptTemplateEntity> findByTenantIdOrderByUpdatedAtDesc(String tenantId);

    List<PromptTemplateEntity> findByTenantIdAndStatusOrderByUpdatedAtDesc(String tenantId, String status);

    Optional<PromptTemplateEntity> findByIdAndTenantId(String id, String tenantId);

    Optional<PromptTemplateEntity> findFirstByTenantIdAndName(String tenantId, String name);

    List<PromptTemplateEntity> findByTenantIdAndStatus(String tenantId, String status);
}

package com.omnisynth.prompt;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PromptTemplateVersionRepository extends JpaRepository<PromptTemplateVersionEntity, String> {

    List<PromptTemplateVersionEntity> findByTemplateIdOrderByCreatedAtDesc(String templateId);

    void deleteByTemplateId(String templateId);
}

package com.omnisynth.knowledge;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 知识库租户配额仓储（T-KB-08）。
 */
public interface KnowledgeQuotaRepository extends JpaRepository<KnowledgeQuotaEntity, String> {
}

package com.omnisynth.knowledge;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 知识库标签仓储（T-KB-06）。
 */
public interface KnowledgeTagRepository extends JpaRepository<KnowledgeTagEntity, String> {

    /** 租户下全部标签，按名称排序 */
    List<KnowledgeTagEntity> findByTenantIdOrderByNameAsc(String tenantId);

    /** 租户内按名称查找，用于重名校验 */
    Optional<KnowledgeTagEntity> findByTenantIdAndName(String tenantId, String name);
}

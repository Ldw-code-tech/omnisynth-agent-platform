package com.omnisynth.knowledge;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 知识库最近访问仓储（T-KB-18）。
 */
public interface KnowledgeRecentRepository extends JpaRepository<KnowledgeRecentEntity, String> {

    Optional<KnowledgeRecentEntity> findByKbIdAndUserId(String kbId, String userId);

    List<KnowledgeRecentEntity> findByUserId(String userId);

    void deleteByKbId(String kbId);
}

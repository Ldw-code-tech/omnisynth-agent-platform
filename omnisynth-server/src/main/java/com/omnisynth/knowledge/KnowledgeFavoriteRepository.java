package com.omnisynth.knowledge;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 知识库收藏仓储（T-KB-18）。
 */
public interface KnowledgeFavoriteRepository extends JpaRepository<KnowledgeFavoriteEntity, String> {

    Optional<KnowledgeFavoriteEntity> findByKbIdAndUserId(String kbId, String userId);

    List<KnowledgeFavoriteEntity> findByUserId(String userId);

    void deleteByKbId(String kbId);
}

package com.omnisynth.governance;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * 敏感词仓储。
 */
public interface SensitiveWordRepository extends JpaRepository<SensitiveWordEntity, String> {

    List<SensitiveWordEntity> findAllByOrderByCreatedAtDesc();

    boolean existsByWord(String word);
}

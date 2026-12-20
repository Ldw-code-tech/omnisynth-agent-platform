package com.omnisynth.tuning.entity;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 回流样本仓储。
 */
public interface TuningSampleRepository extends JpaRepository<TuningSampleEntity, String> {

    boolean existsByDedupKey(String dedupKey);

    Optional<TuningSampleEntity> findByDedupKey(String dedupKey);

    List<TuningSampleEntity> findAllByOrderByCreatedAtDesc();

    List<TuningSampleEntity> findByStatusOrderByCreatedAtDesc(String status);

    List<TuningSampleEntity> findByFeedbackTypeOrderByCreatedAtDesc(String feedbackType);

    List<TuningSampleEntity> findByStatus(String status);

    long countByStatus(String status);

    long countByFeedbackType(String feedbackType);

    long countByAgentId(String agentId);

    List<TuningSampleEntity> findByAgentIdOrderByCreatedAtDesc(String agentId);
}

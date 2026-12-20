package com.omnisynth.tuning.entity;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * 微调任务仓储。
 */
public interface TuningFinetuneJobRepository extends JpaRepository<TuningFinetuneJobEntity, String> {

    List<TuningFinetuneJobEntity> findAllByOrderByCreatedAtDesc();

    List<TuningFinetuneJobEntity> findByOwnerOrderByCreatedAtDesc(String owner);

    long countByStage(String stage);
}

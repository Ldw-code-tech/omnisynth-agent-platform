package com.omnisynth.tuning.entity;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * 标注任务仓储。
 */
public interface TuningAnnotationRepository extends JpaRepository<TuningAnnotationEntity, String> {

    List<TuningAnnotationEntity> findAllByOrderByCreatedAtDesc();

    List<TuningAnnotationEntity> findByStatusOrderByCreatedAtDesc(String status);

    List<TuningAnnotationEntity> findBySampleId(String sampleId);

    long countByStatus(String status);

    long countByAssigneeAndStatus(String assignee, String status);
}

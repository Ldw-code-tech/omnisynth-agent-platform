package com.omnisynth.engine;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * HITL 待办仓储。
 */
public interface HitlTaskRepository extends JpaRepository<HitlTaskEntity, String> {

    List<HitlTaskEntity> findByStatusOrderByCreatedAtDesc(String status);

    List<HitlTaskEntity> findTop50ByOrderByCreatedAtDesc();

    Optional<HitlTaskEntity> findByExecutionIdAndNodeIdAndStatus(String executionId, String nodeId, String status);

    /** 任务删除时级联清理待确认记录（含历史已处理记录） */
    void deleteByExecutionId(String executionId);
}

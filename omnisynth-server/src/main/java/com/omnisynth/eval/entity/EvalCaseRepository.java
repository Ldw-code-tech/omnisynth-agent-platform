package com.omnisynth.eval.entity;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 评测用例仓储。
 */
public interface EvalCaseRepository extends JpaRepository<EvalCaseEntity, String> {

    boolean existsByDedupKey(String dedupKey);

    Optional<EvalCaseEntity> findByDedupKey(String dedupKey);

    List<EvalCaseEntity> findAllByOrderByCreatedAtDesc();

    List<EvalCaseEntity> findByAgentIdOrderByCreatedAtDesc(String agentId);

    List<EvalCaseEntity> findByStatusOrderByCreatedAtDesc(String status);

    /** 门禁与回归取「启用」用例：停用用例不阻塞发布 */
    List<EvalCaseEntity> findByStatus(String status);

    long countByAgentId(String agentId);

    long countByStatus(String status);

    /** 闭环统计：某个来源（如调优任务）已同步的用例数（T-M13-05） */
    long countBySourceTypeAndSourceId(String sourceType, String sourceId);
}

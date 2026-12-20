package com.omnisynth.eval.entity;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 评测结果仓储。
 */
public interface EvalResultRepository extends JpaRepository<EvalResultEntity, String> {

    List<EvalResultEntity> findByRunIdOrderByCreatedAtAsc(String runId);

    List<EvalResultEntity> findByAgentIdOrderByCreatedAtDesc(String agentId);

    /** 看板按「智能体 + 版本」取历史明细 */
    List<EvalResultEntity> findByAgentIdAndAgentVersionOrderByCreatedAtDesc(String agentId, String agentVersion);

    /** 时间窗聚合：看板与门禁复盘用 */
    List<EvalResultEntity> findByCreatedAtAfterOrderByCreatedAtDesc(LocalDateTime since);

    long countByRunId(String runId);

    long countByAgentId(String agentId);
}

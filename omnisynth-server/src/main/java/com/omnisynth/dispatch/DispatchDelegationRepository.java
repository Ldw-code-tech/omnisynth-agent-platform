package com.omnisynth.dispatch;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

/**
 * 委派台账仓储。
 */
public interface DispatchDelegationRepository extends JpaRepository<DispatchDelegationEntity, String> {

    List<DispatchDelegationEntity> findByRunIdAndTenantIdOrderByBatchNoAscCreatedAtAsc(
            String runId, String tenantId);

    /** 全量参与边，用于环检测与深度计算（无需排序） */
    List<DispatchDelegationEntity> findByRunIdAndTenantId(String runId, String tenantId);

    List<DispatchDelegationEntity> findByRunIdAndTenantIdAndBatchNo(String runId, String tenantId, Integer batchNo);

    List<DispatchDelegationEntity> findByRunIdAndTenantIdAndStatus(String runId, String tenantId, String status);

    /** 参与过该 run 的去重 Agent 列表，用于 max_agents 上限校验 */
    @Query("select distinct d.toAgentId from DispatchDelegationEntity d "
            + "where d.runId = :runId and d.tenantId = :tenantId")
    List<String> findDistinctToAgentIds(@Param("runId") String runId, @Param("tenantId") String tenantId);

    /** 该 run 累计消耗 token，tokens 非空默认 0，聚合不会返回 NULL */
    @Query("select coalesce(sum(d.tokens), 0) from DispatchDelegationEntity d "
            + "where d.runId = :runId and d.tenantId = :tenantId")
    long sumTokens(@Param("runId") String runId, @Param("tenantId") String tenantId);
}

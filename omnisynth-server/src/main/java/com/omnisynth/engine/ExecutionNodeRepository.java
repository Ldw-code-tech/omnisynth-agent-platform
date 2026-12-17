package com.omnisynth.engine;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 执行节点明细仓储。
 */
public interface ExecutionNodeRepository extends JpaRepository<ExecutionNodeEntity, String> {

    List<ExecutionNodeEntity> findByExecutionIdOrderBySeqAsc(String executionId);

    Optional<ExecutionNodeEntity> findByExecutionIdAndNodeId(String executionId, String nodeId);

    /** 任务删除时级联清理步骤明细 */
    void deleteByExecutionId(String executionId);
}

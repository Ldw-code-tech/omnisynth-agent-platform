package com.omnisynth.engine;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * 执行记录仓储。
 */
public interface ExecutionRepository extends JpaRepository<ExecutionEntity, String> {

    List<ExecutionEntity> findTop50ByOrderByStartedAtDesc();

    List<ExecutionEntity> findTop50ByInitiatorOrderByStartedAtDesc(String initiator);

    List<ExecutionEntity> findTop50ByWorkflowIdOrderByStartedAtDesc(String workflowId);

    List<ExecutionEntity> findTop50ByStatusOrderByStartedAtDesc(String status);
}

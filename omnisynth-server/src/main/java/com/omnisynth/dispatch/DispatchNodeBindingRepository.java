package com.omnisynth.dispatch;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * 工作流节点绑定仓储。
 */
public interface DispatchNodeBindingRepository extends JpaRepository<DispatchNodeBindingEntity, String> {

    List<DispatchNodeBindingEntity> findByProjectIdAndTenantIdOrderByOrderNoAsc(String projectId, String tenantId);

    List<DispatchNodeBindingEntity> findByWorkflowIdAndTenantId(String workflowId, String tenantId);

    void deleteByProjectIdAndTenantId(String projectId, String tenantId);

    void deleteByProjectIdAndWorkflowIdAndTenantId(String projectId, String workflowId, String tenantId);
}

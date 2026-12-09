package com.omnisynth.dispatch;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * DAG 模式下的工作流节点绑定。
 *
 * <p>把已有工作流的节点映射到项目智能体池中的成员，
 * 执行时由 DispatchExecutionService 将 agentId / roleCode 注入运行参数，
 * 不修改工作流 DSL 本身，保证原流程可复用。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_dispatch_node_binding")
public class DispatchNodeBindingEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 40)
    private String tenantId;

    @Column(nullable = false, length = 64)
    private String projectId;

    @Column(length = 64)
    private String taskId;

    @Column(nullable = false, length = 64)
    private String workflowId;

    @Column(nullable = false, length = 64)
    private String nodeId;

    @Column(nullable = false, length = 64)
    private String agentId;

    @Column(length = 80)
    private String roleCode;

    @Column(columnDefinition = "TEXT")
    private String inputMapJson;

    @Column(columnDefinition = "TEXT")
    private String outputMapJson;

    @Column(nullable = false)
    private int orderNo;

    @Column(nullable = false)
    private LocalDateTime createdAt;
}

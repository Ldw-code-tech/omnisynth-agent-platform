package com.omnisynth.engine;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 执行节点明细：工作流中每个节点每一次运行的状态与耗时。
 *
 * <p>这是节点级 Trace 的数据基础：前端画布可按 nodeId 还原状态，
 * 观测中心后续可基于该表聚合节点瓶颈。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_execution_node")
public class ExecutionNodeEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 64)
    private String executionId;

    /** 对应 DSL 中的节点 id */
    @Column(nullable = false, length = 64)
    private String nodeId;

    @Column(length = 20)
    private String nodeType;

    @Column(length = 120)
    private String nodeLabel;

    /** 拓扑执行序号，从 1 开始 */
    private int seq;

    /** PENDING / RUNNING / SUCCESS / WAITING / FAILED / SKIPPED */
    @Column(nullable = false, length = 12)
    private String status = "PENDING";

    private LocalDateTime startedAt;

    private LocalDateTime finishedAt;

    private long durationMs;

    private int retryCount;

    @Column(columnDefinition = "TEXT")
    private String outputJson;

    @Column(length = 500)
    private String errorMessage;
}

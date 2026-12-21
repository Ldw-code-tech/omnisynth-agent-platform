package com.omnisynth.dispatch;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 委派台账：run 内每一次 agent → agent 的派活记录。
 *
 * <p>batchNo 是批次栅栏：上游一次性派出的多个子任务属于同一批次，
 * 全批次 DONE 后才唤醒上游做汇总。tokens 非空默认 0，聚合时不会出现 NULL。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_dispatch_delegation")
public class DispatchDelegationEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 40)
    private String tenantId;

    @Column(nullable = false, length = 64)
    private String runId;

    @Column(nullable = false, length = 64)
    private String taskId;

    @Column(nullable = false)
    private Integer batchNo = 0;

    @Column(nullable = false)
    private Integer depth = 0;

    @Column(nullable = false, length = 64)
    private String fromAgentId;

    @Column(nullable = false, length = 64)
    private String toAgentId;

    @Column(columnDefinition = "TEXT")
    private String payloadJson;

    /** PENDING / RUNNING / DONE / FAILED */
    @Column(nullable = false, length = 16)
    private String status = "PENDING";

    @Column(columnDefinition = "TEXT")
    private String resultText;

    @Column(nullable = false)
    private Integer tokens = 0;

    @Column(length = 500)
    private String errorMessage;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    private LocalDateTime finishedAt;
}

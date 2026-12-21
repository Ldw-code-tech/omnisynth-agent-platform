package com.omnisynth.dispatch;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 多智能体运行实例。
 *
 * <p>借鉴 DS-Bot 的 room 运行概念：一次「群内自主分工」或「主控派活」对应一条 run，
 * 委派关系存 {@link DispatchDelegationEntity}，对话与状态仍写任务事件流。
 * stallCount 与 digest 用于停滞检测，达到阈值后 run 置 STALLED 等待人工介入。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_dispatch_run")
public class DispatchRunEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 40)
    private String tenantId;

    @Column(nullable = false, length = 64)
    private String projectId;

    @Column(nullable = false, length = 64)
    private String taskId;

    /** GROUP（群内自由分工） / SUPERVISOR（主控动态派活） */
    @Column(nullable = false, length = 16)
    private String mode = "GROUP";

    @Column(length = 64)
    private String rootAgentId;

    /** RUNNING / SETTLING / DONE / STALLED / CANCELLED */
    @Column(nullable = false, length = 16)
    private String status = "RUNNING";

    @Column(nullable = false)
    private Integer batchSeq = 0;

    @Column(nullable = false)
    private Integer stallCount = 0;

    @Column(length = 64)
    private String digest;

    @Column(nullable = false)
    private Integer maxDepth = 3;

    @Column(nullable = false)
    private Integer maxAgents = 8;

    @Column(columnDefinition = "TEXT")
    private String summary;

    @Column(length = 40)
    private String createdBy;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;
}

package com.omnisynth.engine;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 人工确认（HITL）待办。
 *
 * <p>工作流执行到 hitl 节点时生成，进入「我的工作 · 我的待确认」。
 * 原则：未确认不得继续执行下游节点；驳回则流程终止并留痕。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_hitl_task")
public class HitlTaskEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 64)
    private String executionId;

    @Column(nullable = false, length = 64)
    private String nodeId;

    @Column(nullable = false, length = 160)
    private String title;

    @Column(length = 120)
    private String agentName;

    @Column(length = 120)
    private String workflowName;

    /** 风险等级：高 / 中 / 低 */
    @Column(length = 4)
    private String risk = "高";

    @Column(length = 40)
    private String applicant;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    private LocalDateTime deadline;

    /** 业务载荷：供确认人判断上下文 */
    @Column(columnDefinition = "TEXT")
    private String payload;

    /** 待确认 / 已确认 / 已驳回 / 已取消 */
    @Column(nullable = false, length = 12)
    private String status = "待确认";

    @Column(length = 300)
    private String opinion;

    @Column(length = 40)
    private String decidedBy;

    private LocalDateTime decidedAt;
}

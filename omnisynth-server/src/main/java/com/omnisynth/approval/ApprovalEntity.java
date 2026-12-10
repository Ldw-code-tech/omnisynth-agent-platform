package com.omnisynth.approval;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 发布审批单。
 *
 * <p>统一承载智能体与工作流的上架审批，记录申请人、审批人、结论与版本快照。
 * 与运行期 HITL 待确认任务严格区分：本实体管「能不能上线」，HITL 管「这次动作能不能执行」。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_approval", indexes = {
        @Index(name = "idx_approval_target", columnList = "target_type,target_id"),
        @Index(name = "idx_approval_status", columnList = "status")
})
public class ApprovalEntity {

    @Id
    @Column(length = 64)
    private String id;

    /** 审批对象类型：AGENT / WORKFLOW */
    @Column(nullable = false, length = 20)
    private String targetType;

    @Column(nullable = false, length = 64)
    private String targetId;

    @Column(nullable = false, length = 120)
    private String targetName;

    @Column(length = 40)
    private String targetVersion;

    /** 申请人（提交审核时的操作人） */
    @Column(nullable = false, length = 40)
    private String applicant;

    /** 待审批 / 已通过 / 已驳回 / 已撤回 */
    @Column(nullable = false, length = 20)
    private String status = "待审批";

    @Column(length = 40)
    private String reviewer;

    private LocalDateTime reviewedAt;

    /** 审批意见：驳回时必填 */
    @Column(length = 1000)
    private String opinion;

    /** 提交时的对象配置快照，审批人据此判断变更内容 */
    @Column(columnDefinition = "TEXT")
    private String snapshotJson;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(length = 40)
    private String tenantId;
}

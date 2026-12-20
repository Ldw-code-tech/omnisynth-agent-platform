package com.omnisynth.tuning.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 标注任务。
 *
 * <p>样本 → 标注任务是 1:N：同一份样本被驳回后重新分配会产生新任务，旧任务保留供追溯。
 * 状态机：待分配 → 标注中 → 待质检 → 已完成；质检驳回回到标注中并累计 rejectCount。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_tuning_annotation")
public class TuningAnnotationEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 64)
    private String sampleId;

    /** 标注人 */
    @Column(length = 40)
    private String assignee;

    @Column(length = 40)
    private String assignedBy;

    /** 标注人给出的答案（纠错样本的正确输出） */
    @Column(columnDefinition = "TEXT")
    private String resultText;

    /** 标注判断：好 / 差 / 修正 */
    @Column(length = 16)
    private String judge;

    @Column(nullable = false, length = 16)
    private String status = "待分配";

    @Column(length = 40)
    private String reviewer;

    @Column(length = 500)
    private String reviewComment;

    /** 被驳回次数，用于质量管理（多次驳回的标注人需要复盘） */
    @Column(nullable = false)
    private int rejectCount;

    private LocalDateTime deadline;

    /** 创建人（运营/管理员），用于「我分配的」列表 */
    @Column(length = 40)
    private String owner;

    @Column(length = 40)
    private String tenantId = "t-1";

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}

package com.omnisynth.tuning.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 调优回流样本。
 *
 * <p>一条记录对应一次可训练的用户反馈事件：点赞（正例）、采纳（正例）、纠错（带期望输出）。
 * 样本通过 sourceType + sourceId + sourceFeedbackId 反查来源，保证「每个训练样本都能
 * 追到是哪条会话 / 任务 / 评价产生的」，同时 dedupKey 唯一键保证同一来源同一信号只回流一次。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_tuning_sample")
public class TuningSampleEntity {

    @Id
    @Column(length = 64)
    private String id;

    /** 来源类型：chat（对话）/ task（任务执行） */
    @Column(nullable = false, length = 16)
    private String sourceType;

    /** 来源主键：会话 ID 或执行 ID */
    @Column(length = 64)
    private String sourceId;

    /** 来源评价 ID，仅当回流信号来自 os_chat_feedback 时存在 */
    @Column(length = 64)
    private String sourceFeedbackId;

    @Column(length = 64)
    private String sessionId;

    @Column(length = 64)
    private String agentId;

    /** 回流信号：点赞 / 采纳 / 纠错 */
    @Column(nullable = false, length = 16)
    private String feedbackType;

    @Column(columnDefinition = "TEXT")
    private String inputText;

    @Column(columnDefinition = "TEXT")
    private String outputText;

    /** 纠错时的期望输出，标注阶段可在此基础上前置 */
    @Column(columnDefinition = "TEXT")
    private String expectText;

    /** 样本质量分 0-100，点赞/采纳高、纠错中，用于微调集筛选 */
    @Column(nullable = false)
    private int qualityScore;

    /** 待标注 / 标注中 / 待质检 / 已入库 / 已废弃 */
    @Column(nullable = false, length = 16)
    private String status = "待标注";

    /** 去重键：sourceType:sourceId:feedbackType */
    @Column(nullable = false, length = 64)
    private String dedupKey;

    /** 场景标签，用于按场景挑选微调语料 */
    @Column(length = 40)
    private String scene;

    @Column(length = 40)
    private String owner;

    @Column(length = 40)
    private String tenantId = "t-1";

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}

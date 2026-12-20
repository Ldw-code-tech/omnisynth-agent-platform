package com.omnisynth.tuning.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 微调任务（SFT）。
 *
 * <p>一次训练请求的运行记录：圈定样本范围、指定基座模型、对接第三方训练平台。
 * 平台未配置时不伪造训练结果，而是把任务停在「已降级」并写入提示词优化建议，
 * 让闭环仍然可走完（建议同样能改进线上效果）。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_tuning_finetune_job")
public class TuningFinetuneJobEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 120)
    private String name;

    /** 基座模型，默认 SFT 预置模型 */
    @Column(length = 80)
    private String baseModel;

    /** 样本范围：全部 / 点赞 / 采纳 / 纠错 / 已入库 */
    @Column(length = 40)
    private String sampleScope;

    @Column(nullable = false)
    private int sampleCount;

    /** 训练平台标识，为空表示未配置 */
    @Column(length = 40)
    private String provider;

    /** 第三方平台返回的任务 ID，用于回查训练进度 */
    @Column(length = 120)
    private String providerJobId;

    /** 草稿 / 已提交 / 训练中 / 已完成 / 失败 / 已降级 */
    @Column(nullable = false, length = 16)
    private String stage = "草稿";

    /** 训练超参（JSON 文本） */
    @Column(columnDefinition = "TEXT")
    private String trainingParams;

    /** 训练指标（JSON 文本），仅真实训练完成时写入 */
    @Column(columnDefinition = "TEXT")
    private String metrics;

    /** 降级时的提示词优化建议 */
    @Column(columnDefinition = "TEXT")
    private String suggestion;

    /** 训练损失曲线（JSON 文本），用于前端画折线 */
    @Column(columnDefinition = "TEXT")
    private String chartJson;

    @Column(length = 500)
    private String failureReason;

    @Column(length = 40)
    private String owner;

    @Column(length = 40)
    private String tenantId = "t-1";

    /** 关联智能体：产物最终要落到哪个智能体上，闭环的灰度步骤据此判定（T-M13-05） */
    @Column(length = 64)
    private String agentId;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    public String getAgentId() {
        return agentId;
    }

    public void setAgentId(String agentId) {
        this.agentId = agentId;
    }
}

package com.omnisynth.developer;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 应用按月计量：调用次数与 Token 消耗，用于账单与分润。
 */
@Getter
@Setter
@Entity
@Table(name = "os_dev_usage")
public class DevUsageEntity {

    @Id
    @Column(length = 96)
    private String id;

    @Column(nullable = false, length = 64)
    private String appId;

    @Column(length = 64)
    private String keyId;

    /** 账期：yyyy-MM */
    @Column(nullable = false, length = 10)
    private String period;

    private long calls;

    private long tokens;

    /* ---------- M10 成本归因维度（T-M10-04）：只加列，不新建账期表 ---------- */

    /** 归因维度：tenant / user / agent / task / app（app 缺省，兼容存量行） */
    @Column(length = 16)
    private String dimension;

    /** 归因对象 ID：租户 ID / 用户 ID / 智能体 ID / 任务 ID / 应用 ID */
    @Column(length = 64)
    private String dimensionId;

    /** 智能体 ID（冗余列，便于按智能体聚合时不必再 join 任务表） */
    @Column(length = 64)
    private String agentId;

    /** 用户 ID */
    @Column(length = 64)
    private String userId;

    private LocalDateTime updatedAt;
}

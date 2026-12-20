package com.omnisynth.governance.gray;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 放量变更流水（M15 / T-M15-06）。
 *
 * <p>比例、人群白名单、一键全量、一键回滚每次变更写一条，
 * 与审计日志互为交叉验证：审计回答「谁做了什么动作」，
 * 本表回答「比例/人群从什么变成了什么」。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_gray_release_log")
public class GrayReleaseLogEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 64)
    private String releaseId;

    @Column(nullable = false, length = 16)
    private String targetType;

    @Column(nullable = false, length = 64)
    private String targetId;

    @Column(length = 200)
    private String targetName;

    @Column(length = 40)
    private String tenantId = "t-1";

    /** 调档 / 全量 / 回滚 / 暂停 / 恢复 */
    @Column(nullable = false, length = 20)
    private String action;

    private Integer ratioBefore;

    private Integer ratioAfter;

    @Column(length = 1000)
    private String audienceBefore;

    @Column(length = 1000)
    private String audienceAfter;

    @Column(length = 40)
    private String operator;

    @Column(length = 300)
    private String reason;

    private LocalDateTime createdAt;
}

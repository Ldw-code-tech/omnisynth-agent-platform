package com.omnisynth.governance.gray;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 放量策略（M15 / T-M15-01）。
 *
 * <p>一个发布对象（智能体 / 工作流）任一时刻只有一条生效策略，
 * 记录当前灰度版本的放量比例与三级人群白名单。对象本身的状态、版本、名称
 * 始终回查 {@code os_agent} / {@code os_workflow}，本表不复制这些业务配置。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_gray_release")
public class GrayReleaseEntity {

    @Id
    @Column(length = 64)
    private String id;

    /** AGENT / WORKFLOW */
    @Column(nullable = false, length = 16)
    private String targetType;

    @Column(nullable = false, length = 64)
    private String targetId;

    @Column(length = 200)
    private String targetName;

    @Column(length = 40)
    private String tenantId = "t-1";

    @Column(length = 40)
    private String owner;

    /** 灰度中的版本号 */
    @Column(length = 16)
    private String grayVersion;

    /** 基线版本：回滚目标 */
    @Column(length = 16)
    private String baselineVersion;

    /** 放量档位 0 / 5 / 20 / 50 / 100，存量默认 100 保证升级后行为不变 */
    @Column(nullable = false)
    private int ratio = 100;

    /** 白名单：租户，逗号分隔 */
    @Column(length = 1000)
    private String whiteTenants;

    /** 白名单：角色，逗号分隔 */
    @Column(length = 1000)
    private String whiteRoles;

    /** 白名单：用户，逗号分隔 */
    @Column(length = 1000)
    private String whiteUsers;

    /** 灰度中 / 已全量 / 已回滚 */
    @Column(nullable = false, length = 16)
    private String status = "已全量";

    @Column(length = 40)
    private String operator;

    private LocalDateTime lastAdjustedAt;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}

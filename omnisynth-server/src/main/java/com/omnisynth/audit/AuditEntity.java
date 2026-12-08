package com.omnisynth.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 审计日志。
 *
 * <p>二期先落「可查询、可导出」的结构化日志；P2-E 将在此基础上补充链式哈希、
 * 只读存储与防篡改校验，表结构保持兼容，后续只增字段不改语义。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_audit")
public class AuditEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false)
    private LocalDateTime time;

    @Column(nullable = false, length = 40)
    private String actor;

    /** 所属租户 ID：可空，存量数据留空按全局可见兼容 */
    @Column(nullable = true, length = 40)
    private String tenantId;

    @Column(nullable = false, length = 80)
    private String action;

    @Column(length = 160)
    private String resource;

    /** 智能体 / 工作流 / 知识库 / 用户 / 租户 等 */
    @Column(length = 20)
    private String resourceType;

    @Column(length = 10)
    private String result = "成功";

    @Column(length = 40)
    private String ip;

    @Column(length = 500)
    private String detail;
}

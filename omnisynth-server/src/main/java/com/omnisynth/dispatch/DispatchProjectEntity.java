package com.omnisynth.dispatch;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 智能体调度项目。
 *
 * <p>项目是协作与任务隔离的边界（借鉴 DS-Bot「群=项目边界」）。
 * goalJson 保存目标、验收标准、约束与阶段计划，阶段验收必须附带证据。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_dispatch_project")
public class DispatchProjectEntity {

    @Id
    @Column(length = 64)
    private String id;

    /** 租户隔离键，所有查询必须携带 */
    @Column(nullable = false, length = 40)
    private String tenantId;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(length = 500)
    private String description;

    /** 项目发起人与默认 owner */
    @Column(nullable = false, length = 40)
    private String ownerId;

    /** 目标 JSON：{objective, acceptance, constraints, stages:[{name, tasks, evidence}]} */
    @Column(columnDefinition = "TEXT")
    private String goalJson;

    /** 目标版本号，每次更新目标自增，便于追溯 */
    @Column(nullable = false)
    private int goalVersion = 1;

    /** active / review / blocked / done / cancelled */
    @Column(nullable = false, length = 20)
    private String status = "active";

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;
}

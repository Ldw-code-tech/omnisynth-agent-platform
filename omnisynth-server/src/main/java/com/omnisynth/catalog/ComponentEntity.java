package com.omnisynth.catalog;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 组件中心条目：可复用的 RAG、工具适配、HITL、安全脱敏等通用组件。
 */
@Getter
@Setter
@Entity
@Table(name = "os_component")
public class ComponentEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 120)
    private String name;

    /** RAG / 工具适配 / HITL / 安全脱敏 / 多模态 / 留痕审计 */
    @Column(nullable = false, length = 20)
    private String category;

    @Column(nullable = false, length = 16)
    private String version = "v1.0";

    @Column(length = 500)
    private String description;

    /** 依赖组件 JSON：字符串数组 */
    @Column(columnDefinition = "TEXT")
    private String dependenciesJson;

    private long calls;

    private double successRate;

    /** 已上架 / 待上架 / 已下架 */
    @Column(nullable = false, length = 10)
    private String status = "待上架";

    @Column(length = 40)
    private String tenantId = "t-1";

    private LocalDateTime updatedAt;
}

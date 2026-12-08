package com.omnisynth.catalog;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 原子组件：最小可复用能力单元，供编排时按输入契约调用。
 */
@Getter
@Setter
@Entity
@Table(name = "os_atom")
public class AtomEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 120)
    private String name;

    /** 知识问答 / 内容生成 / 审核检测 / 数据分析 */
    @Column(nullable = false, length = 20)
    private String category;

    @Column(length = 80)
    private String engine;

    @Column(length = 500)
    private String description;

    @Column(nullable = false, length = 16)
    private String version = "v1.0";

    private long calls;

    private long p95;

    private double successRate;

    /** 可用 / 灰度 / 维护中 */
    @Column(nullable = false, length = 10)
    private String status = "可用";

    @Column(length = 40)
    private String tenantId = "t-1";

    private LocalDateTime updatedAt;
}

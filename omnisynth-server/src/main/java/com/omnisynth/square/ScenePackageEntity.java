package com.omnisynth.square;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 场景包（T-M12-04）。
 *
 * <p>把「智能体 + 工作流 + 技能 + 知识库模板」打成可一键安装的组合，
 * items 按 {@code 类型:ID} 逐行存储，避免为清单再建一张明细表。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_scene_package")
public class ScenePackageEntity {

    public static final String STATUS_ONLINE = "上架";
    public static final String STATUS_OFFLINE = "下架";

    @Id
    @Column(length = 64, nullable = false)
    private String id;

    @Column(length = 120, nullable = false)
    private String name;

    @Column(length = 500)
    private String description;

    @Column(length = 40)
    private String category;

    @Column(name = "cover_color", length = 20)
    private String coverColor = "#165DFF";

    /** 资产清单：每行 {@code AGENT:id} / {@code WORKFLOW:id} / {@code SKILL:id} / {@code KB:id} */
    @Column(columnDefinition = "TEXT")
    private String items;

    @Column(nullable = false)
    private long installs;

    @Column(length = 16, nullable = false)
    private String status = STATUS_ONLINE;

    @Column(length = 40, nullable = false)
    private String owner;

    @Column(name = "tenant_id", length = 40, nullable = false)
    private String tenantId = "t-1";

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}

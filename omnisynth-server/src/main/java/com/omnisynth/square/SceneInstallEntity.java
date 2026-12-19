package com.omnisynth.square;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 场景包安装记录（T-M12-04）。
 *
 * <p>同一用户对同一场景包只保留一条，重复安装走「已安装」分支，
 * 不会重复创建资产，也不会重复累加安装数。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_scene_install")
public class SceneInstallEntity {

    @Id
    @Column(length = 64, nullable = false)
    private String id;

    @Column(name = "package_id", length = 64, nullable = false)
    private String packageId;

    @Column(length = 40, nullable = false)
    private String owner;

    /** 安装结果摘要，例如「跳过 2 个已存在资产」 */
    @Column(length = 500)
    private String result;

    @Column(name = "tenant_id", length = 40, nullable = false)
    private String tenantId = "t-1";

    @Column(name = "created_at")
    private LocalDateTime createdAt;
}

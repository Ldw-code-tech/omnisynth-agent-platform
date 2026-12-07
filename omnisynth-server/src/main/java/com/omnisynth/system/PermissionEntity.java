package com.omnisynth.system;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * 权限点目录。
 *
 * <p>权限点分为菜单、使用、管理三类，供角色配置页勾选。权限点由平台内置，
 * 运维可按版本增量补充。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_permission")
public class PermissionEntity {

    @Id
    @Column(length = 80)
    private String permissionKey;

    @Column(nullable = false, length = 80)
    private String name;

    /** 菜单 / 使用 / 管理 */
    @Column(nullable = false, length = 8)
    private String type;

    @Column(length = 60)
    private String module;

    @Column(length = 200)
    private String description;

    /** 展示排序，越小越靠前 */
    private int sort;
}

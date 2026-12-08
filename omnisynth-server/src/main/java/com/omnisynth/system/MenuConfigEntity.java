package com.omnisynth.system;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 租户菜单配置。
 *
 * <p>只保存对静态菜单目录（前端 MENUS）的覆盖：排序、隐藏、删除标记，
 * 以及从现有页面新增的自定义菜单项。配置按租户隔离，
 * 各租户互不影响；菜单项使用 menuKey 作为业务主键。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_menu_config", uniqueConstraints = @UniqueConstraint(columnNames = {"tenant_id", "menu_key"}))
public class MenuConfigEntity {

    @Id
    @Column(length = 40)
    private String id;

    /** 所属租户，隔离键 */
    @Column(nullable = false, length = 40)
    private String tenantId;

    /** 菜单唯一键，对应静态菜单项的 key */
    @Column(nullable = false, length = 60)
    private String menuKey;

    /** 父级 key；为空表示一级菜单 */
    @Column(length = 60)
    private String parentKey;

    /** 菜单显示名 */
    @Column(nullable = false, length = 60)
    private String title;

    /** 前端路由路径 */
    @Column(length = 160)
    private String path;

    /** 图标标识，与前端 iconOf 映射一致 */
    @Column(length = 40)
    private String icon;

    /** RBAC 模块 key */
    @Column(length = 30)
    private String module;

    /** 是否隐藏（仍保留配置，可恢复） */
    @Column(nullable = false)
    private boolean hidden;

    /** 是否已删除；对静态菜单是软删除，对新增菜单可物理删除 */
    @Column(nullable = false)
    private boolean deleted;

    /** 是否为新增的菜单项（非静态目录） */
    @Column(nullable = false)
    private boolean custom;

    /** 同级排序值，越小越靠前 */
    @Column(nullable = false)
    private int sortOrder;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}

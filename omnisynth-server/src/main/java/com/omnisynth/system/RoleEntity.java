package com.omnisynth.system;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * 角色。
 *
 * <p>角色决定「使用轨」与「管理轨」两类权限：使用轨控制可调用的智能体范围，
 * 管理轨控制可管理的资产与系统模块。权限点以 JSON 数组保存，便于扩展。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_role")
public class RoleEntity {

    /** 角色标识：admin / developer / operator / user / auditor */
    @Id
    @Column(length = 30)
    private String roleKey;

    @Column(nullable = false, length = 60)
    private String name;

    @Column(length = 300)
    private String description;

    /** 使用权限 JSON 数组 */
    @Column(columnDefinition = "TEXT")
    private String usageJson;

    /** 管理权限 JSON 数组 */
    @Column(columnDefinition = "TEXT")
    private String manageJson;

    /** 可见菜单模块 JSON 数组 */
    @Column(columnDefinition = "TEXT")
    private String modulesJson;

    /** 细粒度权限点 JSON 数组 */
    @Column(columnDefinition = "TEXT")
    private String permissionsJson;

    /** 是否内置角色：内置角色不允许删除 */
    @Column(nullable = false)
    private boolean builtin = true;
}

package com.omnisynth.auth;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 平台用户。
 *
 * <p>表名使用 {@code os_user} 前缀：避免与数据库保留字 user 冲突，同时为后续
 * 多租户表统一前缀（os_*）预留规范。密码只存加盐哈希，永不落明文。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_user")
public class UserEntity {

    @Id
    @Column(length = 40)
    private String id;

    @Column(nullable = false, length = 40)
    private String name;

    /** 登录账号，全局唯一（租户内唯一策略在 P2-K 多租户中落地） */
    @Column(nullable = false, unique = true, length = 60)
    private String account;

    /** 密码哈希：SHA-256(salt + password) */
    @Column(nullable = false, length = 128)
    private String passwordHash;

    /** 密码盐值，每个用户独立 */
    @Column(nullable = false, length = 64)
    private String salt;

    /** 角色：admin / developer / user / operator / auditor（列名避开 MySQL 8 关键字 role） */
    @Column(name = "role_key", nullable = false, length = 30)
    private String role;

    @Column(length = 60)
    private String department;

    /** 手机号：用户自助维护，用于通知触达，可为空 */
    @Column(length = 20)
    private String phone;

    /** 账号状态：启用 / 禁用 */
    @Column(nullable = false, length = 10)
    private String status = "启用";

    @Column(length = 40)
    private String tenantId;

    /** 头像：图片 data URI（前端上传前已压缩），为空时前端回退显示姓名首字 */
    @Column(columnDefinition = "text")
    private String avatar;

    private LocalDateTime lastLogin;

    private LocalDateTime createdAt;
}

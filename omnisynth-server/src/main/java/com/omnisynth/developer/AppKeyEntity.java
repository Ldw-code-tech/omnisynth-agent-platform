package com.omnisynth.developer;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 应用密钥：只保存哈希与前缀，明文仅在创建时返回一次。
 */
@Getter
@Setter
@Entity
@Table(name = "os_app_key")
public class AppKeyEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 64)
    private String appId;

    @Column(nullable = false, length = 60)
    private String name;

    /** 密钥前缀，用于定位记录：osk_xxxxxxxx */
    @Column(nullable = false, unique = true, length = 40)
    private String prefix;

    /** SHA-256(secret) */
    @Column(nullable = false, length = 128)
    private String secretHash;

    /** 沙箱 / 生产 */
    @Column(nullable = false, length = 10)
    private String environment = "沙箱";

    /** 启用 / 已吊销 */
    @Column(nullable = false, length = 10)
    private String status = "启用";

    /** 调用配额：0 表示不限制 */
    private long callQuota;

    private long calls;

    private LocalDateTime lastUsedAt;

    private LocalDateTime createdAt;
}

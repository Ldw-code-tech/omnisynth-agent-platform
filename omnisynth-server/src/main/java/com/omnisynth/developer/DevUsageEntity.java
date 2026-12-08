package com.omnisynth.developer;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 应用按月计量：调用次数与 Token 消耗，用于账单与分润。
 */
@Getter
@Setter
@Entity
@Table(name = "os_dev_usage")
public class DevUsageEntity {

    @Id
    @Column(length = 96)
    private String id;

    @Column(nullable = false, length = 64)
    private String appId;

    @Column(length = 64)
    private String keyId;

    /** 账期：yyyy-MM */
    @Column(nullable = false, length = 10)
    private String period;

    private long calls;

    private long tokens;

    private LocalDateTime updatedAt;
}

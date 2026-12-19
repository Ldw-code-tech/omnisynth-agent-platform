package com.omnisynth.developer;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 开发者应用：一个应用对应一组 AppKey 与独立的调用计量。
 */
@Getter
@Setter
@Entity
@Table(name = "os_dev_app")
public class DevAppEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(length = 500)
    private String description;

    /** 应用归属人显示名 */
    @Column(nullable = false, length = 40)
    private String owner;

    /** 沙箱 / 生产 */
    @Column(nullable = false, length = 10)
    private String environment = "沙箱";

    @Column(length = 300)
    private String endpoint;

    /** 开发中 / 已上线 / 已停用 */
    @Column(nullable = false, length = 10)
    private String status = "开发中";

    private long calls;

    /** 应用调用配额，0 表示不限 */
    private long callQuota;

    /** 试用次数额度（T-M12-07），0 表示不限制 */
    @Column(name = "trial_calls")
    private int trialCalls;

    /** 试用 Token 额度（T-M12-07），0 表示不限制 */
    @Column(name = "trial_tokens")
    private long trialTokens;

    @Column(length = 40)
    private String tenantId = "t-1";

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}

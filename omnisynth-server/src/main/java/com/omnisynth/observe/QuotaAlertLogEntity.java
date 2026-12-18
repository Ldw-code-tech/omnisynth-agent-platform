package com.omnisynth.observe;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 配额告警发送记录（T-M10-05）。
 *
 * <p>不用于展示，只用于去重：同一租户在告警窗口期内只发一次，
 * 避免用量停留在阈值上方时每次扫描都写通知。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_quota_alert_log")
public class QuotaAlertLogEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 40)
    private String tenantId;

    /** 触发告警时的使用率（百分比） */
    private long percent;

    private LocalDateTime createdAt;
}

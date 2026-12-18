package com.omnisynth.observe;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 可观测告警订阅（T-M10-05）。
 *
 * <p>用户可以在系统管理里订阅某一类告警（目前是 {@code quota} 配额告警），
 * 订阅后只推给订阅人；无人订阅时退化为全部管理员。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_observe_subscription")
public class ObserveSubscriptionEntity {

    @Id
    @Column(length = 64)
    private String id;

    /** 订阅人显示名，口径与通知收件人一致（ActorContext） */
    @Column(nullable = false, length = 40)
    private String userId;

    /** 告警主题：quota（配额） */
    @Column(nullable = false, length = 20)
    private String topic;

    private LocalDateTime createdAt;
}

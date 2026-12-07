package com.omnisynth.square;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 订阅关系。
 *
 * <p>统一承载「智能体 / 工作流」两类资产的订阅，targetType 区分类型，
 * 唯一约束保证同一用户不会重复订阅同一资产。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_subscription", uniqueConstraints = {
        @UniqueConstraint(name = "uk_sub_owner_target", columnNames = {"owner", "targetType", "targetId"})})
public class SubscriptionEntity {

    @Id
    @Column(length = 64)
    private String id;

    /** 订阅人（当前以姓名标识，接入 SSO 后改为用户 ID） */
    @Column(nullable = false, length = 40)
    private String owner;

    /** AGENT / WORKFLOW */
    @Column(nullable = false, length = 12)
    private String targetType;

    @Column(nullable = false, length = 64)
    private String targetId;

    private LocalDateTime createdAt;
}

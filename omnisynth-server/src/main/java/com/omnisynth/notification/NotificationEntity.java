package com.omnisynth.notification;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 站内通知。
 *
 * <p>审批提交、通过、驳回等关键事件会写入收件人的通知箱，
 * 前端顶栏即可看到未读数量，避免用户错过待办。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_notification")
public class NotificationEntity {

    @Id
    @Column(length = 64)
    private String id;

    /** 收件人显示名，与 ActorContext 口径一致 */
    @Column(nullable = false, length = 40)
    private String userId;

    @Column(nullable = false, length = 120)
    private String title;

    @Column(length = 500)
    private String content;

    /** 审批 / 系统 / 告警 */
    @Column(length = 20)
    private String type = "系统";

    /** 关联对象类型：APPROVAL / TENANT / SYSTEM */
    @Column(length = 20)
    private String linkType;

    @Column(length = 64)
    private String linkId;

    /** MySQL 8 保留字，显式加反引号避免 Hibernate 生成未转义的 read 列。 */
    @Column(name = "`read`", nullable = false)
    private boolean read;

    @Column(length = 40)
    private String tenantId = "t-1";

    private LocalDateTime createdAt;
}

package com.omnisynth.dispatch;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 任务事件流。
 *
 * <p>借鉴 DS-Bot 群聊协议：正文中的 @ 只做展示不触发动作；
 * 真正的委派、评论、状态流转都写为独立事件，只追加不修改，
 * visibility=GROUP 为项目群聊，DIRECT 为私信。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_dispatch_task_event")
public class DispatchTaskEventEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 40)
    private String tenantId;

    @Column(nullable = false, length = 64)
    private String projectId;

    @Column(nullable = false, length = 64)
    private String taskId;

    /** ASSIGN / CLAIM / COMMENT / STATE / DELEGATE / EXECUTION / RESULT / BLOCK */
    @Column(nullable = false, length = 20)
    private String type;

    /** USER / AGENT / SYSTEM */
    @Column(nullable = false, length = 10)
    private String actorType;

    @Column(length = 64)
    private String actorId;

    @Column(columnDefinition = "TEXT")
    private String content;

    /** 证据 JSON：执行结果、验收材料等 */
    @Column(columnDefinition = "TEXT")
    private String evidenceJson;

    /** GROUP / DIRECT */
    @Column(nullable = false, length = 20)
    private String visibility = "GROUP";

    @Column(nullable = false)
    private LocalDateTime createdAt;
}

package com.omnisynth.feedback;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 会话评价。
 *
 * <p>一条记录对应一次用户对智能体回答的评价：评分 1-5、可选标签与文字意见。
 * 评价同时回写到智能体的满意度指标，用于广场排序与运营分析。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_chat_feedback")
public class FeedbackEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 64)
    private String sessionId;

    @Column(length = 64)
    private String agentId;

    @Column(length = 120)
    private String agentName;

    @Column(nullable = false, length = 40)
    private String userId;

    /** 1-5 分，5 为非常满意 */
    @Column(nullable = false)
    private int rating;

    /** 标签 JSON：字符串数组 */
    @Column(columnDefinition = "TEXT")
    private String tagsJson;

    @Column(length = 500)
    private String comment;

    @Column(length = 40)
    private String tenantId = "t-1";

    private LocalDateTime createdAt;
}

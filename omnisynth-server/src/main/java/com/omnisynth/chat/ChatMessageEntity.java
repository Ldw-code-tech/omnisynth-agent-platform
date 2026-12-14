package com.omnisynth.chat;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 会话消息。
 *
 * <p>保存用户与助手的完整往返内容，以及 tokens 与耗时，供会话回放与成本分析。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_chat_message", indexes = @Index(name = "idx_chat_msg_session", columnList = "sessionId"))
public class ChatMessageEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 64)
    private String sessionId;

    /** user / assistant */
    @Column(nullable = false, length = 12)
    private String role;

    @Column(columnDefinition = "TEXT")
    private String content;

    private int tokens;

    private long latencyMs;

    /** 模型思考过程：回看历史会话时同样能展开 */
    @Column(columnDefinition = "TEXT")
    private String thinking;

    /** 回答引用的知识库片段，存 JSON 数组，前端解析后以引用卡片展示 */
    @Column(columnDefinition = "TEXT")
    private String sourcesJson;

    /** 消息反馈：up 点赞 / down 点踩，空表示未评价 */
    @Column(length = 12)
    private String feedback;

    /** 点踩原因 */
    @Column(length = 500)
    private String feedbackText;

    private LocalDateTime createdAt;
}

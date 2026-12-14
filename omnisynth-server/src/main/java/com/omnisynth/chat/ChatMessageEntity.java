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

    /**
     * 纯文本内容（存量字段，保留不动）。
     *
     * <p>多模态消息（T-M5-01）在此只存「文本部分」，图片、文件、语音的结构化描述
     * 放在 {@link #partsJson} 里。这样一期存量消息零迁移即可正常读，
     * 二期新消息即使落到老前端也至少能看到文字。</p>
     */
    @Column(columnDefinition = "TEXT")
    private String content;

    /**
     * 多模态内容数组（T-M5-01），存 JSON，形如：
     * {@code [{"type":"text","text":"..."},{"type":"image","url":"/api/v1/workspace/..."}]}。
     *
     * <p>为 {@code null} 或空表示「纯文本消息」，前端按 {@link #content} 渲染即可，
     * 因此存量数据无需回填（数据一体验收口径）。</p>
     */
    @Column(columnDefinition = "TEXT")
    private String partsJson;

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

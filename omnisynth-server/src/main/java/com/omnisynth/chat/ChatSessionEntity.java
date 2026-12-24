package com.omnisynth.chat;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 会话。
 *
 * <p>一次会话对应一个用户与一个智能体的连续对话，保存智能体、模型与知识库绑定，
 * 消息明细落在 {@link ChatMessageEntity}。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_chat_session")
public class ChatSessionEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(length = 64)
    private String agentId;

    @Column(length = 120)
    private String agentName;

    @Column(nullable = false, length = 160)
    private String title;

    /** 进行中 / 已结束 */
    @Column(nullable = false, length = 8)
    private String status = "进行中";

    @Column(nullable = false, length = 40)
    private String owner;

    /** 所属租户 ID：可空，存量数据留空按全局可见兼容 */
    @Column(nullable = true, length = 40)
    private String tenantId;

    @Column(length = 120)
    private String modelId;

    /** 绑定的知识库 ID 列表 JSON */
    @Column(columnDefinition = "TEXT")
    private String kbIdsJson;

    /** 生成参数：为空表示走平台默认值，持久化后本会话每条消息都按此调用模型 */
    private Double temperature;

    @Column(name = "top_p")
    private Double topP;

    /** 历史字段：平台不再限制输出长度，该列保留仅兼容存量数据，读写均不使用 */
    private Integer maxTokens;

    private Double frequencyPenalty;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}

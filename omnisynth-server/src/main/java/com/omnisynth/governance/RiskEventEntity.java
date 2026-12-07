package com.omnisynth.governance;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 风险事件。
 *
 * <p>敏感词命中、异常调用、越权访问等治理事件统一落表，支持分级处置与闭环。
 * 事件关闭前必须填写处置结论，保证可追溯。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_risk_event")
public class RiskEventEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 160)
    private String title;

    /** 风险等级：高 / 中 / 低 */
    @Column(nullable = false, length = 4)
    private String level = "中";

    /** 事件类型：敏感内容 / 越权访问 / 异常调用 / 其他 */
    @Column(length = 20)
    private String type = "其他";

    /** 关联对象，例如知识库名、智能体名或会话 ID */
    @Column(length = 160)
    private String target;

    @Column(columnDefinition = "TEXT")
    private String detail;

    /** 待处置 / 处置中 / 已关闭 */
    @Column(nullable = false, length = 8)
    private String status = "待处置";

    @Column(length = 40)
    private String reporter;

    @Column(length = 40)
    private String handler;

    @Column(length = 300)
    private String resolution;

    private LocalDateTime createdAt;

    private LocalDateTime handledAt;
}

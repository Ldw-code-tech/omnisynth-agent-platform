package com.omnisynth.governance;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 数据分级策略。
 *
 * <p>按数据级别（公开 / 内部 / 机密）约束适用对象（知识库 / 智能体 / 工作流 / 会话）
 * 的可见范围与使用方式。策略文本由安全管理员维护，执行侧按级别拦截越权访问。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_data_policy")
public class DataPolicyEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 120)
    private String name;

    /** 公开 / 内部 / 机密 */
    @Column(nullable = false, length = 8)
    private String level = "内部";

    /** 适用对象：知识库 / 智能体 / 工作流 / 会话 */
    @Column(length = 20)
    private String scope = "知识库";

    /** 策略文本；列名避开 MySQL 关键字 rule */
    @Column(name = "rule_text", columnDefinition = "TEXT")
    private String rule;

    @Column(nullable = false)
    private boolean enabled = true;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}

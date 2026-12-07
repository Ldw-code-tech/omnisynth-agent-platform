package com.omnisynth.governance;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 敏感词。
 *
 * <p>用于对话与文档内容的合规检查：命中后按处置策略执行拦截、脱敏或仅告警。
 * 词条本身不区分大小写，匹配时统一转小写。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_sensitive_word")
public class SensitiveWordEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, unique = true, length = 120)
    private String word;

    /** 分类：政治敏感 / 商业秘密 / 个人隐私 / 自定义 */
    @Column(length = 20)
    private String category = "自定义";

    /** 风险等级：高 / 中 / 低 */
    @Column(length = 4)
    private String level = "中";

    /** 处置动作：拦截 / 脱敏 / 告警 */
    @Column(length = 8)
    private String action = "告警";

    /** 脱敏替换文本，仅 action=脱敏 时生效 */
    @Column(length = 40)
    private String replacement = "***";

    @Column(nullable = false, length = 8)
    private String status = "启用";

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}

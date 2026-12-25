package com.omnisynth.knowledge;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 知识库标签字典（T-KB-06）。
 *
 * <p>标签按租户维护、跨库复用；文档与标签多对多关联见 {@link KnowledgeDocTagEntity}。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_knowledge_tag", indexes = {
        @Index(name = "idx_kb_tag_tenant", columnList = "tenantId")
})
public class KnowledgeTagEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(length = 64)
    private String tenantId;

    /** 标签名称：租户内唯一 */
    @Column(nullable = false, length = 100)
    private String name;

    /** 标签颜色（十六进制，如 #165DFF） */
    @Column(length = 20)
    private String color;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}

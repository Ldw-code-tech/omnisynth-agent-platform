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
 * 文档-标签关联（T-KB-06）：一篇文档可打多个标签，一个标签可覆盖多篇文档。
 */
@Getter
@Setter
@Entity
@Table(name = "os_knowledge_doc_tag", indexes = {
        @Index(name = "idx_kb_doc_tag_doc", columnList = "docId"),
        @Index(name = "idx_kb_doc_tag_tag", columnList = "tagId")
})
public class KnowledgeDocTagEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 64)
    private String docId;

    @Column(nullable = false, length = 64)
    private String tagId;

    private LocalDateTime createdAt;
}

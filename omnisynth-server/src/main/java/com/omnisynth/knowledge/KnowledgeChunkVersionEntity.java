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
 * 知识切片版本快照（T-KB-07）。
 *
 * <p>只增不改：每次编辑或回滚都生成一条新版本记录，历史内容永久可查、可回滚；
 * 回滚本身也产生新版本，不会抹掉「回滚」这一操作痕迹。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_knowledge_chunk_version", indexes = {
        @Index(name = "idx_kb_chunk_version_chunk", columnList = "chunkId,versionNo")
})
public class KnowledgeChunkVersionEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 64)
    private String chunkId;

    /** 版本号：与切片 version_no 对应，只增不改 */
    @Column(nullable = false)
    private int versionNo;

    /** 该版本的切片正文 */
    @Column(nullable = false, columnDefinition = "LONGTEXT")
    private String content;

    /** 编辑人；为空表示初始版本（系统切分产出） */
    @Column(length = 100)
    private String editor;

    private LocalDateTime createdAt;
}

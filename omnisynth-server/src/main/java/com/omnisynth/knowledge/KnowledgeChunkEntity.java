package com.omnisynth.knowledge;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * 知识切片（P2-B）。
 *
 * <p>切片是检索的最小单元：文档按固定长度滑动窗口切分，
 * 每个切片保存正文与抽取出的关键词。演示环境使用关键词倒排评分；
 * 接入 Milvus / pgvector 后，这里会增加向量列或外部向量 ID。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_knowledge_chunk", indexes = {
        @Index(name = "idx_kb_chunk_kb", columnList = "kbId"),
        @Index(name = "idx_kb_chunk_doc", columnList = "docId")
})
public class KnowledgeChunkEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 64)
    private String kbId;

    @Column(nullable = false, length = 64)
    private String docId;

    /** 冗余文档名：检索结果直接返回，避免逐条回查文档表 */
    @Column(length = 200)
    private String docName;

    /** 切片序号，从 1 开始 */
    private int seq;

    @Column(columnDefinition = "TEXT")
    private String content;

    /** 关键词，逗号分隔，用于关键词检索加权 */
    @Column(columnDefinition = "TEXT")
    private String keywords;
}

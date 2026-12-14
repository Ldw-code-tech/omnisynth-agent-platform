package com.omnisynth.knowledge;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * 知识切片仓储。
 */
public interface KnowledgeChunkRepository extends JpaRepository<KnowledgeChunkEntity, String> {

    /** 按知识库取全部切片：演示环境数据量小，直接在内存中评分 */
    List<KnowledgeChunkEntity> findByKbId(String kbId);

    /** 统计某知识库的切片数 */
    long countByKbId(String kbId);

    /** 删除知识库时级联清理切片 */
    void deleteByKbId(String kbId);

    /** 按文档取切片（T-M17-13 删除同步 / T-M17-14 重建索引：按 doc_id 先删后写） */
    List<KnowledgeChunkEntity> findByDocIdOrderBySeqAsc(String docId);

    /** 删除某文档的全部切片 */
    void deleteByDocId(String docId);

    /** 统计某文档的切片数 */
    long countByDocId(String docId);

    /** 待补偿切片（T-M17-12）：已向量化但尚未同步到外部向量库 */
    List<KnowledgeChunkEntity> findByKbIdAndVectorSyncedFalse(String kbId);

    /** 统计未同步切片数（T-M17-24 统计看板：同步积压量） */
    long countByVectorSyncedFalse();

    /** 缺失向量的切片总量（T-M17-15 存量迁移评估） */
    long countByEmbeddingIsNull();

    /** 缺失向量的切片（补齐向量用，含一期历史数据） */
    List<KnowledgeChunkEntity> findByEmbeddingIsNull();
}

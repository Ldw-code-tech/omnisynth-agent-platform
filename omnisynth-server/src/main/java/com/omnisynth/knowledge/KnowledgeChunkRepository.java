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

    /**
     * 待补偿切片（T-M17-12）：已向量化但尚未同步到外部向量库。
     *
     * <p>切片表的向量同步状态是内存态（{@code vectorSynced} 为 {@code @Transient}，
     * 不落库），因此「待补偿」口径改为「已写入向量文本的切片」—— 启动时由
     * 向量库按 collection 对齐，未对齐的即视为待补偿。</p>
     */
    List<KnowledgeChunkEntity> findByKbIdAndEmbeddingIsNotNull(String kbId);

    /** 统计未同步切片数（T-M17-24 统计看板：同步积压量），口径同上 */
    long countByEmbeddingIsNotNull();

    /** 缺失向量的切片总量（T-M17-15 存量迁移评估） */
    long countByEmbeddingIsNull();

    /** 缺失向量的切片（补齐向量用，含一期历史数据） */
    List<KnowledgeChunkEntity> findByEmbeddingIsNull();

    /** 按知识库与切片类型取切片（T-KB-13 图片画廊：chunk_type = image） */
    List<KnowledgeChunkEntity> findByKbIdAndChunkTypeOrderByDocIdAscSeqAsc(String kbId, String chunkType);

    /**
     * 有效切片数（T-KB-14）：父子块模式下父块只提供上下文，不计入切片统计。
     *
     * <p>用 JPQL 显式排除 parent，避免 SQL 里 {@code <> 'parent'} 把历史 NULL 行漏掉。</p>
     */
    @org.springframework.data.jpa.repository.Query(
            "select count(c) from KnowledgeChunkEntity c where c.kbId = ?1"
                    + " and (c.chunkType is null or c.chunkType <> 'parent')")
    long countEffectiveByKbId(String kbId);

    /** 全局有效切片数：口径同上，排除父块 */
    @org.springframework.data.jpa.repository.Query(
            "select count(c) from KnowledgeChunkEntity c"
                    + " where (c.chunkType is null or c.chunkType <> 'parent')")
    long countEffectiveAll();
}

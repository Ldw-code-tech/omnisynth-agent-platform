package com.omnisynth.knowledge;

import java.util.List;

/**
 * 检索引擎抽象（P2-B）。
 *
 * <p>把「检索实现」与「知识库业务」解耦：知识库服务只依赖本接口，
 * 演示环境默认使用 {@link KeywordRetriever}；接入向量库后，
 * 新增 {@link VectorRetriever} 或 Milvus / pgvector 适配器即可，
 * 上层无需改动。</p>
 *
 * <p>多引擎可同时可用：知识库配置为「混合检索」时，
 * 服务会把各引擎的结果按切片去重合并，取最高分作为最终相似度。</p>
 */
public interface RetrievalEngine {

    /** 引擎标识：keyword / vector */
    String mode();

    /** 当前环境是否可用；不可用时知识库服务自动降级到其他引擎 */
    boolean available();

    /**
     * 执行检索。
     *
     * @param kb     目标知识库（提供名称等元数据）
     * @param chunks 该知识库的全部切片
     * @param query  用户查询
     * @param topK   返回条数上限
     * @return 按相似度倒序的命中片段
     */
    List<KnowledgeDtos.HitView> search(KnowledgeBaseEntity kb, List<KnowledgeChunkEntity> chunks,
                                       String query, int topK);
}

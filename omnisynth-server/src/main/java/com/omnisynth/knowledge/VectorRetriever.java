package com.omnisynth.knowledge;

import com.omnisynth.config.OmniProperties;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 向量检索引擎适配器（预留）。
 *
 * <p>当前演示环境未接入 Milvus / pgvector，是否可用由配置
 * {@code omnisynth.knowledge.vector-enabled} 决定，默认关闭。
 * 开启后仍需补齐「Embedding 调用 + 向量库查询」两段逻辑，
 * 本类已预留统一入口，替换实现不影响知识库业务层。</p>
 *
 * <p>约定：向量不可用时返回空列表，知识库服务会自动降级到关键词检索，
 * 保证「向量检索」配置的知识库依然可以演示。</p>
 */
@Component
public class VectorRetriever implements RetrievalEngine {

    private final OmniProperties properties;

    public VectorRetriever(OmniProperties properties) {
        this.properties = properties;
    }

    @Override
    public String mode() {
        return "vector";
    }

    @Override
    public boolean available() {
        return properties.getKnowledge().isVectorEnabled();
    }

    @Override
    public List<KnowledgeDtos.HitView> search(KnowledgeBaseEntity kb, List<KnowledgeChunkEntity> chunks,
                                              String query, int topK) {
        // 向量库未接入：返回空集合，由 KnowledgeService 降级到关键词检索
        return List.of();
    }
}

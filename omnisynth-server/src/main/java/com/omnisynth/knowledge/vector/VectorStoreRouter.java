package com.omnisynth.knowledge.vector;

import com.omnisynth.config.OmniProperties;
import com.omnisynth.knowledge.EmbeddingClient;
import com.omnisynth.knowledge.KnowledgeBaseEntity;
import com.omnisynth.knowledge.KnowledgeChunkRepository;
import com.omnisynth.knowledge.KnowledgeDtos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * 向量后端装配（T-M17-16 降级装配）。
 *
 * <p>业务侧只注入本类，不直接依赖具体向量库。选择逻辑：</p>
 * <ol>
 *   <li>知识库或个人配置指定 {@code milvus} 且 Milvus 可用 → 走 Milvus；</li>
 *   <li>否则回落内存实现，并在结果里标注 {@code backend=memory}，前端可见；</li>
 *   <li>任一环节异常都只降级不抛错，检索链路始终可用。</li>
 * </ol>
 *
 * <p>同时负责集合命名：集合名一经写入就固定在知识库实体上，
 * 避免知识库改名导致向量失联。</p>
 */
@Component
public class VectorStoreRouter {

    private static final Logger log = LoggerFactory.getLogger(VectorStoreRouter.class);
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final MemoryVectorStore memoryVectorStore;
    private final MilvusVectorStore milvusVectorStore;
    /** pgvector 后端（T-KB-14）：万级切片以内不装 Milvus 的替代方案 */
    private final PgVectorStore pgVectorStore;
    private final OmniProperties properties;
    private final EmbeddingClient embeddingClient;
    private final KnowledgeChunkRepository chunkRepository;

    public VectorStoreRouter(MemoryVectorStore memoryVectorStore,
                            MilvusVectorStore milvusVectorStore,
                            PgVectorStore pgVectorStore,
                            OmniProperties properties,
                            EmbeddingClient embeddingClient,
                            KnowledgeChunkRepository chunkRepository) {
        this.memoryVectorStore = memoryVectorStore;
        this.milvusVectorStore = milvusVectorStore;
        this.pgVectorStore = pgVectorStore;
        this.properties = properties;
        this.embeddingClient = embeddingClient;
        this.chunkRepository = chunkRepository;
    }

    /**
     * 为知识库选择生效的向量库。
     *
     * @param kb 知识库（可为空，为空时按全局配置选择）
     */
    public VectorStore resolve(KnowledgeBaseEntity kb) {
        String wanted = kb != null && kb.getVectorBackend() != null && !kb.getVectorBackend().isBlank()
                ? kb.getVectorBackend()
                : properties.getKnowledge().getVectorBackend();
        if ("milvus".equalsIgnoreCase(wanted)) {
            if (milvusVectorStore.available()) {
                return milvusVectorStore;
            }
            log.debug("Milvus 不可用，知识库 {} 降级", kb == null ? "-" : kb.getId());
        }
        if ("pgvector".equalsIgnoreCase(wanted)) {
            if (pgVectorStore.available()) {
                return pgVectorStore;
            }
            log.debug("pgvector 不可用，知识库 {} 降级为内存向量库", kb == null ? "-" : kb.getId());
        }
        return memoryVectorStore;
    }

    /**
     * 集合名：优先取知识库上已固定的名称，没有则按前缀 + 库 ID 生成并回写。
     *
     * @return 集合名；kb 为空时返回空串（表示不使用集合）
     */
    public String collectionOf(KnowledgeBaseEntity kb) {
        if (kb == null || kb.getId() == null) {
            return "";
        }
        if (kb.getVectorCollection() != null && !kb.getVectorCollection().isBlank()) {
            return kb.getVectorCollection();
        }
        String prefix = properties.getKnowledge().getMilvusCollectionPrefix();
        String collection = (prefix == null ? "omni_kb_" : prefix)
                + kb.getId().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
        // 只在内存里回填，持久化由调用方在事务内完成，避免只读路径写库
        kb.setVectorCollection(collection);
        return collection;
    }

    /** 默认集合名（知识库为空时使用，保证检索链路仍可工作） */
    public String defaultCollection() {
        return properties.getKnowledge().getMilvusCollectionPrefix() + "default";
    }

    public int dimension() {
        return properties.getKnowledge().getEmbeddingDim();
    }

    /** 后端状态视图（T-M17-16）：前端用于展示当前生效后端与待同步量 */
    public KnowledgeDtos.VectorBackendView status() {
        String configured = properties.getKnowledge().getVectorBackend();
        boolean milvusUp = milvusVectorStore.available();
        boolean pgUp = pgVectorStore.available();
        String effective = "memory";
        if ("milvus".equalsIgnoreCase(configured) && milvusUp) {
            effective = "milvus";
        } else if ("pgvector".equalsIgnoreCase(configured) && pgUp) {
            effective = "pgvector";
        }
        long pending = chunkRepository.countByEmbeddingIsNotNull();
        return new KnowledgeDtos.VectorBackendView(
                effective,
                configured,
                milvusUp,
                properties.getKnowledge().getMilvusUrl(),
                properties.getKnowledge().getMilvusCollectionPrefix(),
                properties.getKnowledge().getEmbeddingDim(),
                properties.getKnowledge().getEmbeddingModel(),
                embeddingClient.isMock(),
                pending,
                LocalDateTime.now().format(TIME_FMT),
                pgUp,
                properties.getKnowledge().getPgvectorUrl());
    }

    /** 批量写入向量到指定后端，失败不影响主流程 */
    public int write(KnowledgeBaseEntity kb, List<VectorStore.VectorEntry> entries) {
        if (entries == null || entries.isEmpty()) {
            return 0;
        }
        VectorStore store = resolve(kb);
        String collection = collectionOf(kb);
        if (collection.isBlank()) {
            return 0;
        }
        store.ensureCollection(collection, dimension());
        store.upsert(collection, entries);
        return entries.size();
    }

    /** 按主键删除向量（T-M17-13 删除同步） */
    public void remove(KnowledgeBaseEntity kb, List<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        String collection = collectionOf(kb);
        if (collection.isBlank()) {
            return;
        }
        resolve(kb).delete(collection, ids);
    }

    /** 删除整个集合（知识库删除时调用） */
    public void drop(KnowledgeBaseEntity kb) {
        String collection = collectionOf(kb);
        if (collection.isBlank()) {
            return;
        }
        resolve(kb).dropCollection(collection);
    }
}

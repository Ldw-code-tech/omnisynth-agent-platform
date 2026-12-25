package com.omnisynth.knowledge;

import com.omnisynth.config.OmniProperties;
import com.omnisynth.knowledge.vector.VectorStore;
import com.omnisynth.knowledge.vector.VectorStoreRouter;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 向量检索引擎（T-M17-11 双后端）。
 *
 * <p>两条检索路径，按知识库配置与后端可用性自动选择：</p>
 * <ol>
 *   <li><b>外部向量库</b>（Milvus）：查询向量化后走 ANN 检索，命中主键回表取切片元数据；</li>
 *   <li><b>内存向量</b>（兜底）：逐条读取切片 {@code embedding}，全量余弦扫描。</li>
 * </ol>
 *
 * <p>两条路径都遵守同一口径：余弦低于阈值直接过滤，相似度映射到 0.60 ~ 0.99，
 * 与关键词检索同量纲，保证混合检索可以合并排序。</p>
 */
@Component
public class VectorRetriever implements RetrievalEngine {

    /** 最低余弦阈值：低于该值视为不相关，不进入结果集 */
    private static final double MIN_COSINE = 0.12;

    private final OmniProperties properties;
    private final EmbeddingClient embeddingClient;
    private final VectorStoreRouter vectorStoreRouter;

    public VectorRetriever(OmniProperties properties, EmbeddingClient embeddingClient,
                           VectorStoreRouter vectorStoreRouter) {
        this.properties = properties;
        this.embeddingClient = embeddingClient;
        this.vectorStoreRouter = vectorStoreRouter;
    }

    @Override
    public String mode() {
        return "vector";
    }

    @Override
    public boolean available() {
        // 向量检索开关由配置控制；关闭后知识库服务自动降级到关键词检索
        return properties.getKnowledge().isVectorEnabled();
    }

    @Override
    public List<KnowledgeDtos.HitView> search(KnowledgeBaseEntity kb, List<KnowledgeChunkEntity> chunks,
                                              String query, int topK) {
        if (query == null || query.isBlank() || chunks == null || chunks.isEmpty()) {
            return List.of();
        }
        double[] queryVector = embeddingClient.embed(query);
        if (queryVector.length == 0) {
            return List.of();
        }
        VectorStore store = vectorStoreRouter.resolve(kb);
        // Milvus 可用且已同步过向量 → 走 ANN；否则回落到内存全量扫描
        if (!"memory".equals(store.backend())) {
            List<KnowledgeDtos.HitView> ann = searchByStore(store, kb, chunks, queryVector, topK);
            if (!ann.isEmpty()) {
                return ann;
            }
        }
        return searchInMemory(kb, chunks, queryVector, topK);
    }

    /* ============================================================
     * 外部向量库检索
     * ============================================================ */

    private List<KnowledgeDtos.HitView> searchByStore(VectorStore store, KnowledgeBaseEntity kb,
                                                      List<KnowledgeChunkEntity> chunks,
                                                      double[] queryVector, int topK) {
        String collection = vectorStoreRouter.collectionOf(kb);
        if (collection == null || collection.isBlank()) {
            return List.of();
        }
        float[] query = new float[queryVector.length];
        for (int i = 0; i < queryVector.length; i++) {
            query[i] = (float) queryVector[i];
        }
        List<VectorStore.VectorHit> raw = store.search(collection, query, topK * 2, kb.getId());
        if (raw.isEmpty()) {
            return List.of();
        }
        // 主键索引：ANN 只回主键与分数，切片元数据仍需回表补齐
        Map<String, KnowledgeChunkEntity> index = new HashMap<>();
        for (KnowledgeChunkEntity chunk : chunks) {
            index.put(chunk.getId(), chunk);
        }
        List<KnowledgeDtos.HitView> hits = new ArrayList<>();
        for (VectorStore.VectorHit hit : raw) {
            if (hits.size() >= topK) {
                break;
            }
            KnowledgeChunkEntity chunk = index.get(hit.id());
            if (chunk == null) {
                // 向量已写入但切片已被删除：跳过，等删除同步补偿清理
                continue;
            }
            if (hit.score() < MIN_COSINE) {
                continue;
            }
            double similarity = Math.min(0.99, 0.60 + 0.39 * Math.min(1.0, hit.score()));
            hits.add(toHit(kb, chunk, Math.round(similarity * 1000) / 1000.0));
        }
        return hits;
    }

    /* ============================================================
     * 内存向量检索
     * ============================================================ */

    private List<KnowledgeDtos.HitView> searchInMemory(KnowledgeBaseEntity kb,
                                                       List<KnowledgeChunkEntity> chunks,
                                                       double[] queryVector, int topK) {
        List<Scored> scored = new ArrayList<>();
        for (KnowledgeChunkEntity chunk : chunks) {
            double[] vector = embeddingClient.fromJson(chunk.getEmbedding());
            // 未向量化的切片（历史数据）直接跳过，由补齐任务回填后自然生效
            if (vector == null || vector.length != queryVector.length) {
                continue;
            }
            double cosine = cosine(queryVector, vector);
            if (cosine < MIN_COSINE) {
                continue;
            }
            // 归一化到 0.60 ~ 0.99，与关键词检索保持可比
            double similarity = Math.min(0.99, 0.60 + 0.39 * Math.min(1.0, cosine));
            scored.add(new Scored(chunk, Math.round(similarity * 1000) / 1000.0));
        }
        scored.sort(Comparator.comparingDouble(Scored::similarity).reversed());
        List<KnowledgeDtos.HitView> hits = new ArrayList<>();
        for (Scored item : scored) {
            if (hits.size() >= topK) {
                break;
            }
            hits.add(toHit(kb, item.chunk, item.similarity));
        }
        return hits;
    }

    /** 构造命中视图：补齐页码、标题路径与偏移，供前端溯源定位（T-M17-19） */
    private KnowledgeDtos.HitView toHit(KnowledgeBaseEntity kb, KnowledgeChunkEntity chunk,
                                        double similarity) {
        return new KnowledgeDtos.HitView(
                kb.getId(), kb.getName(), chunk.getDocId(), chunk.getDocName(),
                chunk.getSeq(), similarity,
                chunk.getContent() == null ? "" : chunk.getContent(),
                chunk.getId(), chunk.getPageFrom(), chunk.getPageTo(),
                chunk.getHeadingPath(), chunk.getCharStart(), chunk.getCharEnd(),
                null, null, null, chunk.getMediaUrl(), null);
    }

    /** 余弦相似度：向量已归一化，点积即为余弦值 */
    private double cosine(double[] a, double[] b) {
        double dot = 0;
        double normA = 0;
        double normB = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            normA += a[i] * a[i];
            normB += b[i] * b[i];
        }
        if (normA == 0 || normB == 0) {
            return 0;
        }
        return dot / (Math.sqrt(normA) * Math.sqrt(normB));
    }

    /** 内部评分载体：保留切片与归一化后的相似度 */
    private record Scored(KnowledgeChunkEntity chunk, double similarity) {
    }
}

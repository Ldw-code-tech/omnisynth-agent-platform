package com.omnisynth.knowledge;

import com.omnisynth.config.OmniProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 向量检索引擎（P2-B 增强）。
 *
 * <p>实现「查询向量化 + 切片向量余弦相似度」的内存检索：</p>
 * <ol>
 *   <li>用 {@link EmbeddingClient} 把查询转为向量；</li>
 *   <li>逐条读取切片 {@code embedding} 字段，跳过未向量化的切片；</li>
 *   <li>计算余弦相似度，低于阈值的直接过滤，避免弱相关片段污染结果；</li>
 *   <li>把余弦值映射到 0.60 ~ 0.99，与关键词检索保持同一量纲，
 *       便于混合检索合并排序。</li>
 * </ol>
 *
 * <p>该实现的检索规模适配演示环境（单库千级切片）；
 * 数据量增大后可替换为 Milvus / pgvector，仅需替换本类，
 * 知识库业务层与检索引擎接口保持不变。</p>
 */
@Component
public class VectorRetriever implements RetrievalEngine {

    /** 最低余弦阈值：低于该值视为不相关，不进入结果集 */
    private static final double MIN_COSINE = 0.12;

    private final OmniProperties properties;
    private final EmbeddingClient embeddingClient;

    public VectorRetriever(OmniProperties properties, EmbeddingClient embeddingClient) {
        this.properties = properties;
        this.embeddingClient = embeddingClient;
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
        if (query == null || query.isBlank() || chunks.isEmpty()) {
            return List.of();
        }
        double[] queryVector = embeddingClient.embed(query);
        if (queryVector.length == 0) {
            return List.of();
        }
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
            KnowledgeChunkEntity chunk = item.chunk;
            hits.add(new KnowledgeDtos.HitView(
                    kb.getId(), kb.getName(), chunk.getDocId(), chunk.getDocName(),
                    chunk.getSeq(), item.similarity,
                    chunk.getContent() == null ? "" : chunk.getContent()));
        }
        return hits;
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

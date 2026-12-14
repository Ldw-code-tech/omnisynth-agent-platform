package com.omnisynth.knowledge.vector;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存向量库（T-M17-16 降级实现）。
 *
 * <p>不需外部依赖，Milvus 未部署或不可达时自动接管：
 * 集合以 Map 形式常驻堆内存，检索为全量余弦扫描。适用于单机 / 演示 / 灾备场景。</p>
 *
 * <p>内存实现不接受持久化承诺：进程重启后向量全部丢失，
 * 因此业务侧仍以 MySQL 的 {@code embedding} 字段为准，重启后由迁移任务补齐。</p>
 */
@Component
public class MemoryVectorStore implements VectorStore {

    /** 集合名 -> (主键 -> 向量条目) */
    private final Map<String, Map<String, VectorStore.VectorEntry>> collections = new ConcurrentHashMap<>();

    @Override
    public String backend() {
        return "memory";
    }

    @Override
    public boolean available() {
        return true;
    }

    @Override
    public void ensureCollection(String collection, int dimension) {
        // 内存实现无预建概念，按需懒创建
        collections.computeIfAbsent(collection, key -> new ConcurrentHashMap<>());
    }

    @Override
    public void upsert(String collection, List<VectorStore.VectorEntry> vectors) {
        if (vectors == null || vectors.isEmpty()) {
            return;
        }
        Map<String, VectorStore.VectorEntry> target =
                collections.computeIfAbsent(collection, key -> new ConcurrentHashMap<>());
        for (VectorStore.VectorEntry entry : vectors) {
            if (entry != null && entry.id() != null && entry.vector() != null) {
                target.put(entry.id(), entry);
            }
        }
    }

    @Override
    public void delete(String collection, List<String> ids) {
        Map<String, VectorStore.VectorEntry> target = collections.get(collection);
        if (target == null || ids == null) {
            return;
        }
        ids.forEach(target::remove);
    }

    @Override
    public List<VectorStore.VectorHit> search(String collection, float[] vector,
                                              int topK, String kbId) {
        Map<String, VectorStore.VectorEntry> target = collections.get(collection);
        if (target == null || target.isEmpty() || vector == null) {
            return List.of();
        }
        List<VectorStore.VectorHit> hits = new ArrayList<>();
        for (VectorStore.VectorEntry entry : target.values()) {
            // 知识库过滤：集合内可能混存多库数据时按 kbId 收窄
            if (kbId != null && !kbId.isBlank() && !kbId.equals(entry.kbId())) {
                continue;
            }
            double score = cosine(vector, entry.vector());
            if (score <= 0) {
                continue;
            }
            hits.add(new VectorStore.VectorHit(entry.id(), score, entry));
        }
        hits.sort(Comparator.comparingDouble(VectorStore.VectorHit::score).reversed());
        return hits.size() <= topK ? hits : hits.subList(0, topK);
    }

    @Override
    public void dropCollection(String collection) {
        collections.remove(collection);
    }

    @Override
    public long count(String collection) {
        Map<String, VectorStore.VectorEntry> target = collections.get(collection);
        return target == null ? 0 : target.size();
    }

    /** 余弦相似度：维度不一致返回 0（换模型后的脏数据直接忽略） */
    private double cosine(float[] a, float[] b) {
        if (b == null || a.length != b.length) {
            return 0;
        }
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
}

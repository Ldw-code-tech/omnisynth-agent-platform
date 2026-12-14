package com.omnisynth.knowledge.vector;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.config.OmniProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Milvus 向量库实现（T-M17-11）。
 *
 * <p>通过 Milvus 的 RESTful 接口（v2.3+ 默认开放 19530 端口 HTTP 通道）访问，
 * 不引入官方 SDK，避免内网离线部署时拉不到依赖。核心能力：</p>
 * <ul>
 *   <li>集合按知识库划分，使用 HNSW 索引 + COSINE 度量（{@code mode=vector}）；</li>
 *   <li>健康探测结果缓存 {@code milvus-health-seconds} 秒，避免每次检索都打远程；</li>
 *   <li>任何远程异常都不抛给业务层，改为 {@link #available()} 返回 false，
 *       由装配层降级到内存实现，检索链路永不中断。</li>
 * </ul>
 *
 * <p>配置项：{@code omnisynth.knowledge.milvus-url} / {@code milvus-collection-prefix}。</p>
 */
@Component
public class MilvusVectorStore implements VectorStore {

    private static final Logger log = LoggerFactory.getLogger(MilvusVectorStore.class);

    private final OmniProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    /** 健康探测缓存 */
    private volatile boolean healthCache = false;
    private volatile Instant healthCheckedAt = Instant.EPOCH;

    public MilvusVectorStore(OmniProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .build();
    }

    @Override
    public String backend() {
        return "milvus";
    }

    @Override
    public boolean available() {
        String url = baseUrl();
        if (url.isBlank()) {
            return false;
        }
        int ttl = Math.max(5, properties.getKnowledge().getMilvusHealthSeconds());
        if (Instant.now().isAfter(healthCheckedAt.plusSeconds(ttl))) {
            healthCache = probe(url);
            healthCheckedAt = Instant.now();
        }
        return healthCache;
    }

    /** 健康探测：调用集合列表接口，2xx 即视为可用 */
    private boolean probe(String url) {
        try {
            HttpResponse<String> response = post("/v2/vectordb/collections/list",
                    Map.of("dbName", "default"));
            boolean ok = response != null && response.statusCode() >= 200 && response.statusCode() < 300;
            if (!ok) {
                log.warn("Milvus 健康探测失败，HTTP {}", response == null ? "-" : response.statusCode());
            }
            return ok;
        } catch (Exception e) {
            log.warn("Milvus 不可达，将降级为内存向量库：{}", e.getMessage());
            return false;
        }
    }

    @Override
    public void ensureCollection(String collection, int dimension) {
        if (!available()) {
            return;
        }
        try {
            // 已存在则幂等返回，Milvus 会返回 65535 类错误码，忽略即可
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("collectionName", collection);
            body.put("dimension", dimension);
            body.put("metricType", "COSINE");
            body.put("primaryFieldName", "id");
            body.put("vectorFieldName", "vector");
            // HNSW：M=16 兼顾召回与内存，efConstruction=200 为通用推荐值
            body.put("indexType", "HNSW");
            body.put("params", Map.of("M", 16, "efConstruction", 200));
            body.put("idType", "VarChar");
            body.put("maxLength", 64);
            post("/v2/vectordb/collections/create", body);
        } catch (Exception e) {
            log.warn("创建 Milvus 集合 {} 失败：{}", collection, e.getMessage());
        }
    }

    @Override
    public void upsert(String collection, List<VectorEntry> vectors) {
        if (!available() || vectors == null || vectors.isEmpty()) {
            return;
        }
        try {
            List<Map<String, Object>> rows = new ArrayList<>(vectors.size());
            for (VectorEntry entry : vectors) {
                if (entry == null || entry.vector() == null) {
                    continue;
                }
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", entry.id());
                row.put("vector", toList(entry.vector()));
                row.put("kb_id", safe(entry.kbId()));
                row.put("doc_id", safe(entry.docId()));
                row.put("doc_name", safe(entry.docName()));
                row.put("chunk_no", entry.chunkNo());
                row.put("text", safe(entry.text()));
                rows.add(row);
            }
            if (rows.isEmpty()) {
                return;
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("collectionName", collection);
            body.put("data", rows);
            post("/v2/vectordb/entities/upsert", body);
        } catch (Exception e) {
            log.warn("Milvus 写入 {} 条向量失败：{}", vectors.size(), e.getMessage());
        }
    }

    @Override
    public void delete(String collection, List<String> ids) {
        if (!available() || ids == null || ids.isEmpty()) {
            return;
        }
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("collectionName", collection);
            body.put("filter", "id in [" + String.join(",", ids.stream()
                    .map(id -> "\"" + id + "\"").toList()) + "]");
            post("/v2/vectordb/entities/delete", body);
        } catch (Exception e) {
            log.warn("Milvus 删除向量失败：{}", e.getMessage());
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<VectorHit> search(String collection, float[] vector, int topK, String kbId) {
        if (!available() || vector == null) {
            return List.of();
        }
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("collectionName", collection);
            body.put("data", List.of(toList(vector)));
            body.put("annsField", "vector");
            body.put("limit", topK);
            body.put("outputFields", List.of("kb_id", "doc_id", "doc_name", "chunk_no", "text"));
            // mode=vector：纯向量检索；带 kbId 时追加标量过滤
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("metricType", "COSINE");
            params.put("params", Map.of("ef", Math.max(64, topK * 4)));
            body.put("searchParams", params);
            if (kbId != null && !kbId.isBlank()) {
                body.put("filter", "kb_id == \"" + kbId + "\"");
            }
            HttpResponse<String> response = post("/v2/vectordb/entities/search", body);
            if (response == null || response.statusCode() < 200 || response.statusCode() >= 300) {
                return List.of();
            }
            Map<String, Object> root = objectMapper.readValue(response.body(), Map.class);
            Object data = root.get("data");
            if (!(data instanceof List<?> outer) || outer.isEmpty()) {
                return List.of();
            }
            Object first = outer.get(0);
            List<Map<String, Object>> rows = first instanceof List<?> inner
                    ? (List<Map<String, Object>>) inner
                    : (List<Map<String, Object>>) outer;
            List<VectorHit> hits = new ArrayList<>(rows.size());
            for (Map<String, Object> row : rows) {
                String id = String.valueOf(row.get("id"));
                double score = row.get("distance") instanceof Number number ? number.doubleValue() : 0;
                VectorEntry entry = new VectorEntry(id, null,
                        row.get("text") == null ? null : String.valueOf(row.get("text")),
                        row.get("kb_id") == null ? null : String.valueOf(row.get("kb_id")),
                        row.get("doc_id") == null ? null : String.valueOf(row.get("doc_id")),
                        row.get("doc_name") == null ? null : String.valueOf(row.get("doc_name")),
                        row.get("chunk_no") instanceof Number number ? number.intValue() : 0);
                hits.add(new VectorHit(id, score, entry));
            }
            return hits;
        } catch (Exception e) {
            log.warn("Milvus 检索失败，返回空结果：{}", e.getMessage());
            return List.of();
        }
    }

    @Override
    public void dropCollection(String collection) {
        if (!available()) {
            return;
        }
        try {
            post("/v2/vectordb/collections/drop", Map.of("collectionName", collection));
        } catch (Exception e) {
            log.warn("删除 Milvus 集合 {} 失败：{}", collection, e.getMessage());
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public long count(String collection) {
        if (!available()) {
            return 0;
        }
        try {
            HttpResponse<String> response = post("/v2/vectordb/collections/getStats",
                    Map.of("collectionName", collection));
            if (response == null || response.statusCode() < 200 || response.statusCode() >= 300) {
                return 0;
            }
            Map<String, Object> root = objectMapper.readValue(response.body(), Map.class);
            Object data = root.get("data");
            if (data instanceof Map<?, ?> map && map.get("rowCount") instanceof Number number) {
                return number.longValue();
            }
            return 0;
        } catch (Exception e) {
            return 0;
        }
    }

    /* ============================================================
     * HTTP 工具
     * ============================================================ */

    private String baseUrl() {
        String url = properties.getKnowledge().getMilvusUrl();
        if (url == null || url.isBlank()) {
            return "";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private HttpResponse<String> post(String path, Map<String, Object> body) {
        String base = baseUrl();
        if (base.isBlank()) {
            return null;
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(base + path))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(
                            objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
            return httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (Exception e) {
            log.debug("Milvus 调用 {} 异常：{}", path, e.getMessage());
            return null;
        }
    }

    /** float[] 转 List<Float>，Milvus REST 接受 JSON 数组 */
    private List<Float> toList(float[] vector) {
        List<Float> values = new ArrayList<>(vector.length);
        for (float v : vector) {
            values.add(v);
        }
        return values;
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }
}

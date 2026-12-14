package com.omnisynth.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.config.OmniProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 启发式重排器（P2-B 增强）。
 *
 * <p>关键词与向量两路召回后，直接用相似度排序容易让「分数高但答非所问」
 * 的片段排在前面。本类在截断前做一次轻量重排：</p>
 * <ul>
 *   <li>查询词覆盖率：片段正文命中查询词越多，得分越高；</li>
 *   <li>来源标题命中：文档名包含查询词时给予少量加权，强调主题一致性；</li>
 *   <li>最终排序分 = 相似度 × 0.65 + 覆盖率 × 0.30 + 标题加权。</li>
 * </ul>
 *
 * <p>该实现不依赖外部 Rerank 模型，可解释、零额外延迟；
 * 后续接入 bge-reranker 时，只需替换本类实现，调用方无需改动。</p>
 */
@Component
public class KnowledgeReranker {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeReranker.class);

    private final OmniProperties properties;
    private final ObjectMapper objectMapper;

    /** 远程 Rerank 接口，例如 LiteLLM /v1/rerank；为空时使用内置启发式重排 */
    @Value("${omnisynth.knowledge.rerank-url:}")
    private String rerankUrl;
    @Value("${omnisynth.knowledge.rerank-model:bge-reranker-v2-m3}")
    private String rerankModel;

    public KnowledgeReranker(OmniProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    /**
     * 重排并截断（兼容一期签名，按配置开关决定是否重排）。
     *
     * @param query 用户查询
     * @param hits  合并后的候选片段（可能超过 topK）
     * @param topK  最终返回条数
     */
    public List<KnowledgeDtos.HitView> rerank(String query, List<KnowledgeDtos.HitView> hits, int topK) {
        return rerank(query, hits, topK, properties.getKnowledge().isRerankEnabled());
    }

    /**
     * 重排并截断（T-M17-18 / T-M17-22 支持显式开关）。
     *
     * <p>检索测试台需要「重排前后对比」，因此把开关显式化：请求侧可临时
     * 覆盖全局配置，便于运营人员直观看到重排效果。</p>
     *
     * @param enabled false 时保持原有相似度排序，仅做截断
     */
    public List<KnowledgeDtos.HitView> rerank(String query, List<KnowledgeDtos.HitView> hits, int topK,
                                              boolean enabled) {
        if (hits == null || hits.isEmpty()) {
            return hits == null ? List.of() : hits;
        }
        if (!enabled) {
            return hits.size() <= topK ? hits : hits.subList(0, topK);
        }
        // 重排候选倍数（T-M17-18）：多召回一些再精排，避免好片段在初排阶段就被截掉
        int candidates = Math.max(1, properties.getKnowledge().getRerankCandidates());
        int pool = Math.min(hits.size(), Math.max(topK, topK * candidates));
        List<KnowledgeDtos.HitView> limited = hits.size() <= pool ? hits : hits.subList(0, pool);
        // 配置了远程 Rerank 服务时优先使用真实模型，失败自动回退启发式
        if (rerankUrl != null && !rerankUrl.isBlank()) {
            List<KnowledgeDtos.HitView> remote = remoteRerank(query, limited, topK);
            if (!remote.isEmpty()) {
                return remote;
            }
        }
        List<String> terms = KeywordRetriever.tokenize(query);
        if (terms.isEmpty()) {
            return limited.size() <= topK ? limited : limited.subList(0, topK);
        }
        List<Scored> scored = new ArrayList<>(limited.size());
        for (KnowledgeDtos.HitView hit : limited) {
            String text = hit.text() == null ? "" : hit.text().toLowerCase(Locale.ROOT);
            String docName = hit.docName() == null ? "" : hit.docName().toLowerCase(Locale.ROOT);
            int matched = 0;
            boolean titleHit = false;
            for (String term : terms) {
                if (text.contains(term)) {
                    matched++;
                }
                if (docName.contains(term)) {
                    titleHit = true;
                }
            }
            double coverage = (double) matched / terms.size();
            double score = hit.similarity() * 0.65 + coverage * 0.30 + (titleHit ? 0.06 : 0);
            scored.add(new Scored(hit, score));
        }
        scored.sort(Comparator.comparingDouble(Scored::score).reversed());
        List<KnowledgeDtos.HitView> reranked = new ArrayList<>();
        for (Scored item : scored) {
            if (reranked.size() >= topK) {
                break;
            }
            reranked.add(item.hit);
        }
        return reranked;
    }

    /** 远程 Rerank：POST {model, query, documents, top_n}，按返回顺序重排 */
    private List<KnowledgeDtos.HitView> remoteRerank(String query, List<KnowledgeDtos.HitView> hits, int topK) {
        try {
            List<String> documents = hits.stream().map(KnowledgeDtos.HitView::text).toList();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", rerankModel);
            body.put("query", query);
            body.put("documents", documents);
            body.put("top_n", Math.min(topK, hits.size()));
            HttpRequest request = HttpRequest.newBuilder(URI.create(rerankUrl))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(
                            objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = HttpClient.newHttpClient()
                    .send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("远程 Rerank 失败：HTTP {}", response.statusCode());
                return List.of();
            }
            JsonNode results = objectMapper.readTree(response.body()).path("results");
            List<KnowledgeDtos.HitView> ordered = new ArrayList<>();
            for (JsonNode item : results) {
                int index = item.path("index").asInt(-1);
                if (index >= 0 && index < hits.size()) {
                    ordered.add(hits.get(index));
                }
            }
            return ordered;
        } catch (Exception e) {
            log.warn("远程 Rerank 异常，回退启发式：{}", e.getMessage());
            return List.of();
        }
    }

    /** 内部评分载体：保留原始片段与重排分 */
    private record Scored(KnowledgeDtos.HitView hit, double score) {
    }
}

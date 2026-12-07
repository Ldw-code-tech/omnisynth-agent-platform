package com.omnisynth.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.SecretResolver;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 文本向量化客户端（P2-B 增强）。
 *
 * <p>统一封装 Embedding 调用：</p>
 * <ul>
 *   <li>真实模式：调用 LiteLLM 的 OpenAI 兼容接口 {@code /v1/embeddings}，
 *       一次请求可提交多条文本，减少网络往返；</li>
 *   <li>演示模式：未配置密钥或显式 mock 时，使用确定性哈希向量。
 *       同一文本永远得到同一向量，且共享词元的文本余弦相似度更高，
 *       足以在没有模型服务时验证「向量召回 + 余弦排序」链路；</li>
 *   <li>降级：真实调用失败自动回退哈希向量，保证入库与检索不中断。</li>
 * </ul>
 *
 * <p>向量以 JSON 数组文本存入切片，检索时在内存中计算余弦相似度；
 * 数据量增大后可平滑替换为 Milvus / pgvector，不影响业务层。</p>
 */
@Component
public class EmbeddingClient {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingClient.class);
    /** 单条文本截断长度：避免超长文档片段超出 Embedding 模型上下文 */
    private static final int MAX_CHARS = 2000;

    private final OmniProperties properties;
    private final SecretResolver secretResolver;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    /** 哈希向量维度：来自配置，限制在 16 ~ 1024，防止异常配置放大内存 */
    private final int dimension;

    public EmbeddingClient(OmniProperties properties, SecretResolver secretResolver, ObjectMapper objectMapper) {
        this.properties = properties;
        this.secretResolver = secretResolver;
        this.objectMapper = objectMapper;
        this.dimension = Math.min(1024, Math.max(16, properties.getKnowledge().getEmbeddingDim()));
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(1000, properties.getLlm().getTimeoutMs())))
                .build();
    }

    /** 当前是否使用演示模式的本地哈希向量 */
    public boolean isMock() {
        String mode = properties.getLlm().getMode();
        if ("mock".equalsIgnoreCase(mode)) {
            return true;
        }
        if ("live".equalsIgnoreCase(mode)) {
            return false;
        }
        // auto：地址为空 / mock:// 或缺少密钥时自动降级
        String baseUrl = properties.getLlm().getBaseUrl();
        if (baseUrl == null || baseUrl.isBlank() || baseUrl.startsWith("mock://")) {
            return true;
        }
        return secretResolver.resolve(properties.getLlm().getApiKeyRef()).isBlank();
    }

    /** 批量向量化：保持输入顺序，异常时整体回退哈希向量 */
    public List<double[]> embedAll(List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return List.of();
        }
        if (isMock()) {
            List<double[]> vectors = new ArrayList<>(texts.size());
            for (String text : texts) {
                vectors.add(hashEmbedding(text));
            }
            return vectors;
        }
        try {
            return liveEmbedAll(texts);
        } catch (Exception e) {
            log.warn("Embedding 调用失败，降级为本地哈希向量：{}", e.getMessage());
            List<double[]> vectors = new ArrayList<>(texts.size());
            for (String text : texts) {
                vectors.add(hashEmbedding(text));
            }
            return vectors;
        }
    }

    /** 单条向量化 */
    public double[] embed(String text) {
        List<double[]> vectors = embedAll(List.of(text == null ? "" : text));
        return vectors.get(0);
    }

    /* ============================================================
     * 真实 Embedding 调用
     * ============================================================ */

    private List<double[]> liveEmbedAll(List<String> texts) throws Exception {
        String key = secretResolver.resolve(properties.getLlm().getApiKeyRef());
        if (key.isBlank()) {
            throw new IllegalStateException("未配置 Embedding 密钥");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", properties.getKnowledge().getEmbeddingModel());
        body.put("input", texts.stream().map(this::truncate).toList());

        HttpRequest request = HttpRequest.newBuilder(
                        URI.create(joinUrl(properties.getLlm().getBaseUrl(), "/v1/embeddings")))
                .timeout(Duration.ofMillis(Math.max(1000, properties.getLlm().getTimeoutMs())))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + key)
                .POST(HttpRequest.BodyPublishers.ofString(
                        objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = httpClient.send(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("Embedding 返回 HTTP " + response.statusCode());
        }
        JsonNode data = objectMapper.readTree(response.body()).path("data");
        if (!data.isArray() || data.size() != texts.size()) {
            throw new IllegalStateException("Embedding 返回条数与输入不一致");
        }
        List<double[]> vectors = new ArrayList<>(texts.size());
        for (JsonNode item : data) {
            JsonNode embedding = item.path("embedding");
            double[] vector = new double[embedding.size()];
            for (int i = 0; i < embedding.size(); i++) {
                vector[i] = embedding.get(i).asDouble();
            }
            vectors.add(vector);
        }
        return vectors;
    }

    /* ============================================================
     * 演示模式：确定性哈希向量
     * ============================================================ */

    /**
     * 哈希向量：把分词结果散列到固定维度并做 L2 归一化。
     *
     * <p>同一词元落到同一维度，因此共享词元的文本余弦相似度更高；
     * 与真实 Embedding 相比语义能力有限，但足以演示向量检索与排序链路。</p>
     */
    private double[] hashEmbedding(String text) {
        double[] vector = new double[dimension];
        List<String> tokens = KeywordRetriever.tokenize(text == null ? "" : text);
        if (tokens.isEmpty()) {
            // 空文本也返回单位向量，避免除零与空向量进入余弦计算
            vector[0] = 1.0;
            return vector;
        }
        for (String token : tokens) {
            int hash = token.hashCode();
            int first = Math.floorMod(hash, dimension);
            vector[first] += 1.0;
            // 第二个散列位置赋予较低权重，降低单哈希碰撞带来的偏差
            int second = Math.floorMod(hash * 31 + 17, dimension);
            vector[second] += 0.5;
        }
        normalize(vector);
        return vector;
    }

    private void normalize(double[] vector) {
        double norm = 0;
        for (double value : vector) {
            norm += value * value;
        }
        norm = Math.sqrt(norm);
        if (norm == 0) {
            vector[0] = 1.0;
            return;
        }
        for (int i = 0; i < vector.length; i++) {
            vector[i] /= norm;
        }
    }

    /* ============================================================
     * 序列化辅助
     * ============================================================ */

    /** 向量转 JSON 数组文本；序列化失败返回空串，等价于未向量化 */
    public String toJson(double[] vector) {
        try {
            return objectMapper.writeValueAsString(vector);
        } catch (Exception e) {
            log.warn("向量序列化失败：{}", e.getMessage());
            return "";
        }
    }

    /** JSON 数组文本转向量；为空或格式异常返回 null，调用方跳过该切片 */
    public double[] fromJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(json);
            if (!node.isArray() || node.isEmpty()) {
                return null;
            }
            double[] vector = new double[node.size()];
            for (int i = 0; i < node.size(); i++) {
                vector[i] = node.get(i).asDouble();
            }
            return vector;
        } catch (Exception e) {
            return null;
        }
    }

    private String truncate(String text) {
        String value = text == null ? "" : text.trim();
        return value.length() <= MAX_CHARS ? value : value.substring(0, MAX_CHARS);
    }

    private String joinUrl(String base, String path) {
        String normalized = base == null ? "" : base.trim();
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized + path;
    }
}

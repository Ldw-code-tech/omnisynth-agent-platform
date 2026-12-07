package com.omnisynth.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.BizException;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * LiteLLM 客户端（P2-D）。
 *
 * <p>统一对接 LiteLLM Proxy 的 OpenAI 兼容接口 {@code /v1/chat/completions}。
 * 设计要点：</p>
 * <ul>
 *   <li>演示模式：未配置真实密钥、地址为 mock 或显式 mock 时返回可预期响应，
 *       保证没有 LiteLLM 环境也能跑通工作流；</li>
 *   <li>真实模式：从 {@code apiKeyRef} 解析密钥，超时、HTTP 错误与返回结构异常
 *       统一转换为业务异常，由路由层决定是否切换备用模型；</li>
 *   <li>Token 统计：优先使用上游 usage，缺失时按字符数 / 4 估算。</li>
 * </ul>
 */
@Component
public class LiteLlmClient {

    private static final Logger log = LoggerFactory.getLogger(LiteLlmClient.class);

    private final OmniProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public LiteLlmClient(OmniProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(1000, properties.getLlm().getTimeoutMs())))
                .build();
    }

    /** 当前是否使用演示模式 */
    public boolean isMock() {
        String mode = properties.getLlm().getMode();
        if ("mock".equalsIgnoreCase(mode)) {
            return true;
        }
        if ("live".equalsIgnoreCase(mode)) {
            return false;
        }
        // auto：地址为空 / mock:// 或缺少密钥时自动降级为演示，避免启动即报错
        String baseUrl = properties.getLlm().getBaseUrl();
        if (baseUrl == null || baseUrl.isBlank() || baseUrl.startsWith("mock://")) {
            return true;
        }
        return resolveApiKey().isBlank();
    }

    /** 运行模式文案，供前端与审计展示 */
    public String modeLabel() {
        return isMock() ? "mock" : "live";
    }

    /** LiteLLM Proxy 地址 */
    public String baseUrl() {
        return properties.getLlm().getBaseUrl();
    }

    /**
     * 发起一次聊天调用。
     *
     * @param model       模型台账（提供 modelId 与展示名）
     * @param messages    已拼装好的消息列表（含知识库上下文）
     * @param temperature 温度，空则使用默认值
     * @param maxTokens   最大输出 tokens，空则使用默认值
     */
    public LlmCompletion chat(LlmModelEntity model, List<ModelDtos.ChatMessage> messages,
                              Double temperature, Integer maxTokens) {
        if (isMock()) {
            return mockCompletion(model, messages);
        }
        return liveCompletion(model, messages, temperature, maxTokens);
    }

    /** 连通性检查：演示模式直接通过；真实模式请求 /v1/models */
    public boolean ping() {
        if (isMock()) {
            return true;
        }
        try {
            String key = resolveApiKey();
            if (key.isBlank()) {
                return false;
            }
            HttpRequest request = HttpRequest.newBuilder(URI.create(joinUrl(baseUrl(), "/v1/models")))
                    .timeout(Duration.ofMillis(Math.max(1000, properties.getLlm().getTimeoutMs())))
                    .header("Authorization", "Bearer " + key)
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return response.statusCode() >= 200 && response.statusCode() < 300;
        } catch (Exception e) {
            log.warn("LiteLLM 连通性检查失败：{}", e.getMessage());
            return false;
        }
    }

    /* ============================================================
     * 真实调用
     * ============================================================ */

    private LlmCompletion liveCompletion(LlmModelEntity model, List<ModelDtos.ChatMessage> messages,
                                         Double temperature, Integer maxTokens) {
        String key = resolveApiKey();
        if (key.isBlank()) {
            throw new BizException(500, "未配置 LiteLLM 密钥，请设置环境变量后重试");
        }
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", modelRef(model));
            body.put("messages", messages.stream()
                    .map(item -> Map.of("role", item.role(), "content", item.content()))
                    .toList());
            body.put("temperature", temperature == null ? properties.getLlm().getTemperature() : temperature);
            body.put("max_tokens", maxTokens == null ? properties.getLlm().getMaxTokens() : maxTokens);
            body.put("stream", false);

            long start = System.currentTimeMillis();
            HttpRequest request = HttpRequest.newBuilder(URI.create(joinUrl(baseUrl(), "/v1/chat/completions")))
                    .timeout(Duration.ofMillis(Math.max(1000, properties.getLlm().getTimeoutMs())))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + key)
                    .POST(HttpRequest.BodyPublishers.ofString(
                            objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            long latency = System.currentTimeMillis() - start;

            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new BizException(502, "LiteLLM 返回 HTTP " + response.statusCode());
            }
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode choices = root.path("choices");
            if (!choices.isArray() || choices.isEmpty()) {
                throw new BizException(502, "LiteLLM 返回缺少 choices");
            }
            String content = choices.get(0).path("message").path("content").asText("");
            JsonNode usage = root.path("usage");
            int promptTokens = usage.path("prompt_tokens").asInt(0);
            int completionTokens = usage.path("completion_tokens").asInt(0);
            if (promptTokens <= 0) {
                promptTokens = estimateTokens(messages.stream()
                        .map(ModelDtos.ChatMessage::content).reduce("", (a, b) -> a + b));
            }
            if (completionTokens <= 0) {
                completionTokens = estimateTokens(content);
            }
            return new LlmCompletion(content, promptTokens, completionTokens, latency);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(502, "LiteLLM 调用异常：" + e.getMessage());
        }
    }

    /* ============================================================
     * 演示模式
     * ============================================================ */

    /** 演示响应：保留真实消息结构，并明确标注当前处于 mock 模式 */
    private LlmCompletion mockCompletion(LlmModelEntity model, List<ModelDtos.ChatMessage> messages) {
        int delay = Math.max(0, properties.getLlm().getMockLatencyMs())
                + ThreadLocalRandom.current().nextInt(40, 120);
        try {
            Thread.sleep(delay);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        String userText = messages.stream()
                .filter(item -> "user".equals(item.role()))
                .map(ModelDtos.ChatMessage::content)
                .reduce((a, b) -> b)
                .orElse("");
        boolean withKnowledge = messages.stream()
                .anyMatch(item -> item.content() != null && item.content().contains("参考资料"));
        String content = "【LiteLLM 演示】模型 " + model.getName()
                + (withKnowledge ? " 已结合企业知识库检索片段" : "")
                + "，针对「" + summarize(userText, 60) + "」生成回答："
                + "建议按制度要求先确认责任人、时限与留痕方式，再推进执行。"
                + "当前为 mock 模式，配置 OMNI_LLM_MODE=live 与 LITELLM_API_KEY 后将调用真实模型。";
        int promptTokens = estimateTokens(messages.stream()
                .map(ModelDtos.ChatMessage::content).reduce("", (a, b) -> a + b));
        int completionTokens = estimateTokens(content);
        return new LlmCompletion(content, promptTokens, completionTokens, delay);
    }

    /* ============================================================
     * 内部工具
     * ============================================================ */

    /** 解析密钥引用：env:VAR / prop:key；未加前缀时视为直接值（仅开发调试） */
    private String resolveApiKey() {
        String ref = properties.getLlm().getApiKeyRef();
        if (ref == null || ref.isBlank()) {
            return "";
        }
        String value = ref.trim();
        if (value.startsWith("env:")) {
            String env = System.getenv(value.substring(4));
            return env == null ? "" : env;
        }
        if (value.startsWith("prop:")) {
            String prop = System.getProperty(value.substring(5));
            return prop == null ? "" : prop;
        }
        return value;
    }

    /** 模型别名：优先 modelId，缺失时回退展示名 */
    private String modelRef(LlmModelEntity model) {
        return model.getModelId() == null || model.getModelId().isBlank()
                ? model.getName() : model.getModelId();
    }

    private String joinUrl(String base, String path) {
        String normalized = base == null ? "" : base.trim();
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized + path;
    }

    /** 粗略 Token 估算：中文与英文统一按 4 字符 ≈ 1 token */
    private int estimateTokens(String text) {
        if (text == null || text.isBlank()) {
            return 1;
        }
        return Math.max(1, (text.length() + 3) / 4);
    }

    private String summarize(String text, int limit) {
        if (text == null) {
            return "";
        }
        String normalized = text.replaceAll("\\s+", " ").trim();
        return normalized.length() <= limit ? normalized : normalized.substring(0, limit) + "…";
    }

    /** 单次完成的内部结果载体 */
    public record LlmCompletion(String content, int promptTokens, int completionTokens, long latencyMs) {
    }
}

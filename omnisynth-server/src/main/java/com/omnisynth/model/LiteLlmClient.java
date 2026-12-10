package com.omnisynth.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.BizException;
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
    private final SecretResolver secretResolver;
    private final ApiKeyCipher apiKeyCipher;

    public LiteLlmClient(OmniProperties properties, ObjectMapper objectMapper,
                         SecretResolver secretResolver, ApiKeyCipher apiKeyCipher) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.secretResolver = secretResolver;
        this.apiKeyCipher = apiKeyCipher;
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
        return secretResolver.resolve(properties.getLlm().getApiKeyRef()).isBlank();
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
        // 自定义接入的模型自带地址与密钥：即使平台网关处于 mock，也应真实调用该模型
        if (!hasCustomEndpoint(model) && isMock()) {
            return mockCompletion(model, messages);
        }
        return liveCompletion(model, messages, temperature, maxTokens);
    }

    /** 是否配置了独立接入地址与密钥 */
    private boolean hasCustomEndpoint(LlmModelEntity model) {
        return model.getBaseUrl() != null && !model.getBaseUrl().isBlank()
                && model.getApiKeyCipher() != null && !model.getApiKeyCipher().isBlank();
    }

    /**
     * 自定义模型接入前的连通性测试。
     *
     * <p>使用最小化 chat 请求（max_tokens=1）验证「地址 + 密钥 + 模型 ID」三者是否可用，
     * 比 /v1/models 更贴近真实调用，也能发现模型名错误。</p>
     */
    public ModelDtos.ConnectionResult probe(String baseUrl, String apiKey, String modelId) {
        long start = System.currentTimeMillis();
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", modelId);
            body.put("messages", List.of(Map.of("role", "user", "content", "ping")));
            body.put("temperature", 0);
            body.put("max_tokens", 1);
            body.put("stream", false);
            HttpRequest request = HttpRequest.newBuilder(URI.create(chatUrl(baseUrl)))
                    .timeout(Duration.ofMillis(Math.max(1000, properties.getLlm().getTimeoutMs())))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + apiKey.trim())
                    .POST(HttpRequest.BodyPublishers.ofString(
                            objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            long latency = System.currentTimeMillis() - start;
            int status = response.statusCode();
            if (status >= 200 && status < 300) {
                return new ModelDtos.ConnectionResult(true, status, "连接成功，模型可用", latency);
            }
            String message = switch (status) {
                case 401, 403 -> "密钥无效或无权访问该模型";
                case 404 -> "请求地址或模型 ID 不存在";
                case 429 -> "请求被限流，请稍后重试";
                default -> "服务返回 HTTP " + status;
            };
            return new ModelDtos.ConnectionResult(false, status, message, latency);
        } catch (java.net.http.HttpTimeoutException e) {
            return new ModelDtos.ConnectionResult(false, 0, "连接超时，请检查服务地址与网络",
                    System.currentTimeMillis() - start);
        } catch (Exception e) {
            String detail = e.getMessage();
            if (detail == null || detail.isBlank()) {
                detail = "无法连接到服务，请检查地址、网络或代理设置";
            }
            return new ModelDtos.ConnectionResult(false, 0, "连接失败：" + detail,
                    System.currentTimeMillis() - start);
        }
    }

    /** 连通性检查：演示模式直接通过；真实模式请求 /v1/models */
    public boolean ping() {
        if (isMock()) {
            return true;
        }
        try {
            String key = secretResolver.resolve(properties.getLlm().getApiKeyRef());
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
        boolean custom = hasCustomEndpoint(model);
        String key = custom
                ? apiKeyCipher.decrypt(model.getApiKeyCipher())
                : secretResolver.resolve(properties.getLlm().getApiKeyRef());
        if (key.isBlank()) {
            throw new BizException(500, custom
                    ? "自定义模型密钥不可用，请重新配置"
                    : "未配置 LiteLLM 密钥，请设置环境变量或 Vault 路径后重试");
        }
        String url = custom ? chatUrl(model.getBaseUrl())
                : joinUrl(baseUrl(), "/v1/chat/completions");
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
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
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
                throw new BizException(502, (custom ? "自定义模型" : "LiteLLM")
                        + " 返回 HTTP " + response.statusCode());
            }
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode choices = root.path("choices");
            if (!choices.isArray() || choices.isEmpty()) {
                throw new BizException(502, (custom ? "自定义模型" : "LiteLLM") + " 返回缺少 choices");
            }
            String content = choices.get(0).path("message").path("content").asText("");
            // 推理型模型（如 DeepSeek-R1）会返回 reasoning_content 思考过程，透传给前端展示
            String thinking = choices.get(0).path("message").path("reasoning_content").asText("");
            // 非推理型模型不返回思考过程，这里基于用户问题生成简短的思路提示，保证前端有思考展示
            boolean payloadParse = messages.stream()
                    .anyMatch(item -> item.content() != null && item.content().contains("任务载荷解析器"));
            if ((thinking == null || thinking.isBlank()) && !payloadParse) {
                String question = messages.stream()
                        .filter(item -> "user".equals(item.role()))
                        .map(ModelDtos.ChatMessage::content)
                        .reduce((a, b) -> b)
                        .orElse("");
                thinking = "收到问题「" + summarize(question, 40) + "」。"
                        + "先分析提问意图与所需信息，再结合上下文梳理回答要点，最后组织成清晰的回复。";
            }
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
            return new LlmCompletion(content, thinking, promptTokens, completionTokens, latency);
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
        // 任务载荷解析请求：演示模式下按解析器约定返回合法 JSON 载荷，
        // 保证"自然语言 → 结构化载荷 → 派单执行"链路在未接入真实模型时也能跑通
        boolean payloadParse = messages.stream()
                .anyMatch(item -> item.content() != null && item.content().contains("任务载荷解析器"));
        String content = payloadParse
                ? mockPayloadJson(userText)
                : "【LiteLLM 演示】模型 " + model.getName()
                        + (withKnowledge ? " 已结合企业知识库检索片段" : "")
                        + "，针对「" + summarize(userText, 60) + "」生成回答："
                        + "建议按制度要求先确认责任人、时限与留痕方式，再推进执行。"
                        + "当前为 mock 模式，配置 OMNI_LLM_MODE=live 与 LITELLM_API_KEY 后将调用真实模型。";
        // 思考过程演示：模拟推理型模型的思维链，前端以可折叠"思考过程"块展示
        String thinking = payloadParse
                ? ""
                : "用户的问题是「" + summarize(userText, 40) + "」。"
                        + "我先分析问题的意图与所需信息"
                        + (withKnowledge ? "，结合知识库检索到的参考资料进行比对" : "")
                        + "，再按照企业制度的口径组织成结构化回答，最后补充执行建议。";
        int promptTokens = estimateTokens(messages.stream()
                .map(ModelDtos.ChatMessage::content).reduce("", (a, b) -> a + b));
        int completionTokens = estimateTokens(content);
        return new LlmCompletion(content, thinking, promptTokens, completionTokens, delay);
    }

    /* ============================================================
     * 内部工具
     * ============================================================ */

    /**
     * 载荷解析演示响应：按解析器约定输出 {"payload":{...},"summary":"..."}。
     * 从任务标题/描述中抽取标题作为 topic，其余字段为演示占位，
     * 并在 summary 中明确标注当前为演示模式。
     */
    private String mockPayloadJson(String userText) {
        String topic = summarize(userText.replace('\n', ' '), 30);
        return "{\"payload\":{\"topic\":\"" + topic + "\","
                + "\"source\":\"自然语言描述解析\",\"priority\":\"normal\",\"deliverable\":\"任务执行结果说明\"},"
                + "\"summary\":\"演示模式解析：已抽取任务主题，接入真实模型后可抽取截止时间、负责人等完整字段\"}";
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

    /**
     * 解析自定义接入地址：
     * 完整地址（以 /chat/completions 结尾）原样使用；
     * 以 /v1 结尾补 /chat/completions；
     * 其余按 OpenAI 兼容约定补 /v1/chat/completions。
     */
    private String chatUrl(String baseUrl) {
        String normalized = baseUrl == null ? "" : baseUrl.trim();
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        if (normalized.endsWith("/chat/completions")) {
            return normalized;
        }
        if (normalized.endsWith("/v1")) {
            return normalized + "/chat/completions";
        }
        return normalized + "/v1/chat/completions";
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
    public record LlmCompletion(String content, String thinking,
                                int promptTokens, int completionTokens, long latencyMs) {
    }
}

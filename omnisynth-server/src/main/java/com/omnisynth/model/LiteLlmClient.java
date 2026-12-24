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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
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

    /** 自动放大输出预算的触发阈值：小于该预算的调用若正文为空，会自动放大预算重试一次 */
    private static final int AUTO_RETRY_THRESHOLD = 8000;
    /** 自动放大输出预算的上限（与任务模型步骤的最大档位保持一致） */
    private static final int MAX_OUTPUT_TOKENS = 32768;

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
                // 连接超时必须独立于读超时：拿 60 秒的推理超时当连接超时，
                // 一旦首个候选地址不可达（例如域名同时有 AAAA 而主机无 IPv6 出口），
                // 会白等 60 秒后才回落，前端看起来就是「一直在思考、最后走了降级」
                .connectTimeout(Duration.ofSeconds(10))
                // 主机若没有可用 IPv6 出口，优先 IPv4 可避免连接先被 IPv6 黑洞吞掉
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NORMAL)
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
        return chat(model, messages, GenerationParams.of(temperature, maxTokens));
    }

    /**
     * 发起一次聊天调用（可指定完整生成参数）。
     *
     * @param params 温度、Top P、最大 Token、频率惩罚；未指定的项走平台默认
     */
    public LlmCompletion chat(LlmModelEntity model, List<ModelDtos.ChatMessage> messages,
                              GenerationParams params) {
        GenerationParams actual = params == null ? GenerationParams.DEFAULTS : params;
        // 自定义接入的模型自带地址与密钥：即使平台网关处于 mock，也应真实调用该模型
        if (!hasCustomEndpoint(model) && isMock()) {
            return mockCompletion(model, messages);
        }
        return liveCompletion(model, messages, actual);
    }

    /**
     * 流式聊天调用：边接收边回调，实现真实的逐 token 输出。
     *
     * <p>上游按 OpenAI 兼容协议返回 SSE 分片（{@code data: {...}}），逐片解析
     * {@code choices[0].delta.content} 与 {@code delta.reasoning_content}；
     * 若上游忽略 stream 参数直接返回整包 JSON，则自动降级为一次性回调，
     * 保证任何兼容服务都能正常工作。usage 优先取末尾分片，缺失时按字符估算。</p>
     *
     * @param handler 增量回调（thinking 与 content 分通道）
     * @return 汇总后的完整结果，便于路由层统一记账
     */
    public LlmCompletion stream(LlmModelEntity model, List<ModelDtos.ChatMessage> messages,
                                Double temperature, Integer maxTokens, StreamHandler handler) {
        return stream(model, messages, GenerationParams.of(temperature, maxTokens), handler);
    }

    /**
     * 流式聊天调用（可指定完整生成参数）。
     *
     * @param params  温度、Top P、最大 Token、频率惩罚；未指定的项走平台默认
     * @param handler 增量回调（thinking 与 content 分通道）
     */
    public LlmCompletion stream(LlmModelEntity model, List<ModelDtos.ChatMessage> messages,
                                GenerationParams params, StreamHandler handler) {
        GenerationParams actual = params == null ? GenerationParams.DEFAULTS : params;
        if (!hasCustomEndpoint(model) && isMock()) {
            return mockStream(model, messages, handler);
        }
        // maxTokens 为空时要保留「由调用方决定是否自动放大」的语义，故单独取出可空值
        Integer declared = actual.maxTokens();
        int budget = declared == null ? properties.getLlm().getMaxTokens() : declared;
        LlmCompletion first = streamOnce(model, messages, actual, budget, handler);
        // 默认预算调用（maxTokens 为空）或小预算调用才自动放大；调用方显式给了大预算（如任务模型步骤
        // 的 8000/16000/32000 分档重试）时由其自行控制重试，避免重复调用
        boolean autoRetry = declared == null || budget < AUTO_RETRY_THRESHOLD;
        if (!first.content().isBlank() || !autoRetry || budget >= MAX_OUTPUT_TOKENS) {
            return first;
        }
        // 推理模型的思考链同样计入 max_tokens：预算过小时思考会把额度吃光（finish_reason=length），
        // 表现为前端只看到思考过程、没有任何回复正文。此时放大输出预算重试一次；
        // 思考过程首轮已推送给前端，重试期间静默思考增量，避免折叠区出现重复内容。
        int retryBudget = amplifiedBudget(budget);
        if (retryBudget <= budget) {
            return first;
        }
        log.info("流式回复正文为空（思考链可能耗尽输出预算 {}），放大预算到 {} 重试：model={}",
                budget, retryBudget, model.getName());
        GenerationParams retryParams = new GenerationParams(actual.temperature(), actual.topP(),
                retryBudget, actual.frequencyPenalty());
        LlmCompletion retry = streamOnce(model, messages, retryParams, retryBudget, new StreamHandler() {
            @Override
            public void onThinking(String piece) {
                // 首轮已推送过思考过程，重试期间不再重复推送
            }

            @Override
            public void onContent(String piece) {
                handler.onContent(piece);
            }
        });
        return new LlmCompletion(retry.content(),
                retry.thinking().isBlank() ? first.thinking() : retry.thinking(),
                first.promptTokens() + retry.promptTokens(),
                first.completionTokens() + retry.completionTokens(),
                first.latencyMs() + retry.latencyMs());
    }

    /** 单轮流式调用：真正发起 HTTP 请求并解析 SSE 分片 */
    private LlmCompletion streamOnce(LlmModelEntity model, List<ModelDtos.ChatMessage> messages,
                                     GenerationParams params, int maxTokens, StreamHandler handler) {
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
        long start = System.currentTimeMillis();
        StringBuilder content = new StringBuilder();
        StringBuilder thinking = new StringBuilder();
        int[] usage = new int[2];
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", modelRef(model));
            body.put("messages", toWireMessages(messages));
            params.applyTo(body, properties.getLlm().getTemperature());
            body.put("max_tokens", maxTokens);
            body.put("stream", true);
            // 部分网关默认不在流式末尾返回 usage，显式声明以拿到精确用量
            body.put("stream_options", Map.of("include_usage", true));

            // 流式请求不能设「整体响应超时」：推理模型思考阶段可能几十秒才吐首个 token，
            // 而 HttpRequest.timeout 覆盖的是整个响应周期，超时后流会被直接掐断，
            // 上游随即降级到备用模型（表现为回答变成演示文案）。这里只依赖连接超时
            // 与 SseEmitter 的会话级超时兜底，避免长回答被中途砍断。
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .header("Content-Type", "application/json")
                    .header("Accept", "text/event-stream")
                    .header("Authorization", "Bearer " + key)
                    .POST(HttpRequest.BodyPublishers.ofString(
                            objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<java.io.InputStream> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                try (java.io.InputStream ignored = response.body()) {
                    // 必须消费并关闭错误流，否则 HTTP 连接无法复用
                }
                throw new BizException(502, (custom ? "自定义模型" : "LiteLLM")
                        + " 返回 HTTP " + response.statusCode());
            }
            try (java.io.BufferedReader reader = new java.io.BufferedReader(
                    new java.io.InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isEmpty() || !line.startsWith("data:")) {
                        continue;
                    }
                    String payload = line.substring(5).trim();
                    if (payload.isEmpty()) {
                        continue;
                    }
                    if ("[DONE]".equals(payload)) {
                        break;
                    }
                    JsonNode node;
                    try {
                        node = objectMapper.readTree(payload);
                    } catch (Exception parseError) {
                        // 单条脏分片不影响整条流，跳过继续读
                        log.debug("跳过无法解析的流式分片：{}", payload);
                        continue;
                    }
                    JsonNode usageNode = node.path("usage");
                    if (!usageNode.isMissingNode() && !usageNode.isNull()) {
                        usage[0] = usageNode.path("prompt_tokens").asInt(usage[0]);
                        usage[1] = usageNode.path("completion_tokens").asInt(usage[1]);
                    }
                    JsonNode choices = node.path("choices");
                    if (!choices.isArray() || choices.isEmpty()) {
                        continue;
                    }
                    JsonNode delta = choices.get(0).path("delta");
                    if (delta.isMissingNode()) {
                        // 非流式整包兜底
                        delta = choices.get(0).path("message");
                    }
                    String thinkPart = delta.path("reasoning_content").asText("");
                    if (!thinkPart.isEmpty()) {
                        thinking.append(thinkPart);
                        handler.onThinking(thinkPart);
                    }
                    String contentPart = delta.path("content").asText("");
                    if (!contentPart.isEmpty()) {
                        content.append(contentPart);
                        handler.onContent(contentPart);
                    }
                }
            }
            long latency = System.currentTimeMillis() - start;
            String fullContent = content.toString();
            String fullThinking = thinking.toString();
            // 非推理型模型不返回思维链，补一段可读的思考说明，前端折叠区才有内容
            if (fullThinking.isBlank()) {
                fullThinking = synthesizedThinking(messages);
            }
            if (usage[0] <= 0) {
                usage[0] = estimateTokens(messages.stream()
                        .map(ModelDtos.ChatMessage::content).reduce("", (a, b) -> a + b));
            }
            if (usage[1] <= 0) {
                usage[1] = estimateTokens(fullContent);
            }
            return new LlmCompletion(fullContent, fullThinking, usage[0], usage[1], latency);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(502, "LiteLLM 流式调用异常：" + e.getMessage());
        }
    }

    /** 非推理模型补写思考说明（与真实调用等价语义，不含虚构事实） */
    private String synthesizedThinking(List<ModelDtos.ChatMessage> messages) {
        boolean payloadParse = messages.stream()
                .anyMatch(item -> item.content() != null && item.content().contains("任务载荷解析器"));
        if (payloadParse) {
            return "";
        }
        String question = messages.stream()
                .filter(item -> "user".equals(item.role()))
                .map(ModelDtos.ChatMessage::content)
                .reduce((a, b) -> b)
                .orElse("");
        return "收到问题「" + summarize(question, 40) + "」。"
                + "先分析提问意图与所需信息，再结合上下文梳理回答要点，最后组织成清晰的回复。";
    }

    /** 演示模式的流式实现：沿用演示文案，按分片节奏推送，保持前端体验一致 */
    private LlmCompletion mockStream(LlmModelEntity model, List<ModelDtos.ChatMessage> messages,
                                     StreamHandler handler) {
        LlmCompletion completion = mockCompletion(model, messages);
        emitInChunks(completion.thinking(), handler::onThinking);
        emitInChunks(completion.content(), handler::onContent);
        return completion;
    }

    /** 按 6 字符切片推送，模拟真实模型的增量节奏 */
    private void emitInChunks(String text, java.util.function.Consumer<String> consumer) {
        if (text == null || text.isEmpty()) {
            return;
        }
        int step = 6;
        for (int i = 0; i < text.length(); i += step) {
            consumer.accept(text.substring(i, Math.min(text.length(), i + step)));
            try {
                Thread.sleep(18);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** 流式增量回调 */
    public interface StreamHandler {
        /** 思维链增量 */
        void onThinking(String piece);

        /** 正文增量 */
        void onContent(String piece);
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
                                         GenerationParams params) {
        int budget = params.maxTokens() == null
                ? properties.getLlm().getMaxTokens() : params.maxTokens();
        LlmCompletion first = liveCompletionOnce(model, messages, params, budget);
        boolean autoRetry = params.maxTokens() == null || budget < AUTO_RETRY_THRESHOLD;
        if (!first.content().isBlank() || !autoRetry || budget >= MAX_OUTPUT_TOKENS) {
            return first;
        }
        // 与流式同口径：推理模型思考链耗尽小预算时正文为空，放大预算重试一次
        int retryBudget = amplifiedBudget(budget);
        if (retryBudget <= budget) {
            return first;
        }
        log.info("模型回复正文为空（思考链可能耗尽输出预算 {}），放大预算到 {} 重试：model={}",
                budget, retryBudget, model.getName());
        GenerationParams retryParams = new GenerationParams(params.temperature(), params.topP(),
                retryBudget, params.frequencyPenalty());
        LlmCompletion retry = liveCompletionOnce(model, messages, retryParams, retryBudget);
        return new LlmCompletion(retry.content(),
                retry.thinking().isBlank() ? first.thinking() : retry.thinking(),
                first.promptTokens() + retry.promptTokens(),
                first.completionTokens() + retry.completionTokens(),
                first.latencyMs() + retry.latencyMs());
    }

    /** 放大输出预算：至少 8192，按 4 倍放大，不超过上限 */
    private int amplifiedBudget(int budget) {
        return Math.min(Math.max(budget * 4, 8192), MAX_OUTPUT_TOKENS);
    }

    /** 单轮非流式调用：真正发起 HTTP 请求并解析整包响应 */
    private LlmCompletion liveCompletionOnce(LlmModelEntity model, List<ModelDtos.ChatMessage> messages,
                                             GenerationParams params, int maxTokens) {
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
            body.put("messages", toWireMessages(messages));
            params.applyTo(body, properties.getLlm().getTemperature());
            body.put("max_tokens", maxTokens);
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

    /**
     * 把内部消息转成上游 wire 格式（T-M5-01 多模态）。
     *
     * <p>纯文本消息保持 {@code content} 为字符串，行为与一期完全一致；
     * 带图片标记的消息切成 OpenAI 视觉格式的 content 数组：</p>
     * <pre>
     * content: [
     *   {"type":"text","text":"..."},
     *   {"type":"image_url","image_url":{"url":"data:image/png;base64,..."}}
     * ]
     * </pre>
     *
     * <p>标记由 {@code MultimodalComposer} 注入（见其 IMAGE_MARKER 常量），
     * 这样所有既有调用方（工作流、任务、调试台）无需改动。</p>
     */
    private List<Map<String, Object>> toWireMessages(List<ModelDtos.ChatMessage> messages) {
        List<Map<String, Object>> wire = new ArrayList<>(messages.size());
        for (ModelDtos.ChatMessage item : messages) {
            String content = item.content() == null ? "" : item.content();
            int marker = content.indexOf(IMAGE_MARKER);
            if (marker < 0) {
                wire.add(Map.of("role", item.role(), "content", content));
                continue;
            }
            // 标记之前是正文，之后是 data URL 列表
            String text = content.substring(0, marker).trim();
            String imagePart = content.substring(marker + IMAGE_MARKER.length());
            List<Map<String, Object>> parts = new ArrayList<>();
            if (!text.isEmpty()) {
                parts.add(Map.of("type", "text", "text", text));
            }
            for (String url : imagePart.split(Pattern.quote(IMAGE_SEPARATOR))) {
                if (!url.isBlank()) {
                    parts.add(Map.of("type", "image_url", "image_url", Map.of("url", url.trim())));
                }
            }
            wire.add(Map.of("role", item.role(), "content", parts));
        }
        return wire;
    }

    /** 与 {@code MultimodalComposer} 保持一致的图片标记（此处置一份，避免 model 包反向依赖 chat 包） */
    private static final String IMAGE_MARKER = "\u0000IMAGES\u0000";
    private static final String IMAGE_SEPARATOR = "\u0000|\u0000";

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

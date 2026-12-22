package com.omnisynth.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.BizException;
import com.omnisynth.model.ApiKeyCipher;
import com.omnisynth.secret.LocalSecretProvider;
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
 * 外部智能体调用客户端。
 *
 * <p>把会话消息转发给「链接接入 / API 接入」的第三方智能体，并把对方返回的文本
 * 转换成平台统一的结果结构。支持两种协议：</p>
 * <ul>
 *   <li>{@code OPENAI}：标准 {@code POST {base}/chat/completions}，取
 *       {@code choices[0].message.content}；</li>
 *   <li>{@code CUSTOM}：直接 POST 到配置的完整地址，请求体为
 *       {@code {"query":..., "messages":[...]}}，依次尝试
 *       {@code answer / content / reply / data.answer / output} 等常见字段。</li>
 * </ul>
 *
 * <p>密钥以 {@code aes:} 密文落库，调用时解密后按协议写入请求头；
 * 任何异常都转换成中文业务异常，由调用方决定如何回显。</p>
 */
@Component
public class ExternalAgentClient {

    private static final Logger log = LoggerFactory.getLogger(ExternalAgentClient.class);

    /** 外部智能体响应超时：比内部模型略宽，兼容第三方冷启动 */
    private static final Duration TIMEOUT = Duration.ofSeconds(120);
    /** CUSTOM 协议下按顺序探测的文本字段，覆盖常见对接形态 */
    private static final List<String> TEXT_FIELDS =
            List.of("answer", "content", "reply", "text", "output", "result", "message");

    private final ObjectMapper objectMapper;
    private final ApiKeyCipher cipher;
    private final HttpClient httpClient;

    public ExternalAgentClient(ObjectMapper objectMapper, ApiKeyCipher cipher) {
        this.objectMapper = objectMapper;
        this.cipher = cipher;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /** 转发结果：正文、耗时与上游原始响应（便于审计排查） */
    public record Forwarded(String content, long latencyMs, String raw) {
    }

    /** 判断该智能体是否需要走外部转发 */
    public static boolean isExternal(AgentEntity agent) {
        return agent != null && "LINK".equalsIgnoreCase(agent.getAccessMode());
    }

    /** 判断该智能体是否配置了 API 接入（含可调用的地址与协议） */
    public static boolean isApiAgent(AgentEntity agent) {
        return agent != null && "API".equalsIgnoreCase(agent.getAccessMode())
                && agent.getApiBaseUrl() != null && !agent.getApiBaseUrl().isBlank();
    }

    /**
     * 向外部智能体转发一轮提问。
     *
     * @param agent    已配置接入方式的智能体
     * @param question 本轮用户问题（已完成 @文件 注入与脱敏）
     * @param history  历史对话，按时间正序，元素为 {role, content}
     */
    public Forwarded forward(AgentEntity agent, String question, List<Map<String, String>> history) {
        String url = resolveUrl(agent);
        String body = buildBody(agent, question, history);
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(TIMEOUT)
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        applyHeaders(builder, agent);

        long start = System.currentTimeMillis();
        HttpResponse<String> response;
        try {
            response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw BizException.badRequest("外部智能体调用被中断：" + agent.getName());
        } catch (Exception e) {
            log.warn("外部智能体调用失败：{} · {}", agent.getName(), e.getMessage());
            throw BizException.badRequest("外部智能体调用失败：" + safeMessage(e));
        }
        long latency = System.currentTimeMillis() - start;

        String raw = response.body() == null ? "" : response.body();
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw BizException.badRequest("外部智能体返回 " + response.statusCode() + "："
                    + abbreviate(raw, 200));
        }
        String content = extractContent(agent, raw);
        if (content == null || content.isBlank()) {
            throw BizException.badRequest("外部智能体未返回可识别的回复内容，请核对接入协议与返回结构");
        }
        return new Forwarded(content, latency, abbreviate(raw, 2000));
    }

    /* ============================================================
     * 请求构造
     * ============================================================ */

    private String resolveUrl(AgentEntity agent) {
        if ("API".equalsIgnoreCase(agent.getAccessMode())) {
            String base = agent.getApiBaseUrl() == null ? "" : agent.getApiBaseUrl().trim();
            if (base.isEmpty()) {
                throw BizException.badRequest("该智能体未配置 API 接入地址：" + agent.getName());
            }
            if ("OPENAI".equalsIgnoreCase(agent.getApiProtocol()) && !base.endsWith("/chat/completions")) {
                // 兼容只填到 /v1 的写法，也兼容已经填全路径的写法，避免重复拼接
                return (base.endsWith("/") ? base.substring(0, base.length() - 1) : base) + "/chat/completions";
            }
            return base;
        }
        // 链接接入：落地页即对端对话入口，按 POST 转发同一份消息体
        String link = agent.getExternalUrl() == null ? "" : agent.getExternalUrl().trim();
        if (link.isEmpty()) {
            throw BizException.badRequest("该智能体未配置链接接入地址：" + agent.getName());
        }
        return link;
    }

    private String buildBody(AgentEntity agent, String question, List<Map<String, String>> history) {
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            boolean openai = "API".equalsIgnoreCase(agent.getAccessMode())
                    && "OPENAI".equalsIgnoreCase(agent.getApiProtocol());
            if (openai) {
                List<Map<String, String>> messages = new ArrayList<>();
                if (history != null) {
                    messages.addAll(history);
                }
                // 调用方传入的历史已包含本轮提问（用户消息先落库再转发），避免重复追加
                boolean hasCurrent = !messages.isEmpty()
                        && messages.get(messages.size() - 1).get("content").equals(question);
                if (!hasCurrent) {
                    messages.add(Map.of("role", "user", "content", question));
                }
                payload.put("messages", messages);
                if (agent.getApiModel() != null && !agent.getApiModel().isBlank()) {
                    payload.put("model", agent.getApiModel().trim());
                }
                payload.put("stream", false);
            } else {
                payload.put("query", question);
                payload.put("agentId", agent.getId());
                payload.put("agentName", agent.getName());
                if (history != null && !history.isEmpty()) {
                    payload.put("messages", history);
                }
            }
            return objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            throw BizException.badRequest("构造外部智能体请求失败：" + safeMessage(e));
        }
    }

    /** 写入自定义请求头；API 接入时把解密后的密钥放进 Authorization */
    private void applyHeaders(HttpRequest.Builder builder, AgentEntity agent) {
        Map<String, String> headers = parseHeaders(agent.getApiHeadersJson());
        String secret = decryptKey(agent.getApiKeyRef());
        if (!secret.isEmpty()) {
            String headerName = "Authorization";
            String value = secret;
            // 允许对接方自定义鉴权头，例如 X-Api-Key
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                if ("Authorization".equalsIgnoreCase(entry.getKey())
                        || entry.getKey().toLowerCase().contains("key")) {
                    headerName = entry.getKey();
                    value = entry.getValue();
                    break;
                }
            }
            if ("Authorization".equalsIgnoreCase(headerName) && !value.startsWith("Bearer ")) {
                value = "Bearer " + value;
            }
            builder.header(headerName, value);
            headers.remove(headerName);
        }
        headers.forEach(builder::header);
    }

    private Map<String, String> parseHeaders(String json) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (json == null || json.isBlank()) {
            return headers;
        }
        try {
            JsonNode node = objectMapper.readTree(json);
            node.fields().forEachRemaining(e -> headers.put(e.getKey(), e.getValue().asText()));
        } catch (Exception e) {
            log.warn("外部智能体请求头解析失败，已忽略：{}", e.getMessage());
        }
        return headers;
    }

    /** 解密密钥密文；非密文或解密失败时返回空串，不影响无鉴权的对端 */
    private String decryptKey(String ref) {
        if (ref == null || ref.isBlank()) {
            return "";
        }
        String value = ref.trim();
        if (!value.startsWith(LocalSecretProvider.CIPHER_PREFIX)) {
            return value;
        }
        try {
            return cipher.decrypt(value.substring(LocalSecretProvider.CIPHER_PREFIX.length()));
        } catch (Exception e) {
            log.warn("外部智能体密钥解密失败：{}", e.getMessage());
            return "";
        }
    }

    /* ============================================================
     * 响应解析
     * ============================================================ */

    private String extractContent(AgentEntity agent, String raw) {
        JsonNode root;
        try {
            root = objectMapper.readTree(raw);
        } catch (Exception e) {
            // 对端直接返回纯文本时按原文使用
            return raw == null ? "" : raw.trim();
        }
        if ("API".equalsIgnoreCase(agent.getAccessMode())
                && "OPENAI".equalsIgnoreCase(agent.getApiProtocol())) {
            JsonNode choices = root.path("choices");
            if (choices.isArray() && !choices.isEmpty()) {
                JsonNode message = choices.get(0).path("message");
                String content = message.path("content").asText("");
                if (!content.isBlank()) {
                    return content;
                }
                // 兼容部分对端把结果放 text
                return choices.get(0).path("text").asText("");
            }
        }
        for (String field : TEXT_FIELDS) {
            JsonNode node = root.path(field);
            if (!node.isMissingNode() && node.isValueNode()) {
                String text = node.asText("");
                if (!text.isBlank()) {
                    return text;
                }
            }
        }
        // 常见包裹结构：data.answer / data.content
        JsonNode data = root.path("data");
        if (data.isObject()) {
            for (String field : TEXT_FIELDS) {
                JsonNode node = data.path(field);
                if (!node.isMissingNode() && node.isValueNode()) {
                    String text = node.asText("");
                    if (!text.isBlank()) {
                        return text;
                    }
                }
            }
        }
        return "";
    }

    private static String abbreviate(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max) + "...";
    }

    private static String safeMessage(Exception e) {
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }
}

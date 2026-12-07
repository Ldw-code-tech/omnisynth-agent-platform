package com.omnisynth.wecom;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.BizException;
import com.omnisynth.config.OmniProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 企业微信「应用 API」客户端。
 *
 * <p>使用企业 ID、应用 AgentId 与应用 Secret 换取 access_token，再调用消息与通讯录接口。
 * access_token 缓存在内存中，提前 {@code token-refresh-ahead-seconds} 秒刷新，
 * 避免临界过期导致的偶发失败。所有凭证来自环境变量，不落库、不回显。</p>
 */
@Component
public class WeComClient {

    private static final Logger log = LoggerFactory.getLogger(WeComClient.class);

    private final OmniProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    /** 缓存的 access_token 与其过期时间戳（毫秒） */
    private volatile String cachedToken;
    private volatile long tokenExpireAt;

    public WeComClient(OmniProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.getWecom().getTimeoutMs()))
                .build();
    }

    /** 是否已配置企业微信应用凭证 */
    public boolean isConfigured() {
        return properties.getWecom().isConfigured();
    }

    /**
     * 获取 access_token。
     *
     * <p>有效期内直接返回缓存；过期或首次调用时向企业微信换取。</p>
     */
    public String accessToken() {
        requireConfigured();
        long now = System.currentTimeMillis();
        if (cachedToken != null && now < tokenExpireAt) {
            return cachedToken;
        }
        synchronized (this) {
            if (cachedToken != null && System.currentTimeMillis() < tokenExpireAt) {
                return cachedToken;
            }
            String url = baseUrl() + "/cgi-bin/gettoken?corpid=" + encode(properties.getWecom().getCorpId())
                    + "&corpsecret=" + encode(properties.getWecom().getSecret());
            JsonNode node = getJson(url);
            int errcode = node.path("errcode").asInt(0);
            if (errcode != 0) {
                throw new BizException(502, "获取企业微信 access_token 失败："
                        + node.path("errmsg").asText("未知错误") + "（errcode=" + errcode + "）");
            }
            String token = node.path("access_token").asText("");
            if (token.isBlank()) {
                throw new BizException(502, "企业微信返回的 access_token 为空");
            }
            long expiresIn = node.path("expires_in").asLong(7200);
            long ahead = properties.getWecom().getTokenRefreshAheadSeconds();
            cachedToken = token;
            tokenExpireAt = System.currentTimeMillis() + Math.max(60, expiresIn - ahead) * 1000L;
            return token;
        }
    }

    /** 发送文本消息给成员（多个成员用 | 分隔） */
    public Map<String, Object> sendText(String toUser, String content) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("touser", requireText(toUser, "to_user"));
        body.put("msgtype", "text");
        body.put("agentid", properties.getWecom().getAgentId());
        body.put("text", Map.of("content", requireText(content, "content")));
        body.put("safe", 0);
        return sendMessage(body);
    }

    /** 发送 Markdown 消息（仅企业微信客户端可见） */
    public Map<String, Object> sendMarkdown(String toUser, String content) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("touser", requireText(toUser, "to_user"));
        body.put("msgtype", "markdown");
        body.put("agentid", properties.getWecom().getAgentId());
        body.put("markdown", Map.of("content", requireText(content, "content")));
        return sendMessage(body);
    }

    /** 查询成员基础信息 */
    public Map<String, Object> getUser(String userId) {
        String url = baseUrl() + "/cgi-bin/user/get?access_token=" + encode(accessToken())
                + "&userid=" + encode(requireText(userId, "user_id"));
        return normalize(getJson(url));
    }

    /** 查询部门列表 */
    public Map<String, Object> listDepartments() {
        String url = baseUrl() + "/cgi-bin/department/list?access_token=" + encode(accessToken());
        return normalize(getJson(url));
    }

    /** 发送消息并校验业务错误码 */
    private Map<String, Object> sendMessage(Map<String, Object> body) {
        requireConfigured();
        String url = baseUrl() + "/cgi-bin/message/send?access_token=" + encode(accessToken());
        JsonNode node = postJson(url, body);
        int errcode = node.path("errcode").asInt(0);
        if (errcode != 0) {
            throw new BizException(502, "企业微信消息发送失败："
                    + node.path("errmsg").asText("未知错误") + "（errcode=" + errcode + "）");
        }
        Map<String, Object> result = normalize(node);
        result.put("ok", true);
        return result;
    }

    /* ============================================================
     * HTTP 工具
     * ============================================================ */

    private JsonNode getJson(String url) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(properties.getWecom().getTimeoutMs()))
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 400) {
                throw new BizException(502, "企业微信接口 HTTP " + response.statusCode());
            }
            return objectMapper.readTree(response.body());
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.warn("企业微信 GET 请求失败：{}", e.getMessage());
            throw new BizException(502, "企业微信接口调用失败：" + e.getMessage());
        }
    }

    private JsonNode postJson(String url, Map<String, Object> body) {
        try {
            String payload = objectMapper.writeValueAsString(body);
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(properties.getWecom().getTimeoutMs()))
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 400) {
                throw new BizException(502, "企业微信接口 HTTP " + response.statusCode());
            }
            return objectMapper.readTree(response.body());
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.warn("企业微信 POST 请求失败：{}", e.getMessage());
            throw new BizException(502, "企业微信接口调用失败：" + e.getMessage());
        }
    }

    /** 把 JsonNode 转成可序列化的 Map，便于统一返回 */
    @SuppressWarnings("unchecked")
    private Map<String, Object> normalize(JsonNode node) {
        return objectMapper.convertValue(node, Map.class);
    }

    private String baseUrl() {
        String base = properties.getWecom().getBaseUrl();
        return base == null || base.isBlank() ? "https://qyapi.weixin.qq.com" : base.replaceAll("/+$", "");
    }

    private void requireConfigured() {
        if (!properties.getWecom().isConfigured()) {
            throw new BizException(503,
                    "企业微信应用未配置，请设置 OMNI_WECOM_CORP_ID / OMNI_WECOM_AGENT_ID / OMNI_WECOM_SECRET");
        }
    }

    private String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw BizException.badRequest("参数缺失：" + field);
        }
        return value.trim();
    }

    private String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }
}

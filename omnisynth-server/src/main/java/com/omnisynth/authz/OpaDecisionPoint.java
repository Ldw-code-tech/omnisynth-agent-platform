package com.omnisynth.authz;

import com.fasterxml.jackson.databind.JsonNode;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OPA 决策点实现（T-M16-10）。
 *
 * <p>把裁决输入以 {@code {"input": {...}}} 形式 POST 到
 * {@code omnisynth.opa.url}（默认值语义为
 * {@code http://opa:8181/v1/data/omnisynth/authz/allow}），解析
 * {@code result.allow}（布尔）或 {@code result}（布尔）。</p>
 *
 * <p>两种失败口径必须区分清楚：</p>
 * <ul>
 *   <li><b>未配置</b>：url 为空，返回 {@code unconfigured}，由路由切内置 RBAC；</li>
 *   <li><b>不可达/超时</b>：返回带 {@code degraded=true} 的结果，由路由按
 *       {@code opa.fail-open} 决定放行还是走内置 RBAC，并计数——不在这里静默放行。</li>
 * </ul>
 *
 * <p>Rego 基线随包提供：{@code resources/policies/authz.rego}。</p>
 */
@Component
public class OpaDecisionPoint implements AuthorizationDecisionPoint {

    private static final Logger log = LoggerFactory.getLogger(OpaDecisionPoint.class);

    static final String NAME = "opa";

    private final OmniProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public OpaDecisionPoint(OmniProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(50, properties.getOpa().getTimeoutMs())))
                .build();
    }

    @Override
    public String name() {
        return NAME;
    }

    /** 是否配置了远程策略引擎 */
    public boolean configured() {
        String url = properties.getOpa().getUrl();
        return url != null && !url.isBlank();
    }

    @Override
    public Decision decide(Request request) {
        if (!configured()) {
            return new Decision(false, "unconfigured", "未配置 OPA 地址", NAME, false, NAME);
        }
        long timeout = Math.max(50, properties.getOpa().getTimeoutMs());
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("input", request.toInput());
            HttpRequest httpRequest = HttpRequest.newBuilder(URI.create(properties.getOpa().getUrl()))
                    .timeout(Duration.ofMillis(timeout))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(
                            objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = httpClient.send(httpRequest,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return degraded("OPA 返回 HTTP " + response.statusCode());
            }
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode result = root.path("result");
            boolean allowed;
            String reason;
            if (result.isBoolean()) {
                // 常见写法：data.omnisynth.authz.allow 直接返回布尔
                allowed = result.asBoolean();
                reason = allowed ? "OPA 允许" : "OPA 拒绝";
            } else if (result.isObject()) {
                allowed = result.path("allow").asBoolean(result.path("allowed").asBoolean(false));
                reason = result.path("reason").asText(allowed ? "OPA 允许" : "OPA 拒绝");
            } else {
                return degraded("OPA 返回结构无法识别");
            }
            return new Decision(allowed, allowed ? "allow" : "deny", reason,
                    "omnisynth/authz", false, NAME);
        } catch (Exception e) {
            return degraded("OPA 不可用：" + (e.getMessage() == null
                    ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    /** 连通性探测：供设置页「策略引擎」行展示 */
    public boolean healthy() {
        if (!configured()) {
            return false;
        }
        try {
            String url = properties.getOpa().getUrl();
            int index = url.indexOf("/v1/data/");
            String base = index > 0 ? url.substring(0, index) : url;
            HttpRequest probe = HttpRequest.newBuilder(URI.create(base + "/health"))
                    .timeout(Duration.ofMillis(Math.max(100, properties.getOpa().getTimeoutMs())))
                    .GET()
                    .build();
            return httpClient.send(probe, HttpResponse.BodyHandlers.discarding()).statusCode() == 200;
        } catch (Exception e) {
            log.debug("OPA 健康探测失败：{}", e.getMessage());
            return false;
        }
    }

    private Decision degraded(String reason) {
        return new Decision(properties.getOpa().isFailOpen(), "deny", reason, "omnisynth/authz",
                true, NAME);
    }

    /** 内置 Rego 基线，供「查看策略」与部署时随包发放 */
    public List<String> baselinePolicyPaths() {
        return List.of("classpath:policies/authz.rego");
    }
}

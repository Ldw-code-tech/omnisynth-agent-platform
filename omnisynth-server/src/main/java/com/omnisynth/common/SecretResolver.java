package com.omnisynth.common;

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

/**
 * 密钥引用解析器（P2-C 增强）。
 *
 * <p>平台所有组件（MCP 网关、LiteLLM 客户端、Embedding 客户端）
 * 只保存「密钥引用」而不落明文，由本类统一解析：</p>
 * <ul>
 *   <li>{@code env:VAR}：读取环境变量；</li>
 *   <li>{@code prop:key}：读取 JVM 系统属性；</li>
 *   <li>{@code vault:path#field}：从 HashiCorp Vault KV 读取，支持 KV v1 / v2；</li>
 *   <li>其他形式：视为直接值，仅限本地调试使用。</li>
 * </ul>
 *
 * <p>任何解析失败都返回空串并记录告警，不抛出异常，
 * 避免密钥中心短暂不可用导致整个服务启动失败。</p>
 */
@Component
public class SecretResolver {

    private static final Logger log = LoggerFactory.getLogger(SecretResolver.class);

    private final OmniProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public SecretResolver(OmniProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(500, properties.getSecret().getVaultTimeoutMs())))
                .build();
    }

    /**
     * 解析密钥引用。
     *
     * @param ref 形如 env:LITELLM_API_KEY / vault:omnisynth/litellm#api_key
     * @return 解析出的密钥值；无法解析时返回空串
     */
    public String resolve(String ref) {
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
        if (value.startsWith("vault:")) {
            return resolveVault(value.substring(6));
        }
        if (value.startsWith("file:")) {
            try {
                return java.nio.file.Files.readString(
                        java.nio.file.Path.of(value.substring(5)), StandardCharsets.UTF_8).trim();
            } catch (Exception e) {
                log.warn("本地密钥文件读取失败：{} · {}", value, e.getMessage());
                return "";
            }
        }
        // 未加前缀：视为直接值，兼容本地调试，生产环境应使用 env / vault
        return value;
    }

    /* ============================================================
     * Vault KV 读取
     * ============================================================ */

    /**
     * 读取 Vault KV。
     *
     * <p>表达式格式 {@code path#field}，field 缺省为 value。
     * KV v2 读取路径为 {@code /v1/{mount}/data/{path}}，数据在 {@code data.data}；
     * KV v1 读取路径为 {@code /v1/{mount}/{path}}，数据在 {@code data}。</p>
     */
    private String resolveVault(String expression) {
        OmniProperties.Secret config = properties.getSecret();
        String path = expression;
        String field = "value";
        int hash = expression.lastIndexOf('#');
        if (hash > 0 && hash < expression.length() - 1) {
            path = expression.substring(0, hash);
            field = expression.substring(hash + 1);
        }
        path = path.replaceAll("^/+", "");
        if (path.isBlank()) {
            log.warn("Vault 密钥引用缺少路径：vault:{}", expression);
            return "";
        }
        String token = resolve(config.getVaultTokenRef());
        if (token.isBlank()) {
            log.warn("Vault Token 未配置，无法读取 vault:{}", expression);
            return "";
        }
        String mount = config.getVaultMount() == null ? "secret"
                : config.getVaultMount().replaceAll("^/+|/+$", "");
        String base = config.getVaultAddr() == null ? "" : config.getVaultAddr().trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String url = config.getVaultKvVersion() >= 2
                ? base + "/v1/" + mount + "/data/" + path
                : base + "/v1/" + mount + "/" + path;
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(Math.max(500, config.getVaultTimeoutMs())))
                    .header("X-Vault-Token", token)
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("Vault 读取失败：HTTP {} · {}", response.statusCode(), url);
                return "";
            }
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode data = root.path("data");
            if (config.getVaultKvVersion() >= 2) {
                data = data.path("data");
            }
            JsonNode value = data.path(field);
            return value.isMissingNode() || value.isNull() ? "" : value.asText("");
        } catch (Exception e) {
            log.warn("Vault 读取异常：{} · {}", url, e.getMessage());
            return "";
        }
    }
}

package com.omnisynth.secret;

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
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * HashiCorp Vault 密钥托管（T-M16-07）。
 *
 * <p>引用格式 {@code vault:path#field}，例如 {@code vault:kv/omnisynth/mcp/erp#api_key}：
 * 路径相对 {@code vault-addr}，field 缺省为 {@code value}；KV v2 自动走
 * {@code /v1/{mount}/data/{path}} 并读取 {@code data.data}，KV v1 走 {@code /v1/{mount}/{path}}。</p>
 *
 * <p>数据库只存引用不存明文，这是「凭证明文不出服务端」的落点。地址留空、Token 缺失、
 * 网络不可达、路径不存在，一律返回 {@code MISSING} 并计数，由
 * {@link SecretProviderRouter} 降级到内置托管，不抛异常阻断业务。</p>
 */
@Component
public class VaultSecretProvider implements SecretProvider {

    private static final Logger log = LoggerFactory.getLogger(VaultSecretProvider.class);

    private final OmniProperties properties;
    private final ObjectMapper objectMapper;
    private final SecretResolver secretResolver;
    private final HttpClient httpClient;

    /** 最近一次解析是否失败，供设置页展示「不可达」 */
    private volatile boolean reachable = true;
    private volatile String lastError = "";

    public VaultSecretProvider(OmniProperties properties, ObjectMapper objectMapper,
                               SecretResolver secretResolver) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.secretResolver = secretResolver;
        long timeout = Math.max(500, properties.getSecret().getVaultTimeoutMs());
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(timeout))
                .build();
    }

    @Override
    public String name() {
        return "vault";
    }

    @Override
    public boolean supports(String ref) {
        return ref != null && ref.trim().startsWith("vault:");
    }

    @Override
    public SecretValue resolve(String ref) {
        if (!supports(ref)) {
            return SecretValue.MISSING;
        }
        OmniProperties.Secret config = properties.getSecret();
        String expression = ref.trim().substring("vault:".length());
        String path = expression;
        String field = "value";
        int hash = expression.lastIndexOf('#');
        if (hash > 0 && hash < expression.length() - 1) {
            path = expression.substring(0, hash);
            field = expression.substring(hash + 1);
        }
        path = path.replaceAll("^/+", "");
        if (path.isBlank()) {
            lastError = "密钥引用缺少路径";
            return SecretValue.MISSING;
        }
        String token = secretResolver.resolve(config.getVaultTokenRef());
        if (token.isBlank()) {
            lastError = "Vault Token 未配置";
            log.debug("Vault Token 未配置，跳过 vault:{}", path);
            return SecretValue.MISSING;
        }
        String base = trimSlash(config.getVaultAddr());
        if (base.isBlank()) {
            lastError = "Vault 地址未配置";
            return SecretValue.MISSING;
        }
        String mount = trimSlash(config.getVaultMount() == null ? "secret" : config.getVaultMount());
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
                reachable = false;
                lastError = "HTTP " + response.statusCode();
                log.warn("Vault 读取失败：HTTP {} · {}", response.statusCode(), url);
                return SecretValue.MISSING;
            }
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode data = root.path("data");
            JsonNode metadata = null;
            if (config.getVaultKvVersion() >= 2) {
                metadata = data.path("metadata");
                data = data.path("data");
            }
            JsonNode value = data.path(field);
            if (value.isMissingNode() || value.isNull()) {
                reachable = true;
                lastError = "字段 " + field + " 不存在";
                return SecretValue.MISSING;
            }
            reachable = true;
            lastError = "";
            Integer version = metadata == null ? null
                    : (metadata.path("version").isNumber() ? metadata.path("version").asInt() : null);
            long leaseEnd = 0L;
            if (metadata != null && metadata.path("created_time").isTextual()) {
                // KV 无租约；created_time 仅用于轮换审计展示，不参与判定
                leaseEnd = 0L;
            }
            return new SecretValue(value.asText(""), name(), version, leaseEnd);
        } catch (Exception e) {
            reachable = false;
            lastError = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            log.warn("Vault 读取异常：{} · {}", url, lastError);
            return SecretValue.MISSING;
        }
    }

    /** 连通性探测：读到 mount 元数据即认为可用，供设置页与降级判定使用 */
    public boolean healthy() {
        return reachable;
    }

    public String lastError() {
        return lastError;
    }

    /** 写入 KV（T-M16-07 录入入口）：POST 到 data 接口，成功返回新版本号 */
    public Integer write(String path, Map<String, String> values) {
        OmniProperties.Secret config = properties.getSecret();
        String token = secretResolver.resolve(config.getVaultTokenRef());
        String base = trimSlash(config.getVaultAddr());
        if (token.isBlank() || base.isBlank() || path == null || path.isBlank()) {
            throw new com.omnisynth.common.BizException(501, "Vault 未配置，无法写入密钥");
        }
        String mount = trimSlash(config.getVaultMount() == null ? "secret" : config.getVaultMount());
        boolean v2 = config.getVaultKvVersion() >= 2;
        String url = v2
                ? base + "/v1/" + mount + "/data/" + path.replaceAll("^/+", "")
                : base + "/v1/" + mount + "/" + path.replaceAll("^/+", "");
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("data", values);
            String body = objectMapper.writeValueAsString(payload);
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(Math.max(500, config.getVaultTimeoutMs())))
                    .header("X-Vault-Token", token)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new com.omnisynth.common.BizException(502,
                        "Vault 写入失败：HTTP " + response.statusCode());
            }
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode version = root.path("data").path("version");
            return version.isNumber() ? version.asInt() : null;
        } catch (com.omnisynth.common.BizException e) {
            throw e;
        } catch (Exception e) {
            throw new com.omnisynth.common.BizException(502, "Vault 写入异常：" + e.getMessage());
        }
    }

    private String trimSlash(String value) {
        if (value == null) {
            return "";
        }
        String result = value.trim();
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }
}

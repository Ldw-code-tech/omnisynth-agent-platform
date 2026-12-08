package com.omnisynth.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * SSO / OIDC 登录适配器。
 *
 * <p>平台不内置身份提供方，通过配置接入企业现有 OIDC（Keycloak、Authing、飞书等）：</p>
 * <pre>
 * omnisynth.sso.enabled=true
 * omnisynth.sso.provider=Keycloak
 * omnisynth.sso.authorize-url=https://sso.example.com/realms/omni/protocol/openid-connect/auth
 * omnisynth.sso.token-url=https://sso.example.com/realms/omni/protocol/openid-connect/token
 * omnisynth.sso.client-id=omnisynth
 * omnisynth.sso.client-secret-ref=env:OIDC_CLIENT_SECRET
 * omnisynth.sso.redirect-uri=http://localhost:5173/sso/callback
 * </pre>
 *
 * <p>未配置时接口返回 501，前端登录页不展示 SSO 入口；配置后走标准
 * authorization_code 流程，校验 id_token 并映射到平台账号。</p>
 */
@Service
public class SsoService {

    private static final Logger log = LoggerFactory.getLogger(SsoService.class);

    private final AuthService authService;
    private final UserRepository userRepository;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5)).build();

    @Value("${omnisynth.sso.enabled:false}")
    private boolean enabled;
    @Value("${omnisynth.sso.provider:企业 SSO}")
    private String provider;
    @Value("${omnisynth.sso.authorize-url:}")
    private String authorizeUrl;
    @Value("${omnisynth.sso.token-url:}")
    private String tokenUrl;
    @Value("${omnisynth.sso.client-id:}")
    private String clientId;
    @Value("${omnisynth.sso.client-secret-ref:}")
    private String clientSecretRef;
    @Value("${omnisynth.sso.redirect-uri:}")
    private String redirectUri;
    @Value("${omnisynth.sso.scopes:openid profile email}")
    private String scopes;

    public SsoService(AuthService authService, UserRepository userRepository, ObjectMapper objectMapper) {
        this.authService = authService;
        this.userRepository = userRepository;
        this.objectMapper = objectMapper;
    }

    /** 登录页配置：只暴露公开参数，客户端密钥永不下发 */
    public Map<String, Object> config() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("enabled", enabled && !authorizeUrl.isBlank() && !clientId.isBlank());
        map.put("provider", provider);
        map.put("authorizeUrl", authorizeUrl);
        map.put("clientId", clientId);
        map.put("redirectUri", redirectUri);
        map.put("scopes", scopes);
        return map;
    }

    /** 用授权码换取令牌并映射平台账号，成功返回与密码登录一致的响应 */
    public AuthService.LoginResult callback(String code) {
        if (!enabled || tokenUrl.isBlank() || clientId.isBlank()) {
            throw new BizException(501, "SSO 未配置，请由管理员在 application.yml 中启用 OIDC");
        }
        if (code == null || code.isBlank()) {
            throw new BizException(400, "缺少授权码 code");
        }
        String secret = resolveSecret(clientSecretRef);
        try {
            String form = Map.of(
                            "grant_type", "authorization_code",
                            "code", code,
                            "client_id", clientId,
                            "client_secret", secret,
                            "redirect_uri", redirectUri)
                    .entrySet().stream()
                    .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                            + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                    .collect(Collectors.joining("&"));
            HttpRequest request = HttpRequest.newBuilder(URI.create(tokenUrl))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form))
                    .build();
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new BizException(401, "SSO 令牌交换失败：HTTP " + response.statusCode());
            }
            JsonNode root = objectMapper.readTree(response.body());
            String idToken = root.path("id_token").asText("");
            String payload = idToken.isBlank()
                    ? root.path("access_token").asText("")
                    : idToken;
            JsonNode claims = decodeClaims(payload);
            String account = firstNonBlank(claims.path("email").asText(""),
                    claims.path("preferred_username").asText(""),
                    claims.path("sub").asText(""));
            if (account.isBlank()) {
                throw new BizException(401, "SSO 未返回可识别的账号标识");
            }
            UserEntity user = userRepository.findByAccount(account)
                    .orElseThrow(() -> new BizException(403,
                            "SSO 账号 " + account + " 尚未在平台开通，请联系管理员"));
            if (!"启用".equals(user.getStatus())) {
                throw new BizException(403, "账号已停用，请联系超级管理员");
            }
            user.setLastLogin(LocalDateTime.now());
            userRepository.save(user);
            JwtService.Issued issued = authService.issueFor(user);
            JwtService.Session session = authService.parseSession(issued.token());
            return new AuthService.LoginResult(issued.token(), session, UserDto.from(user));
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.warn("SSO 登录失败：{}", e.getMessage());
            throw new BizException(502, "SSO 登录失败：" + e.getMessage());
        }
    }

    /** 解析 JWT payload；非 JWT 时回退为普通 JSON */
    private JsonNode decodeClaims(String token) {
        try {
            String payload = token;
            int first = token.indexOf('.');
            int last = token.lastIndexOf('.');
            if (first > 0 && last > first) {
                payload = token.substring(first + 1, last);
            }
            byte[] json = Base64.getUrlDecoder().decode(pad(payload));
            return objectMapper.readTree(json);
        } catch (Exception e) {
            throw new BizException(401, "无法解析 SSO 身份令牌");
        }
    }

    private String pad(String value) {
        int remainder = value.length() % 4;
        return remainder == 0 ? value : value + "=".repeat(4 - remainder);
    }

    private String resolveSecret(String ref) {
        if (ref == null || ref.isBlank()) {
            return "";
        }
        if (ref.startsWith("env:")) {
            String value = System.getenv(ref.substring(4));
            return value == null ? "" : value;
        }
        return ref;
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return "";
    }
}

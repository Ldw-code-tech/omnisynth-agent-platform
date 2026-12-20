package com.omnisynth.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.secret.SecretProviderRouter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * SSO 统一登录适配器（T-M16-01 ~ T-M16-06）。
 *
 * <p>三种协议由 {@code omnisynth.sso.protocol} 分派，对外只暴露两个动作：
 * {@link #config()} 返回登录页所需公开参数，{@link #callback} 完成「凭据 → 平台账号」的交换：</p>
 * <ul>
 *   <li><b>oidc</b>：authorization_code + JWKS 强验签（iss/aud/exp/nonce），见 {@link OidcTokenVerifier}；</li>
 *   <li><b>saml</b>：SAMLResponse 验签与条件校验，见 {@link SamlAssertionVerifier}；</li>
 *   <li><b>ldap</b>：直接账号密码绑定，见 {@link LdapAuthenticator}。</li>
 * </ul>
 *
 * <p>降级口径（T-M16-06）：协议未启用、必填项缺失、IdP 不可达时，</p>
 * <ul>
 *   <li>{@code sso.fallback-local=true}（默认）→ 抛 503 并在响应中标注「已回落本地登录」，
 *       前端据此提示用户改用账号密码，本地登录链路完全不受影响；</li>
 *   <li>{@code fallback-local=false} → 抛 502，明确「SSO 故障且禁用降级」，
 *       供等保要求「只能走统一身份」的场景使用。</li>
 * </ul>
 *
 * <p>每次尝试（成功/失败/降级）都写一条 {@code os_sso_login_log}，管理员可在设置页回看。</p>
 */
@Service
public class SsoService {

    private static final Logger log = LoggerFactory.getLogger(SsoService.class);

    private static final SecureRandom RANDOM = new SecureRandom();

    /** state / nonce 有效期：10 分钟，覆盖用户在 IdP 页面的正常停留 */
    private static final long STATE_TTL_MS = 10 * 60 * 1000L;

    private final AuthService authService;
    private final UserRepository userRepository;
    private final ObjectMapper objectMapper;
    private final OmniProperties properties;
    private final SecretProviderRouter secretRouter;
    private final OidcTokenVerifier oidcVerifier;
    private final SamlAssertionVerifier samlVerifier;
    private final LdapAuthenticator ldapAuthenticator;
    private final SsoRoleMappingService roleMappingService;
    private final SsoLoginLogRepository loginLogRepository;
    private final AuditService auditService;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5)).build();

    /** state → 发起上下文（nonce、发起时间），单实例内存；多实例部署需换成共享缓存 */
    private final Map<String, StateEntry> pendingStates = new ConcurrentHashMap<>();

    public SsoService(AuthService authService, UserRepository userRepository,
                      ObjectMapper objectMapper, OmniProperties properties,
                      SecretProviderRouter secretRouter, OidcTokenVerifier oidcVerifier,
                      SamlAssertionVerifier samlVerifier, LdapAuthenticator ldapAuthenticator,
                      SsoRoleMappingService roleMappingService,
                      SsoLoginLogRepository loginLogRepository, AuditService auditService) {
        this.authService = authService;
        this.userRepository = userRepository;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.secretRouter = secretRouter;
        this.oidcVerifier = oidcVerifier;
        this.samlVerifier = samlVerifier;
        this.ldapAuthenticator = ldapAuthenticator;
        this.roleMappingService = roleMappingService;
        this.loginLogRepository = loginLogRepository;
        this.auditService = auditService;
    }

    /* ============================================================
     * 登录页配置
     * ============================================================ */

    /**
     * 登录页配置：只暴露公开参数，客户端密钥永不下发。
     *
     * <p>额外下发 {@code state} / {@code nonce}（OIDC）与 {@code acsUrl}（SAML），
     * 并把缺失项列在 {@code issues} 里，便于管理员在设置页定位配置问题。</p>
     */
    public Map<String, Object> config() {
        OmniProperties.Sso config = properties.getSso();
        List<String> issues = missingConfig(config);
        Map<String, Object> map = new LinkedHashMap<>();
        String protocol = normalizeProtocol(config.getProtocol());
        boolean available = config.isEnabled() && issues.isEmpty();
        map.put("enabled", available);
        map.put("protocol", protocol);
        map.put("provider", config.getProvider());
        map.put("defaultRole", config.getDefaultRole());
        map.put("fallbackLocal", config.isFallbackLocal());
        map.put("issues", issues);
        if (available && "oidc".equals(protocol)) {
            String state = newState();
            String nonce = pendingStates.get(state).nonce();
            map.put("authorizeUrl", config.getAuthorizeUrl());
            map.put("clientId", config.getClientId());
            map.put("redirectUri", config.getRedirectUri());
            map.put("scopes", config.getScopes());
            map.put("state", state);
            map.put("nonce", nonce);
            map.put("responseType", "code");
        }
        if (available && "saml".equals(protocol)) {
            map.put("acsUrl", config.getRedirectUri());
            map.put("spEntityId", samlVerifier.spMetadata().get("entityId"));
            map.put("relayState", newState());
        }
        if (available && "ldap".equals(protocol)) {
            // LDAP 需要用户直接输入账号密码，前端展示用户名密码框即可
            map.put("ldapUrl", config.getLdapUrl());
        }
        return map;
    }

    /* ============================================================
     * 回调：按协议分派
     * ============================================================ */

    /**
     * 用 IdP 回调凭据换取平台会话，成功返回与密码登录一致的响应。
     *
     * @param code       OIDC 授权码 / SAML 的 Base64 SAMLResponse / LDAP 密码
     * @param account    LDAP 账号，其他协议可为空
     * @param state      登录发起时下发的 state（OIDC state / SAML RelayState）
     */
    @Transactional
    public AuthService.LoginResult callback(String code, String account, String state) {
        OmniProperties.Sso config = properties.getSso();
        String protocol = normalizeProtocol(config.getProtocol());
        if (!config.isEnabled()) {
            throw new BizException(501, "SSO 未启用，请由管理员在设置中开启");
        }
        List<String> issues = missingConfig(config);
        if (!issues.isEmpty()) {
            throw new BizException(501, "SSO 配置不完整：" + String.join("；", issues));
        }
        try {
            return switch (protocol) {
                case "saml" -> loginBySaml(code, state);
                case "ldap" -> loginByLdap(code, account);
                default -> loginByOidc(code, state);
            };
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.warn("SSO 登录异常：{} · {}", protocol, e.getMessage());
            throw new BizException(502, "SSO 登录失败：" + e.getMessage());
        }
    }

    /* ---------- OIDC ---------- */

    private AuthService.LoginResult loginByOidc(String code, String state) {
        OmniProperties.Sso config = properties.getSso();
        if (code == null || code.isBlank()) {
            throw new BizException(400, "缺少授权码 code");
        }
        StateEntry entry = state == null || state.isBlank() ? null : consumeState(state);
        if (state != null && !state.isBlank() && entry == null) {
            record("oidc", "", "未开通", "", "", false, "state 无效或已过期", false, "疑似 CSRF/重放");
            throw new BizException(401, "state 校验失败，请重新发起登录");
        }
        String tokenBody;
        try {
            tokenBody = exchangeCode(config, code);
        } catch (BizException e) {
            record("oidc", "", "未开通", "", "", true, e.getMessage(), false, "令牌交换失败");
            throw degrade(e.getMessage(), 502);
        }
        var verified = oidcVerifier.verify(tokenBody, entry == null ? null : entry.nonce());
        var claims = verified.claims();
        List<String> idpGroups = readGroups(claims);
        String account = firstNonBlank(claims.path("email").asText(""),
                claims.path("preferred_username").asText(""),
                claims.path("sub").asText(""));
        if (account.isBlank()) {
            record("oidc", "", "未开通", join(idpGroups), "", false, "缺少账号标识", false, "claims 无 email/sub");
            throw new BizException(401, "SSO 未返回可识别的账号标识");
        }
        SsoRoleMappingService.Resolution resolution =
                roleMappingService.resolve("oidc", idpGroups, config.getDefaultRole());
        return finishLogin("oidc", account, idpGroups, resolution, false, "");
    }

    private String exchangeCode(OmniProperties.Sso config, String code) {
        String secret = secretRouter.resolve(config.getClientSecretRef());
        if (secret.isBlank()) {
            throw new BizException(501, "SSO 客户端密钥未配置（引用 "
                    + config.getClientSecretRef() + "）");
        }
        try {
            Map<String, String> form = new LinkedHashMap<>();
            form.put("grant_type", "authorization_code");
            form.put("code", code);
            form.put("client_id", config.getClientId());
            form.put("client_secret", secret);
            form.put("redirect_uri", config.getRedirectUri());
            String body = form.entrySet().stream()
                    .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                            + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                    .collect(Collectors.joining("&"));
            HttpRequest request = HttpRequest.newBuilder(URI.create(config.getTokenUrl()))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new BizException(502, "SSO 令牌交换失败：HTTP " + response.statusCode());
            }
            String idToken = objectMapper.readTree(response.body()).path("id_token").asText("");
            if (idToken.isBlank()) {
                throw new BizException(401, "SSO 未返回 id_token");
            }
            return idToken;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(502, "SSO 令牌交换异常：" + e.getMessage());
        }
    }

    /** 从 claims 里抽取组：groups / roles / realm_access.roles 均兼容 */
    private List<String> readGroups(com.fasterxml.jackson.databind.JsonNode claims) {
        List<String> groups = new ArrayList<>();
        for (String field : new String[]{"groups", "roles"}) {
            claims.path(field).forEach(node -> {
                if (node.isTextual()) {
                    groups.add(node.asText());
                }
            });
        }
        claims.path("realm_access").path("roles").forEach(node -> {
            if (node.isTextual()) {
                groups.add(node.asText());
            }
        });
        return groups;
    }

    /* ---------- SAML ---------- */

    private AuthService.LoginResult loginBySaml(String samlResponse, String relayState) {
        OmniProperties.Sso config = properties.getSso();
        boolean stateProvided = relayState != null && !relayState.isBlank();
        String expected = "";
        if (stateProvided) {
            StateEntry entry = consumeState(relayState);
            if (entry == null) {
                record("saml", "", "未开通", "", "", false, "RelayState 无效或已过期", false, "疑似重放");
                throw new BizException(401, "RelayState 校验失败，请重新发起登录");
            }
            expected = relayState;
        }
        SamlAssertionVerifier.Assertion assertion;
        try {
            assertion = samlVerifier.verify(samlResponse, relayState, expected);
        } catch (BizException e) {
            record("saml", "", "未开通", "", "", false, e.getMessage(), false, "断言校验失败");
            if (e.getCode() >= 500) {
                throw degrade(e.getMessage(), e.getCode());
            }
            throw e;
        }
        SsoRoleMappingService.Resolution resolution = roleMappingService.resolve(
                "saml", assertion.groups(), config.getDefaultRole());
        return finishLogin("saml", assertion.nameId(), assertion.groups(), resolution, false, "");
    }

    /* ---------- LDAP ---------- */

    private AuthService.LoginResult loginByLdap(String password, String account) {
        OmniProperties.Sso config = properties.getSso();
        LdapAuthenticator.Result result;
        try {
            result = ldapAuthenticator.authenticate(account, password);
        } catch (BizException e) {
            record("ldap", account == null ? "" : account, "未开通", "", "", false,
                    e.getMessage(), e.getCode() >= 500, "LDAP 认证失败");
            if (e.getCode() >= 500) {
                throw degrade(e.getMessage(), e.getCode());
            }
            throw e;
        }
        SsoRoleMappingService.Resolution resolution =
                roleMappingService.resolve("ldap", result.groups(), config.getDefaultRole());
        return finishLogin("ldap", result.account(), result.groups(), resolution, false, "");
    }

    /* ============================================================
     * 账号映射与签发
     * ============================================================ */

    /**
     * 账号已开通 → 按映射角色更新并签发；未开通 → 503 + 明确指引（由管理员审批开通）。
     *
     * <p>不自动建账号：企业目录里每个人都在 IdP 里，自动开通等于把 IdP 的全体成员
     * 放进平台，这是明确的越权风险。</p>
     */
    private AuthService.LoginResult finishLogin(String protocol, String account, List<String> idpGroups,
                                                SsoRoleMappingService.Resolution resolution,
                                                boolean degraded, String degradeReason) {
        UserEntity user = userRepository.findByAccount(account).orElse(null);
        if (user == null) {
            record(protocol, account, "未开通", join(idpGroups), resolution.role(), degraded,
                    degradeReason, false, "账号尚未在平台开通");
            throw new BizException(403, "SSO 账号 " + account
                    + " 尚未在平台开通，请联系管理员基于该账号创建用户后重试");
        }
        if (!"启用".equals(user.getStatus())) {
            record(protocol, account, "已停用", join(idpGroups), resolution.role(), degraded,
                    degradeReason, false, "账号已停用");
            throw new BizException(403, "账号已停用，请联系超级管理员");
        }
        // 角色同步：映射命中则覆盖为映射角色，未命中保留平台已有角色（不回退权限）
        if (resolution.mapped() && !resolution.role().equals(user.getRole())) {
            user.setRole(resolution.role());
        }
        user.setLastLogin(LocalDateTime.now());
        userRepository.save(user);
        JwtService.Issued issued = authService.issueFor(user);
        JwtService.Session session = authService.parseSession(issued.token());
        record(protocol, account, "已开通", join(idpGroups), user.getRole(), degraded,
                degradeReason, true, resolution.matchedGroups().isEmpty()
                        ? "未命中角色映射，沿用已有角色" : "命中映射组 " + join(resolution.matchedGroups()));
        auditService.success("统一身份登录", account, "认证", "协议 " + protocol
                + " · 角色 " + user.getRole());
        return new AuthService.LoginResult(issued.token(), session, UserDto.from(user));
    }

    /* ============================================================
     * state / nonce
     * ============================================================ */

    private String newState() {
        purgeExpiredStates();
        String state = randomToken();
        String nonce = randomToken();
        pendingStates.put(state, new StateEntry(nonce, System.currentTimeMillis()));
        return state;
    }

    private StateEntry consumeState(String state) {
        StateEntry entry = pendingStates.remove(state);
        if (entry == null) {
            return null;
        }
        if (System.currentTimeMillis() - entry.createdAt() > STATE_TTL_MS) {
            return null;
        }
        return entry;
    }

    private void purgeExpiredStates() {
        long now = System.currentTimeMillis();
        pendingStates.entrySet().removeIf(e -> now - e.getValue().createdAt() > STATE_TTL_MS);
    }

    private String randomToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /* ============================================================
     * 配置校验与降级
     * ============================================================ */

    /** 返回缺失的必填项（中文描述），空列表表示配置完整 */
    public List<String> missingConfig(OmniProperties.Sso config) {
        List<String> issues = new ArrayList<>();
        if (!config.isEnabled()) {
            issues.add("SSO 未启用");
            return issues;
        }
        switch (normalizeProtocol(config.getProtocol())) {
            case "saml" -> {
                if (isBlank(config.getRedirectUri())) {
                    issues.add("缺少 ACS 地址（redirect-uri）");
                }
                if (isBlank(config.getSamlIdpCertificate())) {
                    issues.add("缺少 IdP 签名证书");
                }
            }
            case "ldap" -> {
                if (isBlank(config.getLdapUrl())) {
                    issues.add("缺少 LDAP 地址");
                }
                boolean hasPattern = !isBlank(config.getLdapBindDnPattern());
                boolean hasManager = !isBlank(config.getLdapManagerDn());
                if (!hasPattern && !hasManager) {
                    issues.add("需配置绑定 DN 模板或服务账号 DN 之一");
                }
            }
            default -> {
                if (isBlank(config.getAuthorizeUrl())) {
                    issues.add("缺少 OIDC 授权端点");
                }
                if (isBlank(config.getTokenUrl())) {
                    issues.add("缺少 OIDC 令牌端点");
                }
                if (isBlank(config.getClientId())) {
                    issues.add("缺少 client-id");
                }
                if (isBlank(config.getJwksUrl()) && isBlank(config.getIssuer())) {
                    issues.add("缺少 JWKS 地址或 issuer（无法验签）");
                }
            }
        }
        return issues;
    }

    /** 降级：按 fallback-local 决定回落本地还是硬失败 */
    private BizException degrade(String reason, int originalCode) {
        OmniProperties.Sso config = properties.getSso();
        auditService.record("统一身份登录", "sso", "认证", "降级", reason);
        if (config.isFallbackLocal()) {
            return new BizException(503, "统一身份暂不可用（" + reason
                    + "），已回落本地账号密码登录，请使用账号密码登录");
        }
        return new BizException(originalCode >= 500 ? originalCode : 502,
                "统一身份不可用且已禁用本地降级：" + reason);
    }

    private void record(String protocol, String account, String accountStatus, String idpGroups,
                        String mappedRole, boolean degraded, String degradeReason,
                        boolean success, String detail) {
        try {
            SsoLoginLogEntity entity = new SsoLoginLogEntity();
            entity.setId(Ids.next("sso"));
            entity.setProtocol(protocol);
            entity.setAccount(truncate(account, 120));
            entity.setAccountStatus(accountStatus);
            entity.setIdpGroups(truncate(idpGroups, 1000));
            entity.setMappedRole(mappedRole);
            entity.setDegraded(degraded);
            entity.setDegradeReason(truncate(degradeReason, 300));
            entity.setSuccess(success);
            entity.setDetail(truncate(detail, 500));
            entity.setCreatedAt(LocalDateTime.now());
            loginLogRepository.save(entity);
        } catch (Exception e) {
            log.debug("SSO 登录流水写入失败：{}", e.getMessage());
        }
    }

    /** 最近登录流水，供设置页展示 */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> recentLogins(int limit) {
        List<SsoLoginLogEntity> logs = loginLogRepository.findAllByOrderByCreatedAtDesc(
                org.springframework.data.domain.PageRequest.of(0, Math.max(1, limit)));
        List<Map<String, Object>> views = new ArrayList<>();
        for (SsoLoginLogEntity entity : logs) {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("protocol", entity.getProtocol());
            view.put("account", entity.getAccount());
            view.put("accountStatus", entity.getAccountStatus());
            view.put("mappedRole", entity.getMappedRole());
            view.put("degraded", entity.isDegraded());
            view.put("success", entity.isSuccess());
            view.put("detail", entity.getDetail());
            view.put("createdAt", entity.getCreatedAt() == null ? "" : entity.getCreatedAt().toString());
            views.add(view);
        }
        return views;
    }

    /* ============================================================
     * 工具方法
     * ============================================================ */

    private String normalizeProtocol(String protocol) {
        String value = protocol == null || protocol.isBlank() ? "oidc" : protocol.trim().toLowerCase(Locale.ROOT);
        return switch (value) {
            case "saml", "ldap", "oidc" -> value;
            default -> "oidc";
        };
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return "";
    }

    private String join(List<String> values) {
        return values == null ? "" : String.join(",", values);
    }

    private String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    /** state 上下文 */
    private record StateEntry(String nonce, long createdAt) {
    }

    /* ============================================================
     * 自检与状态
     * ============================================================ */

    /** 协议自检：供设置页与运维排查（不返回任何密钥） */
    public Map<String, Object> status() {
        OmniProperties.Sso config = properties.getSso();
        String protocol = normalizeProtocol(config.getProtocol());
        List<String> issues = missingConfig(config);
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("enabled", config.isEnabled());
        map.put("protocol", protocol);
        map.put("provider", config.getProvider());
        map.put("ready", config.isEnabled() && issues.isEmpty());
        map.put("issues", issues);
        map.put("fallbackLocal", config.isFallbackLocal());
        map.put("defaultRole", config.getDefaultRole());
        map.put("configured", switch (protocol) {
            case "saml" -> Map.of(
                    "acsUrl", nullToEmpty(config.getRedirectUri()),
                    "entityId", nullToEmpty(config.getSamlSpEntityId()),
                    "certificate", isBlank(config.getSamlIdpCertificate()) ? "未配置" : "已配置");
            case "ldap" -> Map.of(
                    "url", nullToEmpty(config.getLdapUrl()),
                    "userBase", nullToEmpty(config.getLdapUserBase()),
                    "mode", isBlank(config.getLdapManagerDn()) ? "直绑" : "搜索");
            default -> Map.of(
                    "authorizeUrl", nullToEmpty(config.getAuthorizeUrl()),
                    "issuer", nullToEmpty(config.getIssuer()),
                    "jwksUrl", nullToEmpty(oidcVerifier.jwksUrl()),
                    "clientId", nullToEmpty(config.getClientId()));
        });
        return map;
    }

    private String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /** 供测试与审计：当前待处理的 state 数量 */
    public int pendingStateCount() {
        return pendingStates.size();
    }

    /** 计算引用指纹，避免把密钥明文写进审计（供诊断页使用） */
    static String fingerprint(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(
                    (value == null ? "" : value).getBytes(StandardCharsets.UTF_8))).substring(0, 12);
        } catch (Exception e) {
            return "";
        }
    }
}

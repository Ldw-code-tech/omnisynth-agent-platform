package com.omnisynth.mcp.connector;

import com.omnisynth.approval.ApprovalService;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.common.TenantScope;
import com.omnisynth.mcp.McpDtos;
import com.omnisynth.mcp.McpGatewayService;
import com.omnisynth.mcp.McpToolEntity;
import com.omnisynth.mcp.McpToolRepository;
import com.omnisynth.secret.LocalSecretProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * 应用连接器服务（M8）。
 *
 * <p>设计要点：</p>
 * <ol>
 *   <li><b>不建第二套通道</b>：授权成功后调用 {@code McpGatewayService#seedTool}
 *       把连接器工具写进既有 {@code os_mcp_tool}，工作流与任务统一走 MCP 网关；</li>
 *   <li><b>凭证安全</b>：Token 与 API Key 只以 {@code aes:} 加密引用落库，
 *       所有响应只回传末 4 位掩码；</li>
 *   <li><b>可降级</b>：IdP 未配置时不阻塞业务，自动降级为 API Key 授权；</li>
 *   <li><b>可治理</b>：上架走既有审批中心（objectType=CONNECTOR），
 *       提交前强制安全扫描，高风险不允许上架。</li>
 * </ol>
 */
@Service
public class ConnectorService {

    private static final Logger log = LoggerFactory.getLogger(ConnectorService.class);
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /** 授权方式 */
    private static final String AUTH_OAUTH = "oauth2";
    private static final String AUTH_APIKEY = "apikey";

    private final ConnectorRepository connectorRepository;
    private final ConnectorAuthRepository authRepository;
    private final McpGatewayService gatewayService;
    private final McpToolRepository toolRepository;
    private final LocalSecretProvider secretProvider;
    private final TenantScope tenantScope;
    private final AuditService auditService;
    private final ApprovalService approvalService;
    private final ConnectorScanService scanService;

    public ConnectorService(ConnectorRepository connectorRepository,
                            ConnectorAuthRepository authRepository,
                            McpGatewayService gatewayService,
                            McpToolRepository toolRepository,
                            LocalSecretProvider secretProvider,
                            TenantScope tenantScope,
                            AuditService auditService,
                            ApprovalService approvalService,
                            ConnectorScanService scanService) {
        this.connectorRepository = connectorRepository;
        this.authRepository = authRepository;
        this.gatewayService = gatewayService;
        this.toolRepository = toolRepository;
        this.secretProvider = secretProvider;
        this.tenantScope = tenantScope;
        this.auditService = auditService;
        this.approvalService = approvalService;
        this.scanService = scanService;
    }

    /* ============================================================
     * 目录浏览（T-M8-05）
     * ============================================================ */

    /** 连接器目录：按分类筛选 + 关键字搜索，授权状态按当前用户维度聚合 */
    @Transactional(readOnly = true)
    public List<ConnectorDtos.ConnectorView> list(String category, String keyword) {
        String tenantId = tenantScope.currentTenantId();
        String owner = ActorContext.get();
        String kw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        List<ConnectorEntity> all = category == null || category.isBlank()
                ? connectorRepository.findByTenantIdOrderByCategoryAscNameAsc(tenantId)
                : connectorRepository.findByTenantIdAndCategory(tenantId, category.trim());
        List<ConnectorDtos.ConnectorView> views = new ArrayList<>();
        for (ConnectorEntity entity : all) {
            if (tenantScope.canAccess(entity.getTenantId()) == false) {
                continue;
            }
            if (!kw.isEmpty() && !matches(entity, kw)) {
                continue;
            }
            views.add(toView(entity, owner));
        }
        return views;
    }

    /** 详情：含工具数量与当前用户授权明细 */
    @Transactional(readOnly = true)
    public ConnectorDtos.ConnectorView detail(String id) {
        return toView(require(id), ActorContext.get());
    }

    private boolean matches(ConnectorEntity entity, String kw) {
        return contains(entity.getName(), kw) || contains(entity.getCode(), kw)
                || contains(entity.getVendor(), kw) || contains(entity.getDescription(), kw)
                || contains(entity.getCategory(), kw);
    }

    private boolean contains(String value, String kw) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(kw);
    }

    /* ============================================================
     * API Key 授权（T-M8-03）
     * ============================================================ */

    @Transactional
    public ConnectorDtos.AuthResult authorizeApiKey(String connectorId, ConnectorDtos.ApiKeyRequest request) {
        ConnectorEntity connector = require(connectorId);
        String plain = request.apiKey() == null ? "" : request.apiKey().trim();
        if (plain.length() < 8) {
            throw BizException.badRequest("API Key 长度不足 8 位，请检查是否复制完整");
        }
        ConnectorAuthEntity auth = findOrCreate(connector, request.scopeType(), request.scopeId());
        auth.setAuthType(AUTH_APIKEY);
        auth.setSecretRef(secretProvider.encryptRef(plain));
        auth.setTokenRef(null);
        auth.setRefreshRef(null);
        auth.setExpiresAt(null);
        auth.setAccountLabel(defaultIfBlank(request.accountLabel(), connector.getName() + " · API Key"));
        auth.setStatus(ConnectorAuthEntity.STATUS_OK);
        auth.setLastError(null);
        auth.setEnabled(true);
        auth.setGrantScope("apikey");
        auth.setAuthorizedAt(LocalDateTime.now());
        auth.setUpdatedAt(LocalDateTime.now());
        authRepository.save(auth);

        List<String> tools = registerTools(connector, auth);
        auditService.success("连接器授权（API Key）", connector.getName(), "连接器",
                "工具 " + tools.size() + " 个 · 掩码 " + mask(plain));
        return new ConnectorDtos.AuthResult(connector.getId(), auth.getStatus(), auth.getAccountLabel(),
                mask(plain), tools.size(), tools, "授权成功，工具已注册到 MCP 网关");
    }

    /* ============================================================
     * OAuth2 授权码流程（T-M8-02）
     * ============================================================ */

    /**
     * 发起授权：生成一次性 state 并返回授权地址。
     * IdP 未配置（authorizeUrl 为空）时降级为 API Key 模式，不阻塞业务。
     */
    @Transactional
    public ConnectorDtos.AuthorizeResult authorize(String connectorId, ConnectorDtos.AuthorizeRequest request) {
        ConnectorEntity connector = require(connectorId);
        boolean idpReady = !AUTH_OAUTH.equals(connector.getAuthType()) || hasText(connector.getAuthorizeUrl());
        if (!AUTH_OAUTH.equals(connector.getAuthType())) {
            return new ConnectorDtos.AuthorizeResult(connector.getId(),
                    "apikey", "", "", true, "该连接器使用 API Key 授权，请直接录入密钥");
        }
        if (!idpReady) {
            return new ConnectorDtos.AuthorizeResult(connector.getId(),
                    "apikey", "", "", true, "未配置 IdP 授权地址，已降级为 API Key 授权");
        }
        String scopeType = defaultIfBlank(request == null ? null : request.scopeType(), "user");
        String scopeId = request == null ? null : request.scopeId();
        ConnectorAuthEntity auth = findOrCreate(connector, scopeType, scopeId);
        String state = Ids.next("st") + Long.toHexString(System.nanoTime());
        auth.setOauthState(state);
        auth.setAuthType(AUTH_OAUTH);
        auth.setStatus(ConnectorAuthEntity.STATUS_PENDING);
        auth.setLastError(null);
        auth.setUpdatedAt(LocalDateTime.now());
        authRepository.save(auth);

        String redirect = defaultIfBlank(request == null ? null : request.redirectUri(), "");
        String url = connector.getAuthorizeUrl()
                + (connector.getAuthorizeUrl().contains("?") ? "&" : "?")
                + "response_type=code&state=" + state
                + "&scope=" + urlEncode(defaultIfBlank(connector.getDefaultScopes(), ""));
        if (!redirect.isBlank()) {
            url += "&redirect_uri=" + urlEncode(redirect);
        }
        auditService.success("发起连接器授权", connector.getName(), "连接器", "state=" + state);
        return new ConnectorDtos.AuthorizeResult(connector.getId(), "oauth2", url, state, false,
                "请在浏览器打开授权地址完成授权");
    }

    /**
     * 授权回调：校验 state → 换取 token → 自动注册 MCP 工具。
     *
     * <p>真实环境应由 IdP 回调携带 code；演示环境未配置 tokenUrl 时
     * 校验 state 后直接标记已授权，便于端到端验证链路，但不伪造任何真实凭证。</p>
     */
    @Transactional
    public ConnectorDtos.AuthResult callback(ConnectorDtos.CallbackRequest request) {
        ConnectorAuthEntity auth = authRepository.findByOauthState(request.state())
                .orElseThrow(() -> BizException.badRequest("授权 state 无效或已过期，请重新发起授权"));
        ConnectorEntity connector = require(auth.getConnectorId());
        if (hasText(request.error())) {
            auth.setStatus(ConnectorAuthEntity.STATUS_NONE);
            auth.setOauthState(null);
            auth.setLastError(truncate(defaultIfBlank(request.errorDescription(), request.error()), 280));
            authRepository.save(auth);
            throw BizException.badRequest("授权被拒绝：" + auth.getLastError());
        }
        String code = request.code();
        if (!hasText(code)) {
            throw BizException.badRequest("授权码不能为空");
        }
        // token 换取：仅有 tokenUrl 时才做真实交换，避免伪造凭证
        if (hasText(connector.getTokenUrl())) {
            String token = exchangeToken(connector, code);
            auth.setTokenRef(secretProvider.encryptRef(token));
        } else {
            // 演示模式：不落任何假 token，仅记录授权范围
            auth.setTokenRef(null);
        }
        auth.setStatus(ConnectorAuthEntity.STATUS_OK);
        auth.setOauthState(null);
        auth.setLastError(null);
        auth.setEnabled(true);
        auth.setExpiresAt(LocalDateTime.now().plusDays(30));
        auth.setGrantScope(defaultIfBlank(connector.getDefaultScopes(), "default"));
        auth.setAccountLabel(defaultIfBlank(auth.getAccountLabel(),
                connector.getName() + " · " + defaultIfBlank(auth.getOwner(), "当前用户")));
        auth.setAuthorizedAt(LocalDateTime.now());
        auth.setUpdatedAt(LocalDateTime.now());
        authRepository.save(auth);

        List<String> tools = registerTools(connector, auth);
        auditService.success("连接器授权（OAuth2）", connector.getName(), "连接器", "工具 " + tools.size() + " 个");
        return new ConnectorDtos.AuthResult(connector.getId(), auth.getStatus(), auth.getAccountLabel(),
                maskOf(auth), tools.size(), tools, "授权成功，工具已注册到 MCP 网关");
    }

    /** 真实 token 交换：仅在有 tokenUrl 时调用，失败如实抛出 */
    private String exchangeToken(ConnectorEntity connector, String code) {
        try {
            java.net.http.HttpClient client = java.net.http.HttpClient.newHttpClient();
            String form = "grant_type=authorization_code&code=" + urlEncode(code);
            java.net.http.HttpRequest req = java.net.http.HttpRequest.newBuilder()
                    .uri(java.net.URI.create(connector.getTokenUrl()))
                    .timeout(java.time.Duration.ofSeconds(10))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(form))
                    .build();
            java.net.http.HttpResponse<String> resp = client.send(req,
                    java.net.http.HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() / 100 != 2) {
                throw BizException.badRequest("token 交换失败，IdP 返回 " + resp.statusCode());
            }
            String body = resp.body() == null ? "" : resp.body();
            int idx = body.indexOf("\"access_token\"");
            if (idx < 0) {
                throw BizException.badRequest("token 交换失败：响应中无 access_token");
            }
            String rest = body.substring(body.indexOf(':', idx) + 1).trim();
            String token = rest.startsWith("\"")
                    ? rest.substring(1, rest.indexOf('"', 1))
                    : rest.split("[,}]")[0].trim();
            return token;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw BizException.badRequest("token 交换异常：" + e.getMessage());
        }
    }

    /* ============================================================
     * 自动注册 MCP 工具（T-M8-04：与手工 MCP 工具同一注册表）
     * ============================================================ */

    private List<String> registerTools(ConnectorEntity connector, ConnectorAuthEntity auth) {
        String serviceId = ensureService(connector);
        List<String> names = new ArrayList<>();
        for (String[] spec : parseToolTemplate(connector.getToolTemplate())) {
            String toolName = spec[0];
            // 幂等：同名工具已存在则复用，不重复注册
            boolean exists = toolRepository.findByServiceIdOrderByNameAsc(serviceId).stream()
                    .anyMatch(t -> t.getName().equals(toolName));
            if (!exists) {
                gatewayService.seedTool(serviceId, toolName,
                        defaultIfBlank(spec[1], connector.getName() + " · " + toolName),
                        defaultIfBlank(spec[2], "POST"), "{}");
            }
            names.add(toolName);
        }
        connector.setServiceId(serviceId);
        connector.setUpdatedAt(LocalDateTime.now());
        connectorRepository.save(connector);
        log.info("连接器 {} 授权完成，注册工具 {} 个，serviceId={}", connector.getCode(), names.size(), serviceId);
        return names;
    }

    /** 为连接器准备 MCP 服务台账：已存在则复用，否则按连接器信息注册 */
    private String ensureService(ConnectorEntity connector) {
        if (hasText(connector.getServiceId())) {
            Optional<McpDtos.ServiceView> existing = safeService(connector.getServiceId());
            if (existing.isPresent()) {
                return connector.getServiceId();
            }
        }
        McpDtos.ServiceView created = gatewayService.register(new McpDtos.RegisterRequest(
                connector.getName() + " 连接器",
                defaultIfBlank(connector.getVendor(), "第三方应用"),
                "Streamable HTTP",
                AUTH_OAUTH.equals(connector.getAuthType()) ? "OAuth2" : "API Key",
                "mock://" + connector.getCode(),
                null,
                defaultIfBlank(connector.getDescription(), "连接器自动注册")
        ));
        return created.id();
    }

    private Optional<McpDtos.ServiceView> safeService(String serviceId) {
        try {
            return Optional.of(gatewayService.detail(serviceId));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    /** 工具模板解析：每行「工具名|说明|HTTP方法」，空行与 # 注释忽略 */
    private List<String[]> parseToolTemplate(String template) {
        List<String[]> specs = new ArrayList<>();
        if (!hasText(template)) {
            return specs;
        }
        for (String line : template.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            String[] parts = trimmed.split("\\|");
            specs.add(new String[]{
                    parts[0].trim(),
                    parts.length > 1 ? parts[1].trim() : "",
                    parts.length > 2 ? parts[2].trim() : "POST"
            });
        }
        return specs;
    }

    /* ============================================================
     * 启用开关（T-M8-07）
     * ============================================================ */

    /** 开关：enabled=false 后该连接器工具不被任务/工作流调用 */
    @Transactional
    public ConnectorDtos.ConnectorView toggle(String connectorId, ConnectorDtos.ToggleRequest request) {
        ConnectorEntity connector = require(connectorId);
        String owner = ActorContext.get();
        String scopeType = defaultIfBlank(request.scopeType(), "user");
        ConnectorAuthEntity auth = authRepository
                .findByTenantIdAndConnectorIdAndOwnerAndScopeType(tenantScope.currentTenantId(),
                        connectorId, owner, scopeType)
                .orElseThrow(() -> BizException.notFound("尚未授权该连接器，无法切换开关"));
        auth.setEnabled(request.enabled());
        auth.setUpdatedAt(LocalDateTime.now());
        authRepository.save(auth);
        // 同步停用/启用该服务下由本连接器注册的工具
        if (hasText(connector.getServiceId())) {
            List<McpToolEntity> tools = toolRepository.findByServiceIdOrderByNameAsc(connector.getServiceId());
            for (McpToolEntity tool : tools) {
                tool.setEnabled(request.enabled());
            }
            toolRepository.saveAll(tools);
        }
        auditService.success(request.enabled() ? "启用连接器" : "停用连接器",
                connector.getName(), "连接器", "scope=" + scopeType);
        return toView(connector, owner);
    }

    /** 调用前校验：未授权或已停用的连接器不允许被任务调用 */
    @Transactional(readOnly = true)
    public void requireEnabled(String connectorId, String owner) {
        ConnectorEntity connector = require(connectorId);
        ConnectorAuthEntity auth = authRepository
                .findByTenantIdAndConnectorIdAndOwnerAndScopeType(tenantScope.currentTenantId(),
                        connectorId, owner, "user")
                .orElse(null);
        if (auth == null || !ConnectorAuthEntity.STATUS_OK.equals(auth.getStatus())) {
            throw BizException.badRequest("连接器「" + connector.getName() + "」未授权，请在连接器目录完成授权");
        }
        if (!auth.isEnabled()) {
            throw BizException.badRequest("连接器「" + connector.getName() + "」已停用，请先启用");
        }
    }

    /* ============================================================
     * 安全扫描与上架审核（T-M8-08）
     * ============================================================ */

    @Transactional
    public ConnectorDtos.ScanResult scan(String connectorId) {
        ConnectorEntity connector = require(connectorId);
        ConnectorDtos.ScanResult result = scanService.scan(connector);
        connector.setScanResult(result.result());
        connector.setScanDetail(result.detail());
        connector.setScopesCount(result.scopesCount());
        connector.setUpdatedAt(LocalDateTime.now());
        connectorRepository.save(connector);
        auditService.success("连接器安全扫描", connector.getName(), "连接器", result.result());
        return result;
    }

    /** 提交上架审核：高风险一律拦截，其余进既有审批中心 */
    @Transactional
    public ConnectorDtos.ScanResult submit(String connectorId) {
        ConnectorEntity connector = require(connectorId);
        ConnectorDtos.ScanResult result = scanService.scan(connector);
        connector.setScanResult(result.result());
        connector.setScanDetail(result.detail());
        connector.setScopesCount(result.scopesCount());
        connectorRepository.save(connector);
        if ("高风险".equals(result.result())) {
            throw BizException.conflict("安全扫描为高风险，不允许上架：" + result.detail());
        }
        approvalService.createRequest("CONNECTOR", connector.getId(), connector.getName(),
                "v1", "{\"connectorCode\":\"" + connector.getCode() + "\",\"scan\":\""
                        + result.result() + "\"}");
        auditService.success("提交连接器上架审核", connector.getName(), "连接器", result.result());
        return result;
    }

    /* ============================================================
     * 内部工具方法
     * ============================================================ */

    private ConnectorEntity require(String id) {
        ConnectorEntity entity = connectorRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("连接器不存在：" + id));
        if (!tenantScope.canAccess(entity.getTenantId())) {
            throw BizException.notFound("连接器不存在：" + id);
        }
        return entity;
    }

    private ConnectorAuthEntity findOrCreate(ConnectorEntity connector, String scopeType, String scopeId) {
        String type = defaultIfBlank(scopeType, "user");
        String tenantId = tenantScope.currentTenantId();
        String owner = ActorContext.get();
        if ("user".equals(type)) {
            return authRepository.findByTenantIdAndConnectorIdAndOwnerAndScopeType(
                            tenantId, connector.getId(), owner, type)
                    .orElseGet(() -> newAuth(connector, type, null, owner, tenantId));
        }
        if (!hasText(scopeId)) {
            throw BizException.badRequest("按会话/任务授权必须指定 scopeId");
        }
        return authRepository.findByTenantIdAndConnectorIdAndScopeTypeAndScopeId(
                        tenantId, connector.getId(), type, scopeId)
                .orElseGet(() -> newAuth(connector, type, scopeId, owner, tenantId));
    }

    private ConnectorAuthEntity newAuth(ConnectorEntity connector, String scopeType, String scopeId,
                                        String owner, String tenantId) {
        ConnectorAuthEntity auth = new ConnectorAuthEntity();
        auth.setId(Ids.next("cna"));
        auth.setTenantId(tenantId);
        auth.setConnectorId(connector.getId());
        auth.setOwner(owner);
        auth.setScopeType(scopeType);
        auth.setScopeId(scopeId);
        auth.setAuthType(connector.getAuthType());
        auth.setStatus(ConnectorAuthEntity.STATUS_NONE);
        auth.setCreatedAt(LocalDateTime.now());
        auth.setUpdatedAt(LocalDateTime.now());
        return auth;
    }

    private ConnectorDtos.ConnectorView toView(ConnectorEntity entity, String owner) {
        ConnectorAuthEntity auth = authRepository
                .findByTenantIdAndConnectorIdAndOwnerAndScopeType(entity.getTenantId(), entity.getId(), owner, "user")
                .orElse(null);
        int toolCount = hasText(entity.getServiceId())
                ? toolRepository.findByServiceIdOrderByNameAsc(entity.getServiceId()).size()
                : parseToolTemplate(entity.getToolTemplate()).size();
        return new ConnectorDtos.ConnectorView(
                entity.getId(),
                entity.getCode(),
                entity.getName(),
                entity.getCategory(),
                entity.getVendor(),
                entity.getDescription(),
                entity.getLogoText(),
                entity.getAuthType(),
                entity.isBuiltin(),
                entity.getStatus(),
                entity.getServiceId(),
                toolCount,
                entity.getScanResult(),
                entity.getScanDetail(),
                entity.getAuthorizeUrl(),
                auth == null ? ConnectorAuthEntity.STATUS_NONE : auth.getStatus(),
                auth == null ? null : auth.getAccountLabel(),
                auth == null || auth.getUpdatedAt() == null ? null
                        : (auth.getStatus().equals(ConnectorAuthEntity.STATUS_OK) ? TIME_FMT.format(auth.getUpdatedAt()) : null),
                auth == null || auth.getExpiresAt() == null ? null : TIME_FMT.format(auth.getExpiresAt()),
                auth == null || auth.isEnabled(),
                auth == null ? null : maskOf(auth)
        );
    }

    /** 掩码：只回传末 4 位，绝不回传明文 */
    private String maskOf(ConnectorAuthEntity auth) {
        if (auth == null) {
            return null;
        }
        String ref = hasText(auth.getSecretRef()) ? auth.getSecretRef() : auth.getTokenRef();
        if (!hasText(ref)) {
            return null;
        }
        return "••••" + (ref.length() > 4 ? ref.substring(ref.length() - 4) : ref);
    }

    private String mask(String plain) {
        if (!hasText(plain)) {
            return null;
        }
        return "••••" + plain.substring(Math.max(0, plain.length() - 4));
    }

    private String urlEncode(String value) {
        return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8);
    }

    private String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private String defaultIfBlank(String value, String fallback) {
        return hasText(value) ? value.trim() : fallback;
    }

    /* ============================================================
     * 第三方连接器接入（新增 / 编辑 / 删除）
     * ============================================================ */

    /**
     * 新建第三方连接器。
     *
     * <p>只登记目录元数据与工具模板，不建立调用通道：用户在该连接器卡片上
     * 完成授权后，工具才由 {@link #registerTools} 注册进 MCP 网关。
     * 新建状态固定为「调试中」，上架需走 {@link #submit} 审批。</p>
     */
    @Transactional
    public ConnectorDtos.ConnectorView create(ConnectorDtos.CreateRequest request) {
        String tenantId = tenantScope.currentTenantId();
        String code = normalizeCode(request.code());
        if (connectorRepository.findByTenantIdAndCode(tenantId, code).isPresent()) {
            throw BizException.conflict("连接器编码「" + code + "」已存在，请换一个");
        }
        String authType = normalizeAuthType(request.authType());
        validateAuthConfig(authType, request.authorizeUrl(), request.tokenUrl());

        ConnectorEntity entity = new ConnectorEntity();
        entity.setId(Ids.next("cnc"));
        entity.setTenantId(tenantId);
        entity.setCode(code);
        entity.setName(request.name().trim());
        entity.setCategory(defaultIfBlank(request.category(), "办公"));
        entity.setVendor(defaultIfBlank(request.vendor(), "第三方应用"));
        entity.setDescription(defaultIfBlank(request.description(), ""));
        entity.setLogoText(resolveLogoText(request.logoText(), request.name()));
        entity.setAuthType(authType);
        entity.setAuthorizeUrl(trimToNull(request.authorizeUrl()));
        entity.setTokenUrl(trimToNull(request.tokenUrl()));
        entity.setDefaultScopes(defaultIfBlank(request.defaultScopes(), ""));
        entity.setToolTemplate(defaultIfBlank(request.toolTemplate(), ""));
        entity.setBuiltin(false);
        entity.setStatus("调试中");
        entity.setOwner(ActorContext.get());
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        connectorRepository.save(entity);
        auditService.success("新建连接器", entity.getName(), "连接器", "code=" + code + " · " + authType);
        return toView(entity, ActorContext.get());
    }

    /** 编辑连接器：内置连接器只允许改授权端点与工具模板，编码与名称不可变 */
    @Transactional
    public ConnectorDtos.ConnectorView update(String id, ConnectorDtos.CreateRequest request) {
        ConnectorEntity entity = require(id);
        String authType = normalizeAuthType(request.authType());
        validateAuthConfig(authType, request.authorizeUrl(), request.tokenUrl());
        if (!entity.isBuiltin()) {
            String code = normalizeCode(request.code());
            if (!code.equals(entity.getCode())
                    && connectorRepository.findByTenantIdAndCode(entity.getTenantId(), code).isPresent()) {
                throw BizException.conflict("连接器编码「" + code + "」已存在，请换一个");
            }
            entity.setCode(code);
            entity.setName(request.name().trim());
            entity.setCategory(defaultIfBlank(request.category(), entity.getCategory()));
            entity.setVendor(defaultIfBlank(request.vendor(), entity.getVendor()));
            entity.setDescription(defaultIfBlank(request.description(), entity.getDescription()));
            entity.setLogoText(resolveLogoText(request.logoText(), request.name()));
        }
        entity.setAuthType(authType);
        entity.setAuthorizeUrl(trimToNull(request.authorizeUrl()));
        entity.setTokenUrl(trimToNull(request.tokenUrl()));
        entity.setDefaultScopes(defaultIfBlank(request.defaultScopes(), entity.getDefaultScopes()));
        entity.setToolTemplate(defaultIfBlank(request.toolTemplate(), entity.getToolTemplate()));
        entity.setUpdatedAt(LocalDateTime.now());
        connectorRepository.save(entity);
        auditService.success("编辑连接器", entity.getName(), "连接器", "code=" + entity.getCode());
        return toView(entity, ActorContext.get());
    }

    /** 删除连接器：内置连接器与已授权连接器都不允许直接删除 */
    @Transactional
    public void remove(String id) {
        ConnectorEntity entity = require(id);
        if (entity.isBuiltin()) {
            throw BizException.conflict("内置连接器不允许删除");
        }
        boolean authorized = authRepository
                .findByTenantIdAndOwnerOrderByUpdatedAtDesc(entity.getTenantId(), ActorContext.get()).stream()
                .anyMatch(a -> a.getConnectorId().equals(entity.getId())
                        && ConnectorAuthEntity.STATUS_OK.equals(a.getStatus()));
        if (authorized) {
            throw BizException.conflict("该连接器已有授权，请先停用并撤销授权后再删除");
        }
        connectorRepository.delete(entity);
        auditService.success("删除连接器", entity.getName(), "连接器", "code=" + entity.getCode());
    }

    /** 编码统一小写，只保留字母、数字、下划线、连字符 */
    private String normalizeCode(String raw) {
        String value = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9_-]", "_");
        if (value.isEmpty() || value.length() > 60) {
            throw BizException.badRequest("连接器编码需为 1-60 位字母、数字、下划线或连字符");
        }
        return value;
    }

    private String normalizeAuthType(String raw) {
        String value = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (!AUTH_OAUTH.equals(value) && !AUTH_APIKEY.equals(value)) {
            throw BizException.badRequest("授权方式仅支持 oauth2 或 apikey");
        }
        return value;
    }

    /** OAuth2 未填授权地址时如实提示：否则前端会误以为能走 OAuth 而实际必然降级 */
    private void validateAuthConfig(String authType, String authorizeUrl, String tokenUrl) {
        if (AUTH_OAUTH.equals(authType) && !hasText(authorizeUrl)) {
            throw BizException.badRequest("OAuth2 授权方式必须填写授权地址；"
                    + "若该应用只提供密钥，请把授权方式改为 API Key");
        }
        if (hasText(authorizeUrl) && !isHttpUrl(authorizeUrl)) {
            throw BizException.badRequest("授权地址必须是 http/https 链接");
        }
        if (hasText(tokenUrl) && !isHttpUrl(tokenUrl)) {
            throw BizException.badRequest("Token 地址必须是 http/https 链接");
        }
    }

    private boolean isHttpUrl(String value) {
        String v = value.trim();
        return v.startsWith("http://") || v.startsWith("https://");
    }

    private String trimToNull(String value) {
        return hasText(value) ? value.trim() : null;
    }

    /** 卡片图标：优先用传入文字，否则取名称首字 */
    private String resolveLogoText(String logoText, String name) {
        if (hasText(logoText)) {
            String v = logoText.trim();
            return v.length() > 2 ? v.substring(0, 2) : v;
        }
        return hasText(name) ? name.trim().substring(0, 1) : "连";
    }

    /* ============================================================
     * 目录统计（O8 开发者生态维度）
     * ============================================================ */

    @Transactional(readOnly = true)
    public ConnectorDtos.StatsView stats() {
        String tenantId = tenantScope.currentTenantId();
        List<ConnectorEntity> all = connectorRepository.findByTenantIdOrderByCategoryAscNameAsc(tenantId);
        int online = 0;
        int builtin = 0;
        int highRisk = 0;
        for (ConnectorEntity entity : all) {
            if ("已上架".equals(entity.getStatus())) {
                online++;
            }
            if (entity.isBuiltin()) {
                builtin++;
            }
            if ("高风险".equals(entity.getScanResult())) {
                highRisk++;
            }
        }
        int authorized = (int) authRepository
                .findByTenantIdAndOwnerOrderByUpdatedAtDesc(tenantId, ActorContext.get()).stream()
                .filter(a -> ConnectorAuthEntity.STATUS_OK.equals(a.getStatus()) && a.isEnabled())
                .count();
        return new ConnectorDtos.StatsView(all.size(), online, authorized, builtin, highRisk);
    }
}

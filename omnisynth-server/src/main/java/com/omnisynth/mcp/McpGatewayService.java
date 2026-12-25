package com.omnisynth.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.common.TenantQuotaService;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.governance.GovernanceService;
import com.omnisynth.secret.SecretProviderRouter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * MCP 网关服务（P2-C）。
 *
 * <p>作为企业系统能力的统一出口，网关承担五件事：</p>
 * <ol>
 *   <li>服务台账：注册、启停、工具清单；</li>
 *   <li>调用转发：按传输协议调用工具，统一 JSON-RPC 信封与错误口径；</li>
 *   <li>稳定性保护：单实例滑动窗口限流 + 连续失败熔断；</li>
 *   <li>凭证安全：只保存 secretRef（env: / prop:），响应中绝不回显；</li>
 *   <li>可观测：调用量、成功率、P95 与审计留痕。</li>
 * </ol>
 *
 * <p>演示环境约定：端点以 {@code mock://} 开头时返回内置成功响应，
 * 便于在没有真实企业系统的情况下跑通工作流；
 * 真实 HTTP 端点则通过 JDK HttpClient 发起 tools/call 调用。</p>
 */
@Service
public class McpGatewayService {

    private static final Logger log = LoggerFactory.getLogger(McpGatewayService.class);
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final McpServiceRepository serviceRepository;
    private final McpToolRepository toolRepository;
    private final AuditService auditService;
    private final OmniProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final SecretProviderRouter secretProviderRouter;
    private final McpSchemaValidator schemaValidator;
    private final com.omnisynth.wecom.WeComClient weComClient;
    private final com.omnisynth.common.TenantScope tenantScope;
    private final GovernanceService governanceService;
    private final TenantQuotaService tenantQuotaService;
    /** M14 治理口径的严格参数校验：不合规参数拒绝执行并返回结构化错误（T-M14-04） */
    private final ToolParamValidator toolParamValidator;
    /** 平台内置知识库 MCP 服务：进程内执行，不经过 HTTP 转发（T-KB-11） */
    private final KnowledgeMcpServer knowledgeMcpServer;

    /** 滑动窗口限流数据：服务 ID → 最近 1 秒的调用时间戳 */
    private final ConcurrentHashMap<String, Deque<Long>> rateWindows = new ConcurrentHashMap<>();
    /** 熔断状态：服务 ID → 连续失败次数与熔断截止时间 */
    private final ConcurrentHashMap<String, Breaker> breakers = new ConcurrentHashMap<>();
    /** 统计更新锁：避免并发调用把累计指标写回旧值 */
    private final ConcurrentHashMap<String, Object> locks = new ConcurrentHashMap<>();

    public McpGatewayService(McpServiceRepository serviceRepository,
                             McpToolRepository toolRepository,
                             AuditService auditService,
                             OmniProperties properties,
                             ObjectMapper objectMapper,
                             SecretProviderRouter secretProviderRouter,
                             McpSchemaValidator schemaValidator,
                             com.omnisynth.wecom.WeComClient weComClient,
                             com.omnisynth.common.TenantScope tenantScope,
                             GovernanceService governanceService,
                             TenantQuotaService tenantQuotaService,
                             ToolParamValidator toolParamValidator,
                             KnowledgeMcpServer knowledgeMcpServer) {
        this.serviceRepository = serviceRepository;
        this.toolRepository = toolRepository;
        this.auditService = auditService;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.secretProviderRouter = secretProviderRouter;
        this.schemaValidator = schemaValidator;
        this.weComClient = weComClient;
        this.tenantScope = tenantScope;
        this.governanceService = governanceService;
        this.tenantQuotaService = tenantQuotaService;
        this.toolParamValidator = toolParamValidator;
        this.knowledgeMcpServer = knowledgeMcpServer;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.getMcp().getCallTimeoutMs()))
                .build();
    }

    /* ============================================================
     * 服务台账
     * ============================================================ */

    @Transactional(readOnly = true)
    public List<McpDtos.ServiceView> listServices() {
        return serviceRepository.findAllByOrderByUpdatedAtDesc().stream()
                .filter(s -> tenantScope.canAccess(s.getTenantId()))
                .map(this::toServiceView).toList();
    }

    @Transactional(readOnly = true)
    public McpDtos.ServiceView detail(String id) {
        return toServiceView(require(id));
    }

    /**
     * 注册服务。
     *
     * <p>新注册服务默认进入「调试中」，不会立即被工作流引用；
     * 同时生成一个通用 invoke 工具，保证注册后可以马上在调试台验证连通性。</p>
     */
    @Transactional
    public McpDtos.ServiceView register(McpDtos.RegisterRequest request) {
        String name = request.name().trim();
        if (serviceRepository.existsByName(name)) {
            throw BizException.conflict("MCP 服务名称已存在：" + name);
        }
        String code = buildCode(name);
        McpServiceEntity entity = new McpServiceEntity();
        entity.setId(Ids.next("mcp"));
        entity.setName(name);
        entity.setCode(code);
        entity.setSystem(defaultIfBlank(request.system(), "其他"));
        entity.setSource("外部接入");
        entity.setTransport(defaultIfBlank(request.transport(), "Streamable HTTP"));
        entity.setAuth(defaultIfBlank(request.auth(), "API Key"));
        entity.setEndpoint(defaultIfBlank(request.endpoint(), "mock://" + code));
        entity.setSecretRef(defaultIfBlank(request.secretRef(), "env:OMNI_MCP_" + code.toUpperCase(Locale.ROOT)));
        entity.setDescription(defaultIfBlank(request.description(), "新注册服务，待完成安全评审与连通性测试"));
        entity.setStatus("调试中");
        entity.setOwner(com.omnisynth.common.ActorContext.get());
        entity.setCalls(0);
        entity.setSuccessRate(0);
        entity.setP95(0);
        entity.setTenantId(tenantScope.currentTenantId());
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        serviceRepository.save(entity);

        // 默认工具：注册后立即可调试，真实工具由服务端 tools/list 同步
        seedTool(entity.getId(), "invoke", "通用调用入口（演示环境）", "POST", "{}");
        entity.setToolCount((int) toolRepository.countByServiceId(entity.getId()));
        serviceRepository.save(entity);

        auditService.success("注册 MCP 服务", entity.getName(), "MCP服务",
                entity.getSystem() + " · " + entity.getTransport());
        return toServiceView(entity);
    }

    /** 更新服务配置：接入阶段可反复修改端点与鉴权信息 */
    @Transactional
    public McpDtos.ServiceView update(String id, McpDtos.UpdateRequest request) {
        McpServiceEntity entity = require(id);
        if (request == null) {
            throw BizException.badRequest("更新内容不能为空");
        }
        if (request.name() != null && !request.name().isBlank()
                && !request.name().trim().equals(entity.getName())) {
            String name = request.name().trim();
            if (serviceRepository.existsByName(name)) {
                throw BizException.conflict("MCP 服务名称已存在：" + name);
            }
            entity.setName(name);
        }
        if (request.system() != null && !request.system().isBlank()) {
            entity.setSystem(request.system().trim());
        }
        if (request.transport() != null && !request.transport().isBlank()) {
            if (!List.of("Streamable HTTP", "SSE", "stdio").contains(request.transport())) {
                throw BizException.badRequest("不支持的传输协议：" + request.transport());
            }
            entity.setTransport(request.transport());
        }
        if (request.auth() != null && !request.auth().isBlank()) {
            if (!List.of("OAuth2", "API Key", "mTLS").contains(request.auth())) {
                throw BizException.badRequest("不支持的鉴权方式：" + request.auth());
            }
            entity.setAuth(request.auth());
        }
        if (request.endpoint() != null) {
            entity.setEndpoint(request.endpoint().trim());
        }
        if (request.secretRef() != null) {
            entity.setSecretRef(request.secretRef().trim());
        }
        if (request.description() != null) {
            entity.setDescription(request.description().trim());
        }
        entity.setUpdatedAt(LocalDateTime.now());
        serviceRepository.save(entity);
        auditService.success("更新 MCP 服务", entity.getName(), "MCP服务",
                entity.getSystem() + " · " + entity.getEndpoint());
        return toServiceView(entity);
    }

    /** 删除服务：已上架服务必须先下架，防止工作流引用失效 */
    @Transactional
    public List<McpDtos.ServiceView> delete(String id) {
        McpServiceEntity entity = require(id);
        if ("已上架".equals(entity.getStatus())) {
            throw BizException.conflict("服务已上架，请先下架后再删除");
        }
        toolRepository.deleteByServiceId(id);
        serviceRepository.delete(entity);
        auditService.success("删除 MCP 服务", entity.getName(), "MCP服务", entity.getSystem());
        return listServices();
    }

    /** 启停服务：已上架后工作流才能引用；已下架拒绝调用 */
    @Transactional
    public McpDtos.ServiceView updateStatus(String id, String status) {
        if (!List.of("已上架", "调试中", "已下架").contains(status)) {
            throw BizException.badRequest("不支持的状态：" + status);
        }
        McpServiceEntity entity = require(id);
        entity.setStatus(status);
        entity.setUpdatedAt(LocalDateTime.now());
        serviceRepository.save(entity);
        auditService.success("变更 MCP 服务状态", entity.getName(), "MCP服务", status);
        return toServiceView(entity);
    }

    /** 工具清单 */
    @Transactional(readOnly = true)
    public List<McpDtos.ToolView> listTools(String serviceId) {
        require(serviceId);
        return toolRepository.findByServiceIdOrderByNameAsc(serviceId).stream().map(this::toToolView).toList();
    }

    /** 手动登记工具：服务端 tools/list 不可用时，开发者按契约填写工具定义 */
    @Transactional
    public McpDtos.ToolView addTool(String serviceId, McpDtos.ToolRequest request) {
        McpServiceEntity service = require(serviceId);
        if (request == null || request.name() == null || request.name().isBlank()) {
            throw BizException.badRequest("工具名称不能为空");
        }
        String name = request.name().trim();
        if (toolRepository.findByServiceIdAndName(serviceId, name).isPresent()) {
            throw BizException.conflict("工具已存在：" + name);
        }
        String sample = request.sample() == null || request.sample().isBlank() ? "{}" : request.sample().trim();
        String schema = request.inputSchema() == null || request.inputSchema().isBlank()
                ? schemaValidator.inferSchema(sample) : request.inputSchema().trim();

        McpToolEntity tool = new McpToolEntity();
        tool.setId(Ids.next("tool"));
        tool.setServiceId(serviceId);
        tool.setName(name);
        tool.setDescription(defaultIfBlank(request.description(), "开发者登记工具"));
        tool.setMethod(defaultIfBlank(request.method(), "POST"));
        tool.setSampleJson(sample);
        tool.setInputSchema(schema);
        tool.setEnabled(request.enabled() == null || request.enabled());
        toolRepository.save(tool);
        refreshToolCount(serviceId);
        auditService.success("登记 MCP 工具", service.getName(), "MCP服务", name);
        return toToolView(tool);
    }

    /** 编辑工具：名称变更需保持服务内唯一，Schema 留空时按示例参数重新推断 */
    @Transactional
    public McpDtos.ToolView updateTool(String serviceId, String toolId, McpDtos.ToolRequest request) {
        McpServiceEntity service = require(serviceId);
        McpToolEntity tool = toolRepository.findById(toolId)
                .filter(item -> serviceId.equals(item.getServiceId()))
                .orElseThrow(() -> BizException.notFound("工具不存在：" + toolId));
        if (request == null) {
            throw BizException.badRequest("更新内容不能为空");
        }
        if (request.name() != null && !request.name().isBlank()
                && !request.name().trim().equals(tool.getName())) {
            String name = request.name().trim();
            if (toolRepository.findByServiceIdAndName(serviceId, name).isPresent()) {
                throw BizException.conflict("工具已存在：" + name);
            }
            tool.setName(name);
        }
        if (request.description() != null) {
            tool.setDescription(request.description().trim());
        }
        if (request.method() != null && !request.method().isBlank()) {
            tool.setMethod(request.method().trim());
        }
        if (request.sample() != null) {
            String sample = request.sample().isBlank() ? "{}" : request.sample().trim();
            tool.setSampleJson(sample);
        }
        String schema = request.inputSchema();
        tool.setInputSchema(schema == null || schema.isBlank()
                ? schemaValidator.inferSchema(tool.getSampleJson()) : schema.trim());
        if (request.enabled() != null) {
            tool.setEnabled(request.enabled());
        }
        toolRepository.save(tool);
        refreshToolCount(serviceId);
        auditService.success("编辑 MCP 工具", service.getName(), "MCP服务", tool.getName());
        return toToolView(tool);
    }

    /** 删除工具：清理后回写服务工具数量 */
    @Transactional
    public List<McpDtos.ToolView> deleteTool(String serviceId, String toolId) {
        McpServiceEntity service = require(serviceId);
        McpToolEntity tool = toolRepository.findById(toolId)
                .filter(item -> serviceId.equals(item.getServiceId()))
                .orElseThrow(() -> BizException.notFound("工具不存在：" + toolId));
        toolRepository.delete(tool);
        refreshToolCount(serviceId);
        auditService.success("删除 MCP 工具", service.getName(), "MCP服务", tool.getName());
        return listTools(serviceId);
    }

    /**
     * 从真实 MCP 服务端同步 tools/list。
     *
     * <p>仅支持真实 HTTP 端点；mock 端点没有工具定义，返回明确的配置错误。
     * 同步时按工具名幂等 upsert，已存在的工具更新描述与 Schema，不删除本地工具。</p>
     */
    public List<McpDtos.ToolView> syncTools(String serviceId) {
        McpServiceEntity service = require(serviceId);
        String endpoint = service.getEndpoint();
        boolean mock = endpoint == null || endpoint.isBlank()
                || endpoint.startsWith("mock://")
                || !properties.getMcp().isAllowRealCalls();
        if (mock) {
            throw BizException.conflict("当前为 mock 端点或未开启真实调用，无法同步工具清单");
        }
        validateEndpoint(endpoint);
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("jsonrpc", "2.0");
        envelope.put("id", Ids.next("tools"));
        envelope.put("method", "tools/list");
        envelope.put("params", Map.of());
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(endpoint))
                    .timeout(Duration.ofMillis(properties.getMcp().getCallTimeoutMs()))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(
                            objectMapper.writeValueAsString(envelope), StandardCharsets.UTF_8));
            applyAuthHeader(builder, service);
            HttpResponse<String> response = httpClient.send(builder.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 400) {
                throw new BizException(502, "服务端返回 HTTP " + response.statusCode());
            }
            JsonNode root = objectMapper.readTree(response.body());
            if (root.hasNonNull("error")) {
                throw new BizException(502, "服务端返回错误：" + root.get("error"));
            }
            JsonNode tools = root.path("result").path("tools");
            if (!tools.isArray()) {
                tools = root.path("tools");
            }
            if (!tools.isArray() || tools.isEmpty()) {
                throw new BizException(502, "服务端未返回工具定义（result.tools 为空）");
            }
            int synced = 0;
            for (JsonNode node : tools) {
                String name = node.path("name").asText("");
                if (name.isBlank()) {
                    continue;
                }
                McpToolEntity tool = toolRepository.findByServiceIdAndName(serviceId, name)
                        .orElseGet(() -> {
                            McpToolEntity created = new McpToolEntity();
                            created.setId(Ids.next("tool"));
                            created.setServiceId(serviceId);
                            created.setName(name);
                            created.setMethod("POST");
                            created.setSampleJson("{}");
                            created.setEnabled(true);
                            return created;
                        });
                tool.setDescription(node.path("description").asText(""));
                JsonNode schema = node.path("inputSchema");
                tool.setInputSchema(schema.isMissingNode() || schema.isNull()
                        ? "{\"type\":\"object\"}" : objectMapper.writeValueAsString(schema));
                toolRepository.save(tool);
                synced++;
            }
            refreshToolCount(serviceId);
            auditService.success("同步 MCP 工具", service.getName(), "MCP服务", "同步 " + synced + " 个工具");
            return listTools(serviceId);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(502, "同步工具清单失败：" + e.getMessage());
        }
    }

    /** 维护服务工具数量，列表与统计直接读取 */
    private void refreshToolCount(String serviceId) {
        serviceRepository.findById(serviceId).ifPresent(service -> {
            service.setToolCount((int) toolRepository.countByServiceId(serviceId));
            service.setUpdatedAt(LocalDateTime.now());
            serviceRepository.save(service);
        });
    }

    /** 网关总览指标 */
    @Transactional(readOnly = true)
    public McpDtos.StatsView stats() {
        List<McpServiceEntity> services = serviceRepository.findAll();
        int online = (int) services.stream().filter(s -> "已上架".equals(s.getStatus())).count();
        int tools = services.stream().mapToInt(McpServiceEntity::getToolCount).sum();
        long calls = services.stream().mapToLong(McpServiceEntity::getCalls).sum();
        double avgSuccess = services.isEmpty() ? 0
                : services.stream().mapToDouble(McpServiceEntity::getSuccessRate).average().orElse(0);
        long avgP95 = services.isEmpty() ? 0
                : (long) services.stream().mapToLong(McpServiceEntity::getP95).average().orElse(0);
        return new McpDtos.StatsView(services.size(), online, tools, calls,
                Math.round(avgSuccess * 10) / 10.0, avgP95);
    }

    /* ============================================================
     * 健康检查
     * ============================================================ */

    /**
     * 手动体检：验证服务端点连通性并回写健康状态。
     *
     * <p>mock 端点直接判定健康；真实端点发送 JSON-RPC {@code ping}，
     * HTTP 状态码小于 500 即视为端点可达。检查结果同时用于前端状态列
     * 与定时巡检，只有状态发生翻转时才写审计，避免巡检刷屏。</p>
     */
    public McpDtos.HealthView checkHealth(String id) {
        McpServiceEntity service = require(id);
        String previous = service.getHealthStatus();
        long start = System.currentTimeMillis();
        boolean ok;
        String message;
        String endpoint = service.getEndpoint();
        boolean builtin = KnowledgeMcpServer.supports(service);
        boolean mock = builtin || endpoint == null || endpoint.isBlank()
                || endpoint.startsWith("mock://")
                || !properties.getMcp().isAllowRealCalls();
        try {
            if (mock) {
                ok = true;
                message = builtin ? "平台内置服务，进程内直连" : "演示端点连通正常";
            } else {
                validateEndpoint(endpoint);
                StringBuilder detail = new StringBuilder();
                ok = pingEndpoint(service, endpoint, detail);
                message = detail.toString();
            }
        } catch (BizException e) {
            ok = false;
            message = e.getMessage();
        } catch (Exception e) {
            ok = false;
            message = "健康检查失败：" + e.getMessage();
        }
        long latency = System.currentTimeMillis() - start;
        service.setHealthStatus(ok ? "健康" : "异常");
        service.setHealthLatency(latency);
        service.setLastHealthAt(LocalDateTime.now());
        // 不刷新 updatedAt：健康巡检不应影响台账「按更新时间排序」的稳定性
        serviceRepository.save(service);

        // 仅状态翻转时留痕：定时巡检不会产生重复审计
        if (ok && !"健康".equals(previous)) {
            auditService.success("MCP 健康检查恢复", service.getName(), "MCP服务", message);
        } else if (!ok && !"异常".equals(previous)) {
            auditService.record("MCP 健康检查异常", service.getName(), "MCP服务", "失败", message);
        }
        String checkedAt = LocalDateTime.now().format(TIME_FMT);
        return new McpDtos.HealthView(id, ok, service.getHealthStatus(), latency, message, checkedAt);
    }

    /**
     * 定时健康巡检：只检查「已上架」服务，避免为草稿服务产生无意义请求。
     *
     * <p>间隔与开关由配置控制；单次巡检失败不影响其他服务。</p>
     */
    @Scheduled(fixedDelayString = "${omnisynth.mcp.health-interval-ms:60000}",
            initialDelayString = "${omnisynth.mcp.health-initial-delay-ms:15000}")
    public void scheduledHealthCheck() {
        if (!properties.getMcp().isHealthCheckEnabled()) {
            return;
        }
        for (McpServiceEntity service : serviceRepository.findAllByOrderByUpdatedAtDesc()) {
            if (!"已上架".equals(service.getStatus())) {
                continue;
            }
            try {
                checkHealth(service.getId());
            } catch (Exception e) {
                log.warn("MCP 健康巡检失败：{} · {}", service.getName(), e.getMessage());
            }
        }
    }

    /** 真实端点探活：发送协议层 ping，状态码 < 500 视为可达 */
    private boolean pingEndpoint(McpServiceEntity service, String endpoint, StringBuilder detail) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("jsonrpc", "2.0");
        envelope.put("id", Ids.next("health"));
        envelope.put("method", "ping");
        envelope.put("params", Map.of());
        try {
            String body = objectMapper.writeValueAsString(envelope);
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(endpoint))
                    .timeout(Duration.ofMillis(Math.min(5000,
                            Math.max(1000, properties.getMcp().getCallTimeoutMs()))))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
            applyAuthHeader(builder, service);
            HttpResponse<String> response = httpClient.send(builder.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            detail.append("HTTP ").append(response.statusCode());
            return response.statusCode() < 500;
        } catch (Exception e) {
            detail.append(e.getMessage() == null ? "连接失败" : e.getMessage());
            return false;
        }
    }

    /* ============================================================
     * 工具调用
     * ============================================================ */

    /**
     * 调试台调用：允许「调试中」服务，便于接入阶段验证。
     */
    public McpDtos.InvokeResult invoke(String serviceId, McpDtos.InvokeRequest request, boolean allowDraft) {
        McpServiceEntity service = require(serviceId);
        if (request == null || request.tool() == null || request.tool().isBlank()) {
            throw BizException.badRequest("缺少工具名称");
        }
        McpToolEntity tool = toolRepository.findByServiceIdAndName(serviceId, request.tool())
                .orElseThrow(() -> BizException.notFound("工具不存在：" + request.tool()));
        if (!tool.isEnabled()) {
            throw BizException.badRequest("工具已停用：" + tool.getName());
        }
        Map<String, Object> params = request.params() == null ? Map.of() : request.params();
        return doInvoke(service, tool, params, allowDraft);
    }

    /**
     * 平台 MCP 服务端入口（T-KB-11）：标准 JSON-RPC 2.0。
     *
     * <p>外部 IDE / Agent 以 Streamable HTTP 方式接入
     * {@code POST /api/v1/mcp/services/{id}/rpc}，支持 {@code initialize}、
     * {@code tools/list} 与 {@code tools/call}。调用沿用网关的鉴权、参数校验、
     * 限流熔断、配额计量与审计链路，调用记录统一进入「调用 MCP 工具」审计。</p>
     */
    public Map<String, Object> handleRpc(String serviceId, Map<String, Object> body) {
        Object id = body == null ? null : body.get("id");
        String method = body == null || body.get("method") == null
                ? "" : String.valueOf(body.get("method"));
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("jsonrpc", "2.0");
        if (id != null) {
            response.put("id", id);
        }
        try {
            McpServiceEntity service = require(serviceId);
            Object result;
            if ("initialize".equals(method)) {
                result = Map.of(
                        "protocolVersion", "2024-11-05",
                        "capabilities", Map.of("tools", Map.of()),
                        "serverInfo", Map.of("name", service.getName(), "version", "1.0.0"));
            } else if ("tools/list".equals(method)) {
                List<Map<String, Object>> tools = new ArrayList<>();
                for (McpToolEntity tool : toolRepository.findByServiceIdOrderByNameAsc(serviceId)) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("name", tool.getName());
                    item.put("description", tool.getDescription());
                    item.put("inputSchema", parseSample(tool.getInputSchema()));
                    tools.add(item);
                }
                result = Map.of("tools", tools);
            } else if ("tools/call".equals(method)) {
                result = rpcToolsCall(service, body);
            } else if ("notifications/initialized".equals(method) || "ping".equals(method)) {
                result = Map.of();
            } else {
                response.put("error", Map.of("code", -32601, "message", "不支持的方法：" + method));
                return response;
            }
            response.put("result", result);
        } catch (BizException e) {
            response.put("error", Map.of("code", -32000, "message", e.getMessage()));
        } catch (Exception e) {
            log.warn("平台 MCP 端点调用异常：{} {}", method, e.getMessage());
            response.put("error", Map.of("code", -32603, "message", "服务端异常：" + e.getMessage()));
        }
        return response;
    }

    /** JSON-RPC tools/call：解析 params.name / params.arguments 后复用统一调用主流程 */
    @SuppressWarnings("unchecked")
    private Object rpcToolsCall(McpServiceEntity service, Map<String, Object> body) {
        Object paramsNode = body.get("params");
        if (!(paramsNode instanceof Map<?, ?> rawParams)) {
            throw BizException.badRequest("tools/call 缺少 params");
        }
        String toolName = rawParams.get("name") == null ? "" : String.valueOf(rawParams.get("name"));
        if (toolName.isBlank()) {
            throw BizException.badRequest("tools/call 缺少工具名称");
        }
        Map<String, Object> args = rawParams.get("arguments") instanceof Map<?, ?> rawArgs
                ? new LinkedHashMap<>((Map<String, Object>) rawArgs) : new LinkedHashMap<>();
        McpToolEntity tool = toolRepository.findByServiceIdAndName(service.getId(), toolName)
                .orElseThrow(() -> BizException.notFound("工具不存在：" + toolName));
        if (!tool.isEnabled()) {
            throw BizException.badRequest("工具已停用：" + toolName);
        }
        return doInvoke(service, tool, args, false).result();
    }

    /**
     * 运行引擎调用：根据 tool 节点配置解析服务与工具。
     *
     * <p>支持两种写法：</p>
     * <ul>
     *   <li>service = "meeting.getReceiptStatus"（编码.工具名）；</li>
     *   <li>service = "meeting" 且 tool = "getReceiptStatus"。</li>
     * </ul>
     * 仅允许调用「已上架」服务，避免草稿流程误触生产系统。
     */
    public McpDtos.InvokeResult invokeByRef(String serviceRef, String toolName, Map<String, Object> params) {
        if (serviceRef == null || serviceRef.isBlank()) {
            throw BizException.badRequest("tool 节点缺少 service 配置");
        }
        String identifier = serviceRef.trim();
        String tool = toolName == null ? "" : toolName.trim();
        int dot = identifier.indexOf('.');
        if (tool.isBlank() && dot > 0 && dot < identifier.length() - 1) {
            tool = identifier.substring(dot + 1);
            identifier = identifier.substring(0, dot);
        }
        if (tool.isBlank()) {
            throw BizException.badRequest("tool 节点缺少工具名，例如 meeting.getReceiptStatus");
        }
        final String serviceIdentifier = identifier;
        final String resolvedTool = tool;
        McpServiceEntity service = serviceRepository.findById(serviceIdentifier)
                .or(() -> serviceRepository.findByCode(serviceIdentifier))
                .orElseThrow(() -> BizException.notFound("MCP 服务不存在：" + serviceIdentifier));
        McpToolEntity toolEntity = toolRepository.findByServiceIdAndName(service.getId(), resolvedTool)
                .orElseThrow(() -> BizException.notFound("MCP 工具不存在：" + serviceIdentifier + "." + resolvedTool));
        if (!toolEntity.isEnabled()) {
            throw BizException.badRequest("工具已停用：" + toolEntity.getName());
        }
        return doInvoke(service, toolEntity, params == null ? Map.of() : params, false);
    }

    /** 调用主流程：状态校验 → 参数校验 → 限流 → 熔断 → 转发 → 统计与审计 */
    private McpDtos.InvokeResult doInvoke(McpServiceEntity service, McpToolEntity toolEntity,
                                          Map<String, Object> params, boolean allowDraft) {
        boolean published = "已上架".equals(service.getStatus());
        if (!published && !(allowDraft && "调试中".equals(service.getStatus()))) {
            throw BizException.conflict("服务当前状态为「" + service.getStatus() + "」，不可调用");
        }
        // 准入：先限制参数体积，再按工具 Schema 校验必填项与类型，脏参数不进入下游
        enforceParamSize(params);
        schemaValidator.validate(toolEntity.getInputSchema(), params);
        // M14 严格 Schema 校验（enum / 范围 / 长度 / pattern / items）：不合规直接返回结构化错误
        toolParamValidator.require(toolEntity.getName(), toolEntity.getInputSchema(), params);
        // 运行时治理：对调用入参做敏感词与数据分级策略检查，违规抛错中断本次调用
        governanceService.enforceRuntime("MCP工具调用", paramsText(params));
        String tool = toolEntity.getName();
        enforceRateLimit(service.getId());
        enforceBreaker(service.getId());
        // 计量与配额：先过租户配额再真正调用；计数在前，后续调用失败不回滚（一次调用即一次计量）
        tenantQuotaService.consume();

        String traceId = Ids.next("trace");
        long start = System.currentTimeMillis();
        try {
            Object result = call(service, tool, params, traceId);
            long latency = System.currentTimeMillis() - start;
            recordOutcome(service, true, latency);
            auditService.success("调用 MCP 工具", service.getName(), "MCP服务",
                    tool + " · " + latency + "ms · " + traceId);
            return new McpDtos.InvokeResult(service.getId(), service.getName(), tool,
                    service.getTransport(), true, latency, result, null, traceId);
        } catch (BizException e) {
            long latency = System.currentTimeMillis() - start;
            recordOutcome(service, false, latency);
            auditService.record("调用 MCP 工具失败", service.getName(), "MCP服务", "失败",
                    tool + " · " + e.getMessage() + " · " + traceId);
            throw e;
        } catch (Exception e) {
            long latency = System.currentTimeMillis() - start;
            recordOutcome(service, false, latency);
            log.warn("MCP 调用异常：{} {} {}", service.getName(), tool, e.getMessage());
            auditService.record("调用 MCP 工具失败", service.getName(), "MCP服务", "失败",
                    tool + " · " + e.getMessage() + " · " + traceId);
            throw new BizException(502, "MCP 工具调用失败：" + e.getMessage());
        }
    }

    /** 按传输协议转发：stdio / SSE / Streamable HTTP 三种传输统一 JSON-RPC 信封 */
    private Object call(McpServiceEntity service, String tool, Map<String, Object> params, String traceId) throws Exception {
        // 平台内置服务（T-KB-11）：进程内直连知识库检索实现，不走 HTTP 转发
        if (KnowledgeMcpServer.supports(service)) {
            return knowledgeMcpServer.call(tool, params);
        }
        String transport = service.getTransport() == null ? "Streamable HTTP" : service.getTransport();
        if ("stdio".equalsIgnoreCase(transport)) {
            return realStdioCall(service, tool, params, traceId);
        }
        if ("SSE".equalsIgnoreCase(transport)) {
            return realSseCall(service, tool, params, traceId);
        }
        // 企业微信走应用 API 直连，不使用 MCP 端点
        if ("wecom".equalsIgnoreCase(service.getCode())) {
            return callWeCom(service, tool, params, traceId);
        }
        String endpoint = service.getEndpoint();
        boolean mock = endpoint == null || endpoint.isBlank()
                || endpoint.startsWith("mock://")
                || !properties.getMcp().isAllowRealCalls();
        if (mock) {
            return mockResult(service, tool, params, traceId);
        }
        return realCall(service, tool, params, traceId);
    }

    /**
     * SSE 传输调用（T-M16-12）。
     *
     * <p>兼容旧版 MCP 的 HTTP+SSE 形态：先 GET 端点接收 {@code endpoint} 事件拿到消息地址，
     * 再向该地址 POST JSON-RPC，响应由同一条 SSE 流的 {@code message} 事件返回。
     * 因为响应与请求在同一连接上，这里用 JDK HttpClient 的流式 BodyHandler 逐行读取，
     * 读到匹配 id 的响应即刻返回并关闭流，避免长连接挂住工作流线程。</p>
     */
    private Object realSseCall(McpServiceEntity service, String tool, Map<String, Object> params,
                               String traceId) throws Exception {
        String endpoint = service.getEndpoint();
        if (endpoint == null || endpoint.isBlank() || endpoint.startsWith("mock://")
                || !properties.getMcp().isAllowRealCalls()) {
            return mockResult(service, tool, params, traceId);
        }
        validateEndpoint(endpoint);
        int timeout = Math.max(1000, properties.getMcp().getCallTimeoutMs());
        int endpointTimeout = Math.max(500, properties.getMcp().getSseEndpointTimeoutMs());

        HttpRequest.Builder streamBuilder = HttpRequest.newBuilder(URI.create(endpoint))
                .timeout(Duration.ofMillis(timeout))
                .header("Accept", "text/event-stream")
                .header("Cache-Control", "no-cache")
                .GET();
        applyAuthHeader(streamBuilder, service);

        HttpResponse<java.util.stream.Stream<String>> stream = httpClient.send(streamBuilder.build(),
                HttpResponse.BodyHandlers.ofLines());
        if (stream.statusCode() >= 400) {
            try {
                stream.body().close();
            } catch (Exception ignored) {
                // 关闭失败不影响错误上报
            }
            throw new BizException(502, "SSE 端点返回 HTTP " + stream.statusCode());
        }

        java.util.Iterator<String> lines = stream.body().iterator();
        String messageUrl = null;
        String event = "";
        StringBuilder data = new StringBuilder();
        long deadline = System.currentTimeMillis() + endpointTimeout;
        try {
            while (lines.hasNext()) {
                String line = lines.next();
                if (line.isEmpty()) {
                    // 空行代表一个事件结束
                    if ("endpoint".equals(event) && !data.isEmpty()) {
                        messageUrl = resolveSseMessageUrl(endpoint, data.toString().trim());
                    } else if (!"endpoint".equals(event) && !data.isEmpty()) {
                        // 部分服务端直接推 message 而没有 endpoint：无法回发请求，明确报错
                        throw new BizException(502, "SSE 端点未先返回 endpoint 事件：" + data);
                    }
                    event = "";
                    data.setLength(0);
                    if (messageUrl != null) {
                        break;
                    }
                } else if (line.startsWith("event:")) {
                    event = line.substring(6).trim();
                } else if (line.startsWith("data:")) {
                    if (!data.isEmpty()) {
                        data.append('\n');
                    }
                    data.append(line.substring(5).trim());
                }
                if (System.currentTimeMillis() > deadline) {
                    throw new BizException(504, "等待 SSE endpoint 事件超时（" + endpointTimeout + "ms）");
                }
            }
        } catch (BizException e) {
            stream.body().close();
            throw e;
        }
        if (messageUrl == null) {
            stream.body().close();
            throw new BizException(502, "SSE 端点未返回 endpoint 事件，无法提交 JSON-RPC 请求");
        }

        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("jsonrpc", "2.0");
        envelope.put("id", traceId);
        envelope.put("method", "tools/call");
        envelope.put("params", Map.of("name", tool, "arguments", params));
        String body = objectMapper.writeValueAsString(envelope);

        HttpRequest.Builder postBuilder = HttpRequest.newBuilder(URI.create(messageUrl))
                .timeout(Duration.ofMillis(timeout))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        applyAuthHeader(postBuilder, service);
        HttpResponse<String> posted = httpClient.send(postBuilder.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (posted.statusCode() >= 400) {
            stream.body().close();
            throw new BizException(502, "SSE 消息端点返回 HTTP " + posted.statusCode());
        }

        // 个别实现会直接在 POST 响应里返回结果；为空才回到流里读取
        String postedBody = posted.body() == null ? "" : posted.body().trim();
        if (!postedBody.isEmpty() && postedBody.startsWith("{")) {
            stream.body().close();
            return resultOf(postedBody);
        }

        JsonNode matched = null;
        String currentEvent = "";
        StringBuilder buffer = new StringBuilder();
        long messageDeadline = System.currentTimeMillis() + timeout;
        try {
            while (lines.hasNext()) {
                String line = lines.next();
                if (line.isEmpty()) {
                    if (!"endpoint".equals(currentEvent) && !buffer.isEmpty()) {
                        JsonNode node = tryReadTree(buffer.toString());
                        if (node != null && traceId.equals(node.path("id").asText())) {
                            matched = node;
                            break;
                        }
                    }
                    currentEvent = "";
                    buffer.setLength(0);
                } else if (line.startsWith("event:")) {
                    currentEvent = line.substring(6).trim();
                } else if (line.startsWith("data:")) {
                    if (!buffer.isEmpty()) {
                        buffer.append('\n');
                    }
                    buffer.append(line.substring(5).trim());
                }
                if (System.currentTimeMillis() > messageDeadline) {
                    throw new BizException(504, "等待 SSE 响应超时（" + timeout + "ms）");
                }
            }
        } finally {
            try {
                stream.body().close();
            } catch (Exception ignored) {
                // 流已结束或已关闭
            }
        }
        if (matched == null) {
            throw new BizException(502, "SSE 连接未返回匹配的 JSON-RPC 响应（id=" + traceId + "）");
        }
        if (matched.hasNonNull("error")) {
            throw new BizException(502, "下游返回错误：" + matched.get("error"));
        }
        JsonNode result = matched.get("result");
        return result == null ? objectMapper.convertValue(matched, Object.class)
                : objectMapper.convertValue(result, Object.class);
    }

    /** endpoint 事件的 URL 可能是相对路径，按 SSE 地址解析成绝对地址 */
    private String resolveSseMessageUrl(String streamEndpoint, String message) {
        try {
            URI base = URI.create(streamEndpoint);
            URI resolved = base.resolve(message);
            return resolved.toString();
        } catch (Exception e) {
            throw new BizException(502, "SSE endpoint 事件地址不合法：" + message);
        }
    }

    /**
     * stdio 传输调用（T-M16-13）。
     *
     * <p>相对 HTTP 传输，本机子进程属于更高危能力，因此设置三道闸门：</p>
     * <ol>
     *   <li>{@code omnisynth.mcp.allow-stdio} 默认关闭，必须显式开启；</li>
     *   <li>可执行程序必须命中 {@code stdio-allow-commands} 白名单（绝对路径精确匹配，或程序名匹配）；</li>
     *   <li>参数只作为 {@code tools/call} 的 arguments 通过 stdin 传入，不拼接进命令行，
     *       输出字节数超限或超时立即强制结束进程。</li>
     * </ol>
     * <p>端点格式：{@code stdio://<command>?arg=...}，例如
     * {@code stdio:///usr/local/bin/mcp-server?arg=--stdio}。</p>
     */
    private Object realStdioCall(McpServiceEntity service, String tool, Map<String, Object> params,
                                 String traceId) throws Exception {
        if (!properties.getMcp().isAllowStdio()) {
            throw new BizException(501, "stdio 传输未开启：请先设置 omnisynth.mcp.allow-stdio=true 并配置命令白名单");
        }
        String endpoint = service.getEndpoint();
        StdioCommand command = parseStdioEndpoint(endpoint);
        requireStdioAllowed(command.program());

        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("jsonrpc", "2.0");
        envelope.put("id", traceId);
        envelope.put("method", "tools/call");
        envelope.put("params", Map.of("name", tool, "arguments", params));
        String body = objectMapper.writeValueAsString(envelope);

        int timeout = Math.max(1000, properties.getMcp().getStdioTimeoutMs());
        int maxOutput = Math.max(4096, properties.getMcp().getStdioMaxOutputBytes());
        ProcessBuilder builder = new ProcessBuilder(command.asCommandLine());
        builder.redirectErrorStream(false);
        Process process = builder.start();
        try {
            try (java.io.Writer stdin = new java.io.OutputStreamWriter(
                    process.getOutputStream(), StandardCharsets.UTF_8)) {
                stdin.write(body);
                stdin.write('\n');
                stdin.flush();
            }
            // 半关闭 stdin 通知一次性服务端结束读取，长时间运行的服务端不受影响
            String output = readProcessOutput(process, timeout, maxOutput);
            if (process.isAlive()) {
                process.destroyForcibly();
            }
            JsonNode node = findJsonRpcResponse(output, traceId);
            if (node == null) {
                throw new BizException(502, "stdio 服务未返回匹配的 JSON-RPC 响应（id=" + traceId + "）");
            }
            if (node.hasNonNull("error")) {
                throw new BizException(502, "stdio 服务返回错误：" + node.get("error"));
            }
            JsonNode result = node.get("result");
            return result == null ? objectMapper.convertValue(node, Object.class)
                    : objectMapper.convertValue(result, Object.class);
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    /** 读取子进程 stdout：超时或超限都会中断并抛出明确错误 */
    private String readProcessOutput(Process process, int timeoutMs, int maxOutputBytes) throws Exception {
        StringBuilder output = new StringBuilder();
        long deadline = System.currentTimeMillis() + timeoutMs;
        try (java.io.BufferedReader reader = new java.io.BufferedReader(
                new java.io.InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                output.append(line).append('\n');
                if (output.length() > maxOutputBytes) {
                    throw new BizException(502, "stdio 输出超过上限（" + maxOutputBytes + " 字节），已强制终止");
                }
                if (System.currentTimeMillis() > deadline) {
                    throw new BizException(504, "stdio 调用超时（" + timeoutMs + "ms），已强制终止");
                }
            }
        } catch (java.io.IOException e) {
            // 进程被强制结束时读流会抛异常，交由调用方按是否已有结果判断
            log.debug("stdio 读取结束：{}", e.getMessage());
        }
        if (System.currentTimeMillis() > deadline && output.isEmpty()) {
            throw new BizException(504, "stdio 调用超时（" + timeoutMs + "ms）");
        }
        return output.toString();
    }

    /** 在逐行输出中定位 JSON-RPC 响应（服务端可能先打印日志） */
    private JsonNode findJsonRpcResponse(String output, String traceId) {
        JsonNode fallback = null;
        for (String line : output.split("\\R")) {
            JsonNode node = tryReadTree(line);
            if (node == null || node.isMissingNode()) {
                continue;
            }
            if (node.has("jsonrpc") || node.has("result") || node.has("error")) {
                if (fallback == null) {
                    fallback = node;
                }
                if (traceId.equals(node.path("id").asText())) {
                    return node;
                }
            }
        }
        return fallback;
    }

    private JsonNode tryReadTree(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String trimmed = text.trim();
        if (!trimmed.startsWith("{")) {
            return null;
        }
        try {
            return objectMapper.readTree(trimmed);
        } catch (Exception e) {
            return null;
        }
    }

    /** POST 响应体解析，复用与 HTTP 传输一致的错误口径 */
    private Object resultOf(String body) throws Exception {
        JsonNode root = objectMapper.readTree(body);
        if (root.hasNonNull("error")) {
            throw new BizException(502, "下游返回错误：" + root.get("error"));
        }
        JsonNode result = root.get("result");
        return result == null ? objectMapper.convertValue(root, Object.class)
                : objectMapper.convertValue(result, Object.class);
    }

    /** stdio 端点：stdio://<program>?arg=a&arg=b */
    private StdioCommand parseStdioEndpoint(String endpoint) {
        if (endpoint == null || !endpoint.startsWith("stdio://")) {
            throw BizException.badRequest("stdio 端点格式应为 stdio://<command>?arg=...：" + endpoint);
        }
        String rest = endpoint.substring("stdio://".length());
        int queryAt = rest.indexOf('?');
        String programPath = queryAt < 0 ? rest : rest.substring(0, queryAt);
        if (programPath.isBlank()) {
            throw BizException.badRequest("stdio 端点缺少可执行程序：" + endpoint);
        }
        List<String> args = new ArrayList<>();
        if (queryAt >= 0) {
            for (String pair : rest.substring(queryAt + 1).split("&")) {
                if (pair.isBlank()) {
                    continue;
                }
                int eq = pair.indexOf('=');
                if (eq < 0) {
                    args.add(java.net.URLDecoder.decode(pair, StandardCharsets.UTF_8));
                } else {
                    args.add(java.net.URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
                }
            }
        }
        return new StdioCommand(java.net.URLDecoder.decode(programPath, StandardCharsets.UTF_8), args);
    }

    /** 命令白名单校验：绝对路径精确匹配，或仅给程序名时匹配文件名 */
    private void requireStdioAllowed(String program) {
        String allowed = properties.getMcp().getStdioAllowCommands();
        if (allowed == null || allowed.isBlank()) {
            throw new BizException(403, "stdio 命令白名单为空，拒绝启动任何本地进程");
        }
        boolean matched = Arrays.stream(allowed.split(","))
                .map(String::trim)
                .filter(rule -> !rule.isBlank())
                .anyMatch(rule -> rule.equals(program)
                        || (!rule.contains("/") && !rule.contains("\\")
                        && rule.equalsIgnoreCase(fileName(program))));
        if (!matched) {
            throw new BizException(403, "stdio 可执行程序不在白名单：" + program);
        }
    }

    private String fileName(String program) {
        String normalized = program.replace('\\', '/');
        int slash = normalized.lastIndexOf('/');
        return slash < 0 ? normalized : normalized.substring(slash + 1);
    }

    /** stdio 启动命令载体 */
    private record StdioCommand(String program, List<String> args) {
        List<String> asCommandLine() {
            List<String> command = new ArrayList<>();
            command.add(program);
            command.addAll(args);
            return command;
        }
    }

    /**
     * 企业微信应用 API 直连。
     *
     * <p>支持文本 / Markdown 消息、成员信息与部门列表；未配置凭证时直接报错，
     * 不再返回「演示成功」，保证调用结果真实可信。</p>
     */
    private Object callWeCom(McpServiceEntity service, String tool, Map<String, Object> params, String traceId) {
        if (!weComClient.isConfigured()) {
            throw new BizException(503, "企业微信应用未配置，请设置 OMNI_WECOM_CORP_ID / "
                    + "OMNI_WECOM_AGENT_ID / OMNI_WECOM_SECRET");
        }
        Map<String, Object> raw;
        switch (tool) {
            case "send_text_message" -> raw = weComClient.sendText(
                    textParam(params, "to_user", "touser", "user"),
                    textParam(params, "content", "text"));
            case "send_markdown_message" -> raw = weComClient.sendMarkdown(
                    textParam(params, "to_user", "touser", "user"),
                    textParam(params, "content", "text"));
            case "get_user_info" -> raw = weComClient.getUser(
                    textParam(params, "user_id", "userid", "to_user"));
            case "list_departments" -> raw = weComClient.listDepartments();
            default -> throw new BizException(501, "企业微信应用 API 暂不支持工具「" + tool
                    + "」，当前仅开放应用消息与通讯录能力");
        }
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("type", "text");
        content.put("text", "企业微信「" + tool + "」调用成功");
        content.put("json", raw);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("content", List.of(content));
        result.put("isError", false);

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("jsonrpc", "2.0");
        root.put("id", traceId);
        root.put("mode", "wecom");
        root.put("result", result);
        return root;
    }

    /** 读取字符串参数，支持多个别名 */
    private String textParam(Map<String, Object> params, String... keys) {
        for (String key : keys) {
            Object value = params.get(key);
            if (value != null && !String.valueOf(value).isBlank()) {
                return String.valueOf(value);
            }
        }
        throw BizException.badRequest("参数缺失：" + String.join("/", keys));
    }

    /** 调用入参序列化为文本，供治理检查使用；序列化失败时回退字符串拼接 */
    private String paramsText(Map<String, Object> params) {
        try {
            return objectMapper.writeValueAsString(params);
        } catch (Exception e) {
            return String.valueOf(params);
        }
    }

    /** 内置演示响应：生成与真实 MCP 一致的 result.content 结构 */
    private Object mockResult(McpServiceEntity service, String tool, Map<String, Object> params, String traceId) {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("type", "text");
        content.put("text", "演示网关：服务「" + service.getName() + "」工具「" + tool + "」调用成功");
        content.put("json", params);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("content", List.of(content));
        result.put("isError", false);

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("jsonrpc", "2.0");
        root.put("id", traceId);
        root.put("mode", "mock");
        root.put("result", result);
        return root;
    }

    /** 真实 HTTP 调用：JSON-RPC tools/call，鉴权信息由密钥中心统一解析 */
    private Object realCall(McpServiceEntity service, String tool, Map<String, Object> params,
                            String traceId) throws Exception {
        // 准入：校验协议、主机白名单与私网限制，防止网关被当作内网探测跳板
        validateEndpoint(service.getEndpoint());
        String auth = service.getAuth() == null ? "API Key" : service.getAuth();
        if ("mTLS".equals(auth)) {
            throw new BizException(501, "mTLS 需在网关层配置客户端证书，当前演示环境未启用");
        }
        String secret = secretProviderRouter.resolve(service.getSecretRef());
        if (secret.isBlank()) {
            throw new BizException(500, "缺少凭证：请为 secretRef 配置环境变量或 Vault 路径后重试");
        }

        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("jsonrpc", "2.0");
        envelope.put("id", traceId);
        envelope.put("method", "tools/call");
        envelope.put("params", Map.of("name", tool, "arguments", params));
        String body = objectMapper.writeValueAsString(envelope);

        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(service.getEndpoint()))
                .timeout(Duration.ofMillis(properties.getMcp().getCallTimeoutMs()))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        if ("API Key".equals(auth)) {
            builder.header("X-API-Key", secret);
        } else {
            builder.header("Authorization", "Bearer " + secret);
        }

        HttpResponse<String> response = httpClient.send(builder.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() >= 400) {
            throw new BizException(502, "下游返回 HTTP " + response.statusCode());
        }
        JsonNode root = objectMapper.readTree(response.body());
        if (root.hasNonNull("error")) {
            throw new BizException(502, "下游返回错误：" + root.get("error").toString());
        }
        JsonNode result = root.get("result");
        return result == null ? objectMapper.convertValue(root, Object.class)
                : objectMapper.convertValue(result, Object.class);
    }

    /* ============================================================
     * 限流 / 熔断 / 统计
     * ============================================================ */

    /** 滑动窗口限流：单服务每秒最多 N 次，超出立即返回 429 */
    private void enforceRateLimit(String serviceId) {
        int limit = Math.max(1, properties.getMcp().getRateLimitPerSecond());
        long now = System.currentTimeMillis();
        Deque<Long> window = rateWindows.computeIfAbsent(serviceId, key -> new ConcurrentLinkedDeque<>());
        synchronized (window) {
            while (!window.isEmpty() && now - window.peekFirst() > 1000) {
                window.pollFirst();
            }
            if (window.size() >= limit) {
                throw new BizException(429, "调用过于频繁，请稍后重试（限流 " + limit + " 次/秒）");
            }
            window.addLast(now);
        }
    }

    /** 熔断检查：打开期间直接快速失败，避免拖垮工作流线程 */
    private void enforceBreaker(String serviceId) {
        Breaker breaker = breakers.computeIfAbsent(serviceId, key -> new Breaker());
        synchronized (breaker) {
            if (breaker.openUntil > System.currentTimeMillis()) {
                long seconds = Math.max(1, (breaker.openUntil - System.currentTimeMillis()) / 1000);
                throw new BizException(503, "服务已熔断，请 " + seconds + " 秒后重试");
            }
        }
    }

    /** 记录成功 / 失败：累计调用量，EWMA 更新成功率与 P95，并维护熔断计数 */
    private void recordOutcome(McpServiceEntity service, boolean success, long latency) {
        String id = service.getId();
        synchronized (locks.computeIfAbsent(id, key -> new Object())) {
            McpServiceEntity current = serviceRepository.findById(id).orElse(service);
            long calls = current.getCalls();
            current.setCalls(calls + 1);
            current.setSuccessRate(calls == 0
                    ? (success ? 100.0 : 0.0)
                    : Math.round((current.getSuccessRate() * 0.9 + (success ? 10.0 : 0.0)) * 10) / 10.0);
            current.setP95(calls == 0
                    ? latency
                    : Math.round(current.getP95() * 0.9 + latency * 0.1));
            current.setUpdatedAt(LocalDateTime.now());
            serviceRepository.save(current);
        }
        Breaker breaker = breakers.computeIfAbsent(id, key -> new Breaker());
        synchronized (breaker) {
            if (success) {
                breaker.failures = 0;
                breaker.openUntil = 0;
            } else {
                breaker.failures++;
                if (breaker.failures >= Math.max(1, properties.getMcp().getBreakerThreshold())) {
                    breaker.openUntil = System.currentTimeMillis()
                            + Math.max(1, properties.getMcp().getBreakerOpenSeconds()) * 1000L;
                    breaker.failures = 0;
                }
            }
        }
    }

    /* ============================================================
     * 种子数据辅助
     * ============================================================ */

    /** 种子服务：直接写入指定统计值，保证首页指标与前端 Mock 口径一致 */
    @Transactional
    public void seedService(String id, String name, String code, String system, String transport,
                            String auth, String endpoint, String owner, String status,
                            long calls, double successRate, long p95, String description) {
        McpServiceEntity entity = new McpServiceEntity();
        entity.setId(id);
        entity.setName(name);
        entity.setCode(code);
        entity.setSystem(system);
        entity.setSource("外部接入");
        entity.setTransport(transport);
        entity.setAuth(auth);
        entity.setEndpoint(endpoint);
        entity.setSecretRef("env:OMNI_MCP_" + code.toUpperCase(Locale.ROOT));
        entity.setOwner(owner);
        entity.setStatus(status);
        entity.setCalls(calls);
        entity.setSuccessRate(successRate);
        entity.setP95(p95);
        entity.setDescription(description);
        entity.setToolCount(0);
        // mock 端点天然在线；真实端点等待首次巡检或手动体检给出结论
        boolean mockEndpoint = endpoint != null && endpoint.startsWith("mock://");
        entity.setHealthStatus(mockEndpoint ? "健康" : "未知");
        entity.setHealthLatency(0);
        entity.setLastHealthAt(mockEndpoint ? LocalDateTime.now() : null);
        entity.setTenantId(tenantScope.currentTenantId());
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        serviceRepository.save(entity);
    }

    /** 种子工具：按示例参数推断入参 Schema，并维护服务工具数量 */
    @Transactional
    public void seedTool(String serviceId, String name, String description, String method, String sampleJson) {
        McpToolEntity tool = new McpToolEntity();
        tool.setId(Ids.next("tool"));
        tool.setServiceId(serviceId);
        tool.setName(name);
        tool.setDescription(description);
        tool.setMethod(method);
        tool.setSampleJson(sampleJson == null || sampleJson.isBlank() ? "{}" : sampleJson);
        tool.setInputSchema(schemaValidator.inferSchema(tool.getSampleJson()));
        tool.setEnabled(true);
        toolRepository.save(tool);

        serviceRepository.findById(serviceId).ifPresent(service -> {
            service.setToolCount((int) toolRepository.countByServiceId(serviceId));
            serviceRepository.save(service);
        });
    }

    /* ============================================================
     * 数据补齐
     * ============================================================ */

    /**
     * 为历史工具补齐入参 Schema（幂等）。
     *
     * <p>增强上线前工具 Schema 统一为 {@code {"type":"object"}}，
     * 启动时按示例参数推断真实结构；已有详细 Schema 的工具不会被覆盖。</p>
     *
     * @return 本次更新的工具数量
     */
    @Transactional
    public int backfillToolSchemas() {
        int updated = 0;
        for (McpToolEntity tool : toolRepository.findAll()) {
            String current = tool.getInputSchema();
            if (current != null && !current.isBlank()
                    && !"{\"type\":\"object\"}".equals(current.replaceAll("\\s+", ""))) {
                continue;
            }
            String inferred = schemaValidator.inferSchema(tool.getSampleJson());
            if (!inferred.equals(current)) {
                tool.setInputSchema(inferred);
                toolRepository.save(tool);
                updated++;
            }
        }
        return updated;
    }

    /* ============================================================
     * 内部工具
     * ============================================================ */

    private McpServiceEntity require(String id) {
        return serviceRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("MCP 服务不存在：" + id));
    }

    /**
     * 端点准入校验（轻量沙箱）。
     *
     * <p>规则：仅允许 http / https；配置白名单时主机必须命中；
     * 未放行私网时拒绝回环、内网与链路本地地址，
     * 防止 MCP 网关被工作流配置当作内网探测或 SSRF 跳板。</p>
     */
    private void validateEndpoint(String endpoint) {
        if (endpoint == null || endpoint.isBlank()) {
            throw BizException.badRequest("服务端点为空");
        }
        URI uri;
        try {
            uri = URI.create(endpoint.trim());
        } catch (Exception e) {
            throw BizException.badRequest("服务端点格式不合法：" + endpoint);
        }
        String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            throw BizException.badRequest("仅支持 http/https 端点：" + endpoint);
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw BizException.badRequest("服务端点缺少主机名：" + endpoint);
        }
        String allowed = properties.getMcp().getAllowedHosts();
        if (allowed != null && !allowed.isBlank()) {
            boolean matched = Arrays.stream(allowed.split(","))
                    .map(String::trim)
                    .filter(pattern -> !pattern.isBlank())
                    .anyMatch(pattern -> matchesHost(host, pattern));
            if (!matched) {
                throw new BizException(403, "端点主机不在白名单：" + host);
            }
        }
        if (!properties.getMcp().isAllowPrivateHosts() && isPrivateHost(host)) {
            throw new BizException(403, "禁止访问私网 / 回环地址：" + host);
        }
    }

    /** 主机匹配：支持精确匹配与 *.example.com 通配后缀 */
    private boolean matchesHost(String host, String pattern) {
        String target = host.toLowerCase(Locale.ROOT);
        String rule = pattern.toLowerCase(Locale.ROOT);
        if (rule.startsWith("*.")) {
            String suffix = rule.substring(1);
            return target.endsWith(suffix) && target.length() > suffix.length();
        }
        return target.equals(rule);
    }

    /** 私网 / 回环判断：覆盖常见 IPv4 私有段与 IPv6 本地地址 */
    private boolean isPrivateHost(String host) {
        String value = host.toLowerCase(Locale.ROOT);
        if ("localhost".equals(value) || value.endsWith(".localhost")) {
            return true;
        }
        if ("::1".equals(value) || "0:0:0:0:0:0:0:1".equals(value)) {
            return true;
        }
        if (value.startsWith("fc") || value.startsWith("fd") || value.startsWith("fe80")) {
            return true;
        }
        String[] parts = value.split("\\.");
        if (parts.length != 4) {
            return false;
        }
        try {
            int first = Integer.parseInt(parts[0]);
            int second = Integer.parseInt(parts[1]);
            if (first == 10 || first == 127 || first == 0) {
                return true;
            }
            if (first == 192 && second == 168) {
                return true;
            }
            if (first == 169 && second == 254) {
                return true;
            }
            return first == 172 && second >= 16 && second <= 31;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** 参数体积限制：按 UTF-8 序列化后的字节数计算，超限直接拒绝 */
    private void enforceParamSize(Map<String, Object> params) {
        int max = Math.max(1024, properties.getMcp().getMaxParamsBytes());
        try {
            String json = objectMapper.writeValueAsString(params == null ? Map.of() : params);
            int bytes = json.getBytes(StandardCharsets.UTF_8).length;
            if (bytes > max) {
                throw new BizException(413, "调用参数超过限制（" + bytes + " > " + max + " 字节）");
            }
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw BizException.badRequest("调用参数无法序列化：" + e.getMessage());
        }
    }

    /** 按鉴权方式附加请求头；凭证统一走密钥托管路由（Vault 优先，失败回落本地） */
    private void applyAuthHeader(HttpRequest.Builder builder, McpServiceEntity service) {
        String auth = service.getAuth() == null ? "API Key" : service.getAuth();
        if ("mTLS".equals(auth)) {
            return;
        }
        String secret = secretProviderRouter.resolve(service.getSecretRef());
        if (secret.isBlank()) {
            return;
        }
        if ("API Key".equals(auth)) {
            builder.header("X-API-Key", secret);
        } else {
            builder.header("Authorization", "Bearer " + secret);
        }
    }

    /** 由服务名生成编码：保留英文 / 数字，中文名回退到随机编码，保证唯一可用 */
    private String buildCode(String name) {
        String ascii = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        if (ascii.isBlank()) {
            ascii = "svc";
        }
        String base = ascii.length() > 24 ? ascii.substring(0, 24) : ascii;
        String code = base;
        int suffix = 1;
        while (serviceRepository.findByCode(code).isPresent()) {
            code = base + "-" + suffix++;
        }
        return code;
    }

    private McpDtos.ServiceView toServiceView(McpServiceEntity entity) {
        return new McpDtos.ServiceView(
                entity.getId(), entity.getName(), entity.getCode(), entity.getSystem(),
                entity.getTransport(), entity.getAuth(), entity.getEndpoint(), entity.getStatus(),
                entity.getOwner(), entity.getDescription(), entity.getToolCount(),
                entity.getCalls(), entity.getSuccessRate(), entity.getP95(),
                entity.getUpdatedAt() == null ? "" : entity.getUpdatedAt().format(TIME_FMT),
                entity.getHealthStatus(), entity.getLastHealthAt() == null ? ""
                        : entity.getLastHealthAt().format(TIME_FMT),
                entity.getHealthLatency(),
                entity.getSource() == null ? "外部接入" : entity.getSource());
    }

    private McpDtos.ToolView toToolView(McpToolEntity tool) {
        return new McpDtos.ToolView(
                tool.getId(), tool.getServiceId(), tool.getName(), tool.getDescription(),
                tool.getMethod(), tool.getInputSchema(), parseSample(tool.getSampleJson()),
                tool.isEnabled());
    }

    /** 示例参数解析：脏数据不影响工具清单展示 */
    private Object parseSample(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, Object.class);
        } catch (Exception e) {
            return Map.of();
        }
    }

    private String defaultIfBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    /** 熔断状态载体 */
    private static final class Breaker {
        private int failures;
        private long openUntil;
    }
}

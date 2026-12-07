package com.omnisynth.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.config.OmniProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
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
                             ObjectMapper objectMapper) {
        this.serviceRepository = serviceRepository;
        this.toolRepository = toolRepository;
        this.auditService = auditService;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.getMcp().getCallTimeoutMs()))
                .build();
    }

    /* ============================================================
     * 服务台账
     * ============================================================ */

    @Transactional(readOnly = true)
    public List<McpDtos.ServiceView> listServices() {
        return serviceRepository.findAllByOrderByUpdatedAtDesc().stream().map(this::toServiceView).toList();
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
        entity.setTenantId("t-1");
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
        return doInvoke(service, tool.getName(), params, allowDraft);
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
        return doInvoke(service, toolEntity.getName(), params == null ? Map.of() : params, false);
    }

    /** 调用主流程：状态校验 → 限流 → 熔断 → 转发 → 统计与审计 */
    private McpDtos.InvokeResult doInvoke(McpServiceEntity service, String tool,
                                          Map<String, Object> params, boolean allowDraft) {
        boolean published = "已上架".equals(service.getStatus());
        if (!published && !(allowDraft && "调试中".equals(service.getStatus()))) {
            throw BizException.conflict("服务当前状态为「" + service.getStatus() + "」，不可调用");
        }
        enforceRateLimit(service.getId());
        enforceBreaker(service.getId());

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

    /** 按传输协议转发：HTTP 走真实 / mock，SSE 与 stdio 暂未启用 */
    private Object call(McpServiceEntity service, String tool, Map<String, Object> params, String traceId) throws Exception {
        String transport = service.getTransport() == null ? "Streamable HTTP" : service.getTransport();
        if ("stdio".equalsIgnoreCase(transport)) {
            throw new BizException(501, "stdio 传输需通过本地代理接入，当前网关暂未启用");
        }
        if ("SSE".equalsIgnoreCase(transport)) {
            throw new BizException(501, "SSE 传输需专用长连接管理，当前网关暂未启用");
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

    /** 真实 HTTP 调用：JSON-RPC tools/call，鉴权信息由 secretRef 解析 */
    private Object realCall(McpServiceEntity service, String tool, Map<String, Object> params,
                            String traceId) throws Exception {
        String auth = service.getAuth() == null ? "API Key" : service.getAuth();
        if ("mTLS".equals(auth)) {
            throw new BizException(501, "mTLS 需在网关层配置客户端证书，当前演示环境未启用");
        }
        String secret = resolveSecret(service.getSecretRef());
        if (secret.isBlank()) {
            throw new BizException(500, "缺少凭证：请为 secretRef 配置环境变量后重试");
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

    /** 解析凭证引用：env:VAR / prop:key；未加前缀时视为直接值（仅开发调试使用） */
    private String resolveSecret(String secretRef) {
        if (secretRef == null || secretRef.isBlank()) {
            return "";
        }
        String ref = secretRef.trim();
        if (ref.startsWith("env:")) {
            String value = System.getenv(ref.substring(4));
            return value == null ? "" : value;
        }
        if (ref.startsWith("prop:")) {
            String value = System.getProperty(ref.substring(5));
            return value == null ? "" : value;
        }
        return ref;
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
        entity.setTenantId("t-1");
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        serviceRepository.save(entity);
    }

    /** 种子工具：同时维护服务工具数量 */
    @Transactional
    public void seedTool(String serviceId, String name, String description, String method, String sampleJson) {
        McpToolEntity tool = new McpToolEntity();
        tool.setId(Ids.next("tool"));
        tool.setServiceId(serviceId);
        tool.setName(name);
        tool.setDescription(description);
        tool.setMethod(method);
        tool.setInputSchema("{\"type\":\"object\"}");
        tool.setSampleJson(sampleJson == null || sampleJson.isBlank() ? "{}" : sampleJson);
        tool.setEnabled(true);
        toolRepository.save(tool);

        serviceRepository.findById(serviceId).ifPresent(service -> {
            service.setToolCount((int) toolRepository.countByServiceId(serviceId));
            serviceRepository.save(service);
        });
    }

    /* ============================================================
     * 内部工具
     * ============================================================ */

    private McpServiceEntity require(String id) {
        return serviceRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("MCP 服务不存在：" + id));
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
                entity.getUpdatedAt() == null ? "" : entity.getUpdatedAt().format(TIME_FMT));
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

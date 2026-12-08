package com.omnisynth.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.common.TenantScope;
import com.omnisynth.mcp.McpBuilderDtos.EvaluationResult;
import com.omnisynth.mcp.McpBuilderDtos.GenerateResult;
import com.omnisynth.mcp.McpBuilderDtos.GeneratedFile;
import com.omnisynth.mcp.McpBuilderDtos.ProjectRequest;
import com.omnisynth.mcp.McpBuilderDtos.ProjectView;
import com.omnisynth.mcp.McpBuilderDtos.RegisterGatewayRequest;
import com.omnisynth.mcp.McpBuilderDtos.RegisterResult;
import com.omnisynth.mcp.McpBuilderDtos.ReviewResult;
import com.omnisynth.mcp.McpBuilderDtos.ToolDefinition;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * MCP Server 构建器服务。
 *
 * <p>把 mcp-builder 技能的四个阶段落成平台能力：
 * 定义工具（Phase 1/2）→ 评审打分（Phase 3）→ 生成脚手架（Phase 2）
 * → 生成评估集（Phase 4）→ 评审通过后一键注册到现有网关。</p>
 *
 * <p>所有产出均基于用户保存的真实定义，不返回任何示例或模拟数据。</p>
 */
@Service
public class McpBuilderService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final McpProjectRepository projectRepository;
    private final McpGatewayService gatewayService;
    private final TenantScope tenantScope;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public McpBuilderService(McpProjectRepository projectRepository,
                             McpGatewayService gatewayService,
                             TenantScope tenantScope,
                             AuditService auditService,
                             ObjectMapper objectMapper) {
        this.projectRepository = projectRepository;
        this.gatewayService = gatewayService;
        this.tenantScope = tenantScope;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    /* ============================================================
     * 项目台账
     * ============================================================ */

    @Transactional(readOnly = true)
    public List<ProjectView> listProjects() {
        return projectRepository.findAllByOrderByUpdatedAtDesc().stream()
                .filter(entity -> tenantScope.canAccess(entity.getTenantId()))
                .map(this::toView)
                .toList();
    }

    @Transactional(readOnly = true)
    public ProjectView detail(String id) {
        return toView(require(id));
    }

    @Transactional
    public ProjectView create(ProjectRequest request) {
        if (request == null || request.name() == null || request.name().isBlank()) {
            throw BizException.badRequest("项目名称不能为空");
        }
        String name = request.name().trim();
        if (projectRepository.existsByName(name)) {
            throw BizException.conflict("MCP Server 项目已存在：" + name);
        }
        String language = normalizeLanguage(request.language());
        String transport = normalizeTransport(request.transport());
        String serverName = request.serverName() == null || request.serverName().isBlank()
                ? defaultServerName(name, language) : request.serverName().trim();

        McpProjectEntity entity = new McpProjectEntity();
        entity.setId(Ids.next("mcpb"));
        entity.setName(name);
        entity.setServerName(serverName);
        entity.setLanguage(language);
        entity.setTransport(transport);
        entity.setDescription(request.description() == null ? "" : request.description().trim());
        entity.setToolsJson(writeTools(request.tools()));
        entity.setStatus("草稿");
        entity.setOwner(ActorContext.get());
        entity.setTenantId(tenantScope.currentTenantId());
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        projectRepository.save(entity);

        auditService.success("创建 MCP Server 项目", name, "MCP构建器", language + " · " + transport);
        return toView(entity);
    }

    @Transactional
    public ProjectView update(String id, ProjectRequest request) {
        McpProjectEntity entity = require(id);
        if (request == null) {
            throw BizException.badRequest("更新内容不能为空");
        }
        if (request.name() != null && !request.name().isBlank()
                && !request.name().trim().equals(entity.getName())) {
            String name = request.name().trim();
            if (projectRepository.existsByName(name)) {
                throw BizException.conflict("MCP Server 项目已存在：" + name);
            }
            entity.setName(name);
        }
        if (request.language() != null && !request.language().isBlank()) {
            entity.setLanguage(normalizeLanguage(request.language()));
        }
        if (request.transport() != null && !request.transport().isBlank()) {
            entity.setTransport(normalizeTransport(request.transport()));
        }
        if (request.serverName() != null && !request.serverName().isBlank()) {
            entity.setServerName(request.serverName().trim());
        }
        if (request.description() != null) {
            entity.setDescription(request.description().trim());
        }
        entity.setToolsJson(writeTools(request.tools()));
        entity.setStatus("草稿");
        entity.setUpdatedAt(LocalDateTime.now());
        projectRepository.save(entity);

        auditService.success("更新 MCP Server 项目", entity.getName(), "MCP构建器", entity.getServerName());
        return toView(entity);
    }

    @Transactional
    public List<ProjectView> delete(String id) {
        McpProjectEntity entity = require(id);
        projectRepository.delete(entity);
        auditService.success("删除 MCP Server 项目", entity.getName(), "MCP构建器", entity.getServerName());
        return listProjects();
    }

    /* ============================================================
     * Phase 3 / 2 / 4：评审、代码生成、评估集
     * ============================================================ */

    public ReviewResult review(String id) {
        McpProjectEntity entity = require(id);
        ReviewResult result = McpBuilderArtifacts.review(entity.getId(), entity.getServerName(),
                entity.getLanguage(), readTools(entity.getToolsJson()));
        if (result.passed() && !"已注册".equals(entity.getStatus())) {
            entity.setStatus("已评审");
            entity.setUpdatedAt(LocalDateTime.now());
            projectRepository.save(entity);
        }
        return result;
    }

    public GenerateResult generate(String id) {
        McpProjectEntity entity = require(id);
        List<GeneratedFile> files = McpBuilderCodegen.generate(
                entity.getLanguage(), entity.getName(), entity.getServerName(),
                entity.getTransport(), entity.getDescription(), readTools(entity.getToolsJson()));
        if (!"已注册".equals(entity.getStatus())) {
            entity.setStatus("已生成");
            entity.setUpdatedAt(LocalDateTime.now());
            projectRepository.save(entity);
        }
        return new GenerateResult(entity.getId(), entity.getLanguage(), entity.getTransport(), files);
    }

    public EvaluationResult evaluation(String id) {
        McpProjectEntity entity = require(id);
        List<ToolDefinition> tools = readTools(entity.getToolsJson());
        if (tools.isEmpty()) {
            throw BizException.badRequest("项目未定义工具，无法生成评估集");
        }
        return McpBuilderArtifacts.evaluation(entity.getId(), entity.getServerName(), tools);
    }

    /* ============================================================
     * 一键注册到网关
     * ============================================================ */

    /** 评审通过后注册：只接受真实 HTTP(S) 端点，禁止 mock:// 模拟服务。 */
    @Transactional
    public RegisterResult register(String id, RegisterGatewayRequest request) {
        McpProjectEntity entity = require(id);
        if (request == null || request.endpoint() == null || request.endpoint().isBlank()) {
            throw BizException.badRequest("注册必须提供真实服务端端点");
        }
        String endpoint = request.endpoint().trim();
        if (!endpoint.startsWith("http://") && !endpoint.startsWith("https://")) {
            throw BizException.badRequest("服务端端点必须是 http:// 或 https:// 地址，禁止使用模拟端点");
        }
        if (entity.getRegisteredServiceId() != null && !entity.getRegisteredServiceId().isBlank()) {
            throw BizException.conflict("该项目已注册到网关，服务 ID：" + entity.getRegisteredServiceId());
        }

        ReviewResult review = McpBuilderArtifacts.review(entity.getId(), entity.getServerName(),
                entity.getLanguage(), readTools(entity.getToolsJson()));
        if (!review.passed()) {
            throw BizException.badRequest("评审未通过（" + review.score()
                    + " 分），请先修正错误项再注册");
        }

        String auth = request.auth() == null || request.auth().isBlank()
                ? "API Key" : request.auth().trim();
        if (!List.of("OAuth2", "API Key", "mTLS").contains(auth)) {
            throw BizException.badRequest("不支持的鉴权方式：" + auth);
        }
        String suffix = entity.getServerName().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "_");
        String secretRef = request.secretRef() == null || request.secretRef().isBlank()
                ? "env:OMNI_MCP_" + suffix : request.secretRef().trim();

        McpDtos.ServiceView service = gatewayService.register(new McpDtos.RegisterRequest(
                entity.getName(), "MCP Server 构建器", "Streamable HTTP", auth,
                endpoint, secretRef, entity.getDescription()));

        List<ToolDefinition> tools = readTools(entity.getToolsJson());
        for (ToolDefinition tool : tools) {
            gatewayService.addTool(service.id(), new McpDtos.ToolRequest(
                    tool.name(), tool.description(), "POST",
                    tool.exampleJson() == null ? "{}" : tool.exampleJson(),
                    tool.inputSchema(), true));
        }

        entity.setRegisteredServiceId(service.id());
        entity.setStatus("已注册");
        entity.setUpdatedAt(LocalDateTime.now());
        projectRepository.save(entity);

        auditService.success("MCP Server 注册到网关", entity.getName(), "MCP构建器",
                service.id() + " · " + tools.size() + " 个工具");
        return new RegisterResult(service.id(), service.name(), tools.size());
    }

    /* ============================================================
     * 内部工具
     * ============================================================ */

    private McpProjectEntity require(String id) {
        return projectRepository.findById(id)
                .filter(entity -> tenantScope.canAccess(entity.getTenantId()))
                .orElseThrow(() -> BizException.notFound("MCP Server 项目不存在或无权访问：" + id));
    }

    private ProjectView toView(McpProjectEntity entity) {
        return new ProjectView(
                entity.getId(), entity.getName(), entity.getServerName(), entity.getLanguage(),
                entity.getTransport(), entity.getDescription(), readTools(entity.getToolsJson()),
                entity.getStatus(), entity.getRegisteredServiceId(), entity.getOwner(),
                fmt(entity.getCreatedAt()), fmt(entity.getUpdatedAt()));
    }

    private String fmt(LocalDateTime time) {
        return time == null ? "" : time.format(TIME_FMT);
    }

    private String writeTools(List<ToolDefinition> tools) {
        try {
            return objectMapper.writeValueAsString(tools == null ? List.of() : tools);
        } catch (JsonProcessingException e) {
            throw BizException.badRequest("工具定义序列化失败：" + e.getOriginalMessage());
        }
    }

    private List<ToolDefinition> readTools(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<ToolDefinition>>() {
            });
        } catch (Exception e) {
            throw BizException.badRequest("项目工具定义格式损坏，请重新保存");
        }
    }

    private String normalizeLanguage(String language) {
        if (language == null || language.isBlank()) {
            throw BizException.badRequest("语言模板不能为空");
        }
        String value = language.trim();
        if ("python".equalsIgnoreCase(value) || "py".equalsIgnoreCase(value)) {
            return "Python";
        }
        if ("typescript".equalsIgnoreCase(value) || "ts".equalsIgnoreCase(value)
                || "node".equalsIgnoreCase(value)) {
            return "TypeScript";
        }
        throw BizException.badRequest("不支持的语言模板：" + language);
    }

    private String normalizeTransport(String transport) {
        if (transport == null || transport.isBlank()) {
            return "stdio";
        }
        String value = transport.trim();
        if ("stdio".equalsIgnoreCase(value)) {
            return "stdio";
        }
        if ("streamable http".equalsIgnoreCase(value) || "http".equalsIgnoreCase(value)
                || "streamable-http".equalsIgnoreCase(value)) {
            return "Streamable HTTP";
        }
        throw BizException.badRequest("不支持的传输协议：" + transport);
    }

    private String defaultServerName(String name, String language) {
        String base = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-|-$", "");
        if (base.isEmpty()) {
            base = "custom";
        }
        return "Python".equals(language) ? base.replace('-', '_') + "_mcp" : base + "-mcp-server";
    }
}

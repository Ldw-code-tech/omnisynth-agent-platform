package com.omnisynth.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.common.TenantScope;
import com.omnisynth.model.ModelDtos;
import com.omnisynth.model.ModelRouterService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * MCP 工具导入服务（工具导入功能）。
 *
 * <p>流程：</p>
 * <ol>
 *   <li>parse：抓取仓库关键文件 → 大模型结构化解析工具清单；
 *       大模型不可用或返回不规范时降级为启发式解析（README 工具清单 + 源码注册语句），
 *       两种方式都解不出时给出明确失败原因；</li>
 *   <li>confirm：用户在前端确认候选工具后，走真实注册链路
 *       （{@link McpGatewayService#register} + {@link McpGatewayService#addTool}）入库，
 *       入参 Schema 缺失时由示例参数自动推断；</li>
 *   <li>任务全程留痕（审计日志 + 导入任务表），支持历史查询。</li>
 * </ol>
 *
 * <p>约束：确认入库的服务端点必须为真实 http(s) 地址，禁止 mock 端点；
 * 全部操作按租户隔离。</p>
 */
@Service
public class McpImportService {

    private static final Logger log = LoggerFactory.getLogger(McpImportService.class);
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final McpImportJobRepository jobRepository;
    private final McpRepoFetcher repoFetcher;
    private final McpGatewayService gatewayService;
    private final McpSchemaValidator schemaValidator;
    private final ModelRouterService modelRouterService;
    private final AuditService auditService;
    private final TenantScope tenantScope;
    private final ObjectMapper objectMapper;
    /** 技能入库复用组件目录服务，避免另起一套技能创建逻辑 */
    private final com.omnisynth.catalog.CatalogService catalogService;
    /** 判服务是否已删除：只用仓库查询，避免事务标记污染 */
    private final McpServiceRepository serviceRepository;

    public McpImportService(McpImportJobRepository jobRepository,
                            McpRepoFetcher repoFetcher,
                            McpGatewayService gatewayService,
                            McpSchemaValidator schemaValidator,
                            ModelRouterService modelRouterService,
                            AuditService auditService,
                            TenantScope tenantScope,
                            ObjectMapper objectMapper,
                            com.omnisynth.catalog.CatalogService catalogService,
                            McpServiceRepository serviceRepository) {
        this.jobRepository = jobRepository;
        this.repoFetcher = repoFetcher;
        this.gatewayService = gatewayService;
        this.schemaValidator = schemaValidator;
        this.modelRouterService = modelRouterService;
        this.auditService = auditService;
        this.tenantScope = tenantScope;
        this.objectMapper = objectMapper;
        this.catalogService = catalogService;
        this.serviceRepository = serviceRepository;
    }

    /* ============================================================
     * 解析
     * ============================================================ */

    /**
     * 解析仓库：抓取文件 → 大模型解析（降级启发式）→ 持久化任务并返回候选工具。
     * 注意：不加事务注解——方法内的失败留痕 save 必须在异常抛出后仍然生效，
     * 若包在事务里，rethrow 会把 catch 中的留痕一并回滚。
     */
    public McpImportDtos.ParseResult parse(McpImportDtos.ParseRequest request) {
        if (request == null || request.repoUrl() == null || request.repoUrl().isBlank()) {
            throw BizException.badRequest("仓库链接不能为空");
        }
        McpImportJobEntity job = new McpImportJobEntity();
        job.setId(Ids.next("mimp"));
        job.setRepoUrl(request.repoUrl().trim());
        job.setStatus("解析中");
        job.setOwnerActor(ActorContext.get());
        job.setTenantId(tenantScope.currentTenantId());
        job.setCreatedAt(LocalDateTime.now());
        job.setUpdatedAt(LocalDateTime.now());

        try {
            McpImportDtos.RepoContext context = repoFetcher.fetch(job.getRepoUrl());
            job.setRepoType(context.repoType());
            job.setOwner(context.owner());
            job.setRepo(context.repo());
            job.setBranch(context.branch());
            job.setFilesAnalyzed(context.files().size());

            ParseOutcome outcome = analyze(context);
            McpImportParser.LlmParseResult result = outcome.result();
            if (!result.hasTools()) {
                throw BizException.badRequest("未能从仓库中解析出工具定义："
                        + (result.summary().isBlank() ? "README 与源码中未发现工具清单或注册语句"
                        : result.summary()));
            }

            String suggestedName = result.suggestedServiceName();
            if (suggestedName == null || suggestedName.isBlank()) {
                suggestedName = context.repo().toLowerCase(Locale.ROOT) + "-mcp";
            }
            job.setParseMode(outcome.mode());
            job.setSummary(abbreviate(result.summary(), 480));
            job.setResultJson(objectMapper.writeValueAsString(result.tools()));
            job.setStatus("解析成功");
            jobRepository.save(job);

            auditService.success("解析 MCP 工具仓库", context.repo(), "工具导入",
                    context.repoType() + " · " + context.files().size() + " 个文件 · "
                            + result.tools().size() + " 个候选工具 · " + job.getParseMode());

            return new McpImportDtos.ParseResult(
                    job.getId(), job.getRepoUrl(), context.repoType(), context.owner(),
                    context.repo(), context.branch(), context.description(),
                    job.getParseMode(), result.summary(), context.files().size(),
                    suggestedName, result.suggestedEndpoint(), result.tools());
        } catch (BizException e) {
            // 解析失败同样留痕，便于历史页排查
            job.setStatus("解析失败");
            job.setError(abbreviate(e.getMessage(), 480));
            jobRepository.save(job);
            auditService.record("解析 MCP 工具仓库失败", job.getRepoUrl(), "工具导入", "失败",
                    abbreviate(e.getMessage(), 200));
            throw e;
        } catch (Exception e) {
            log.error("解析仓库异常：{}", job.getRepoUrl(), e);
            job.setStatus("解析失败");
            job.setError(abbreviate("系统异常：" + e.getMessage(), 480));
            jobRepository.save(job);
            throw new BizException(500, "解析仓库异常：" + e.getMessage());
        }
    }

    /**
     * 分析仓库内容：优先大模型结构化解析，失败或不可用时降级启发式解析。
     */
    private ParseOutcome analyze(McpImportDtos.RepoContext context) {
        // 1) 大模型解析：走平台统一模型路由（含主备择模与配额）
        try {
            ModelDtos.ChatResult chat = modelRouterService.chat(
                    null,
                    "你是 MCP 工具仓库分析专家。请阅读仓库文件内容，识别该仓库暴露的 MCP 工具清单。"
                            + "只输出 JSON，不要输出任何其他文字。JSON 格式："
                            + "{\"summary\":\"仓库能力一句话摘要\",\"service\":{\"name\":\"建议的英文服务名\","
                            + "\"endpoint\":\"README 中的服务端点地址，没有则为空字符串\"},"
                            + "\"tools\":[{\"name\":\"snake_case工具名\",\"description\":\"中文描述\","
                            + "\"method\":\"GET或POST\",\"sample\":{参数示例},"
                            + "\"inputSchema\":{\"type\":\"object\",\"properties\":{},\"required\":[]}}]}。"
                            + "若仓库不是 MCP/工具类项目，tools 返回空数组。",
                    buildRepoPrompt(context),
                    null, 0, 0.1);
            String json = McpImportParser.extractJson(chat.content());
            McpImportParser.LlmParseResult parsed = McpImportParser.parseLlmJson(json);
            if (parsed.hasTools()) {
                String summary = parsed.summary().isBlank()
                        ? "大模型解析识别到 " + parsed.tools().size() + " 个候选工具" : parsed.summary();
                return new ParseOutcome(new McpImportParser.LlmParseResult(
                        summary, parsed.suggestedServiceName(), parsed.suggestedEndpoint(), parsed.tools()),
                        "大模型");
            }
            log.info("大模型未解析出工具，降级启发式解析：{}", context.repoUrl());
        } catch (Exception e) {
            // 大模型不可用 / 未配置 / 调用失败：降级为启发式，不阻塞功能
            log.info("大模型解析不可用，降级启发式解析：{}", e.getMessage());
        }

        // 2) 启发式解析
        return new ParseOutcome(McpImportParser.heuristicParse(context), "启发式");
    }

    /** 解析结果与解析方式（大模型 / 启发式） */
    private record ParseOutcome(McpImportParser.LlmParseResult result, String mode) {
    }

    /** 拼装大模型提示词：仓库元信息 + 关键文件内容 */
    private String buildRepoPrompt(McpImportDtos.RepoContext context) {
        StringBuilder sb = new StringBuilder();
        sb.append("仓库：").append(context.repoUrl())
                .append("（").append(context.repoType()).append("）\n");
        if (context.description() != null && !context.description().isBlank()) {
            sb.append("仓库描述：").append(context.description()).append("\n");
        }
        sb.append("\n以下是仓库关键文件内容：\n");
        for (McpImportDtos.RepoFile file : context.files()) {
            sb.append("\n===== 文件：").append(file.path()).append(" =====\n")
                    .append(file.content()).append("\n");
        }
        return sb.toString();
    }

    /**
     * 扫描仓库中所有 SKILL.md（技能导入）。
     *
     * <p>与 {@link #parse} 的区别：技能是自带完整描述的 Markdown，不需要大模型推断，
     * 因此只做仓库抓取并原样返回文件。入库由 {@link #importRepoSkills} 统一处理。</p>
     */
    public McpImportDtos.RepoSkillsResult scanRepoSkills(McpImportDtos.ParseRequest request) {
        if (request == null || request.repoUrl() == null || request.repoUrl().isBlank()) {
            throw BizException.badRequest("仓库链接不能为空");
        }
        McpImportDtos.RepoContext context = repoFetcher.fetchSkillFiles(request.repoUrl().trim());
        List<McpImportDtos.RepoSkillFile> skills = context.files().stream()
                .map(f -> new McpImportDtos.RepoSkillFile(f.path(), f.content()))
                .toList();
        if (skills.isEmpty()) {
            throw BizException.badRequest("该仓库未找到任何 SKILL.md。"
                    + "技能仓库通常把技能放在 <目录>/SKILL.md，请确认仓库结构后重试");
        }
        auditService.success("扫描仓库技能", context.repo(), "技能导入",
                context.repoType() + " · " + skills.size() + " 个 SKILL.md");
        return new McpImportDtos.RepoSkillsResult(
                context.repoUrl(), context.repoType(), context.owner(), context.repo(),
                context.branch(), skills.size(), skills);
    }

    /**
     * 批量导入仓库技能：逐个适配并入库，单条失败不阻塞其余。
     *
     * <p><b>格式适配</b>：Claude / Agent Skills 生态的 SKILL.md 只有
     * {@code name} + {@code description}，而平台技能要求 {@code alias}（@别名）与
     * {@code runtime}（执行方式）。直接提交会被校验拒绝，因此这里补齐：
     * alias 取 name；runtime 缺省 TOOL 并指向同名工具（技能文档本身可被对话引用，
     * 不绑定具体原子或工作流）。原文 frontmatter 已有的字段一律保留，不覆盖。</p>
     */
    public McpImportDtos.RepoSkillImportResult importRepoSkills(McpImportDtos.RepoSkillImportRequest request) {
        if (request == null || request.skills() == null || request.skills().isEmpty()) {
            throw BizException.badRequest("请至少选择一个要导入的技能");
        }
        List<McpImportDtos.RepoSkillImportItem> outcomes = new ArrayList<>();
        int okCount = 0;
        for (McpImportDtos.RepoSkillFile file : request.skills()) {
            try {
                String adapted = adaptSkillMarkdown(file.content());
                var res = catalogService.importSkillMarkdown(null, adapted, false);
                okCount++;
                outcomes.add(new McpImportDtos.RepoSkillImportItem(
                        file.path(), true,
                        res.skillMeta() == null ? "" : String.valueOf(res.skillMeta().alias()),
                        "已创建技能"));
            } catch (BizException e) {
                outcomes.add(new McpImportDtos.RepoSkillImportItem(
                        file.path(), false, "", e.getMessage()));
            } catch (Exception e) {
                log.warn("技能导入失败：{}", file.path(), e);
                outcomes.add(new McpImportDtos.RepoSkillImportItem(
                        file.path(), false, "", "系统异常：" + e.getMessage()));
            }
        }
        auditService.success("导入仓库技能", request.repoUrl() == null ? "" : request.repoUrl(), "技能导入",
                "成功 " + okCount + " / " + request.skills().size() + " 个技能");
        return new McpImportDtos.RepoSkillImportResult(okCount, outcomes);
    }

    /**
     * 把第三方 SKILL.md 适配成平台技能格式。
     *
     * <p>只在缺少必填字段时补齐，已有字段一律保留，避免覆盖用户仓库里的真实配置。</p>
     */
    private String adaptSkillMarkdown(String content) {
        if (content == null || content.isBlank()) {
            throw BizException.badRequest("SKILL.md 内容为空");
        }
        String normalized = content.replace("\r\n", "\n").replace('\r', '\n');
        // 解析 frontmatter 块：拼接时必须补回结束标记 ---
        if (normalized.startsWith("---\n")) {
            int end = normalized.indexOf("\n---", 4);
            if (end > 0) {
                String front = normalized.substring(4, end);
                String rest = normalized.substring(end + 4);
                return "---\n" + fillSkillFrontmatter(front) + "---\n" + stripLeadingNewline(rest);
            }
        }
        // 没有 frontmatter：按平台格式补一段最小可用的
        String name = deriveSkillName(normalized);
        return "---\n" + fillSkillFrontmatter("name: " + name) + "---\n\n" + normalized;
    }

    /** 去掉正文起始的换行，避免 frontmatter 与正文之间出现多余空行 */
    private String stripLeadingNewline(String text) {
        return text.startsWith("\n") ? text.substring(1) : text;
    }

    /** 补齐 alias 与 runtime：已有则原样保留 */
    private String fillSkillFrontmatter(String front) {
        String normalizedFront = front.endsWith("\n") ? front : front + "\n";
        StringBuilder sb = new StringBuilder(normalizedFront);
        String name = readFrontValue(normalizedFront, "name");
        String alias = readFrontValue(normalizedFront, "alias");
        if (alias == null || alias.isBlank()) {
            String fallback = name == null || name.isBlank() ? "repo-skill" : name;
            sb.append("alias: ").append(sanitizeAlias(fallback)).append("\n");
        }
        if (readFrontValue(normalizedFront, "runtime") == null) {
            // 技能文档本身作为对话可引用的能力，缺省按 TOOL 运行时登记
            sb.append("runtime: TOOL\n");
        }
        if (readFrontValue(normalizedFront, "toolname") == null) {
            sb.append("toolName: ").append(sanitizeAlias(
                    name == null || name.isBlank() ? "skill" : name)).append("\n");
        }
        return sb.toString();
    }

    /** 从 frontmatter 读单值字段 */
    private String readFrontValue(String front, String key) {
        for (String line : front.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith(key + ":")) {
                String value = trimmed.substring(key.length() + 1).trim();
                return value.isEmpty() ? null : value.replaceAll("^[\"']|[\"']$", "");
            }
        }
        return null;
    }

    /** 没有 name 时从正文首个标题推导技能名 */
    private String deriveSkillName(String content) {
        for (String line : content.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("#")) {
                String title = trimmed.replaceAll("^#+\\s*", "").trim();
                if (!title.isEmpty()) {
                    return title;
                }
            }
        }
        return "repo-skill";
    }

    /** 别名只保留中文、字母、数字、下划线、短横 */
    private String sanitizeAlias(String raw) {
        String cleaned = raw.trim().replaceAll("[^\\u4e00-\\u9fa5a-zA-Z0-9_-]", "-")
                .replaceAll("-{2,}", "-").replaceAll("^-|-$", "");
        if (cleaned.isEmpty()) {
            cleaned = "repo-skill";
        }
        return cleaned.length() > 40 ? cleaned.substring(0, 40) : cleaned;
    }

    /* ============================================================
     * 确认入库
     * ============================================================ */

    /**
     * 确认导入：注册 MCP 服务并批量登记工具（真实链路，非模拟）。
     */
    @Transactional
    public McpImportDtos.ConfirmResult confirm(McpImportDtos.ConfirmRequest request) {
        McpImportJobEntity job = require(request == null ? null : request.jobId());
        // 服务已删除的任务允许重新导入，否则用户只能重新解析一遍仓库
        String status = effectiveStatus(job);
        if (!"解析成功".equals(status) && !"服务已删除".equals(status)) {
            throw BizException.conflict("该任务状态为「" + status + "」，仅解析成功或服务已删除的任务可确认导入");
        }
        if (request.tools() == null || request.tools().isEmpty()) {
            throw BizException.badRequest("请至少选择一个要导入的工具");
        }
        String endpoint = McpImportParser.normalizeEndpoint(request.endpoint());
        if (endpoint == null) {
            throw BizException.badRequest("服务端点必须是 http:// 或 https:// 地址，禁止使用模拟端点");
        }

        // 注册服务（走网关真实链路，含审计留痕）
        String system = request.system() == null || request.system().isBlank()
                ? "工具导入" : request.system().trim();
        String transport = request.transport() == null || request.transport().isBlank()
                ? "Streamable HTTP" : request.transport().trim();
        if (!List.of("Streamable HTTP", "SSE", "stdio").contains(transport)) {
            throw BizException.badRequest("不支持的传输协议：" + transport);
        }
        McpDtos.ServiceView service = gatewayService.register(new McpDtos.RegisterRequest(
                request.serviceName().trim(), system, transport,
                request.auth() == null || request.auth().isBlank() ? "API Key" : request.auth().trim(),
                endpoint,
                request.secretRef(),
                request.description() == null || request.description().isBlank()
                        ? "来自 " + job.getRepoUrl() + " 的工具导入" : request.description().trim()));

        // 登记工具：Schema 缺失时按示例参数自动推断
        int imported = 0;
        List<String> errors = new ArrayList<>();
        for (McpImportDtos.CandidateTool tool : request.tools()) {
            try {
                McpImportDtos.CandidateTool valid = McpImportParser.candidateOf(
                        tool.name(), tool.description(), tool.method(), tool.sample(),
                        tool.inputSchema(), "工具导入");
                if (valid == null) {
                    errors.add(tool.name() + "：名称不合法，已跳过");
                    continue;
                }
                String schema = valid.inputSchema() == null || valid.inputSchema().isBlank()
                        ? schemaValidator.inferSchema(valid.sample()) : valid.inputSchema();
                gatewayService.addTool(service.id(), new McpDtos.ToolRequest(
                        valid.name(), valid.description(), valid.method(),
                        valid.sample(), schema, true));
                imported++;
            } catch (BizException e) {
                // 名称冲突等单工具失败不阻塞其余工具
                errors.add(tool.name() + "：" + e.getMessage());
            }
        }
        if (imported == 0) {
            throw BizException.badRequest("全部工具登记失败：" + String.join("；", errors));
        }

        job.setStatus("已导入");
        job.setImportedServiceId(service.id());
        job.setImportedToolCount(imported);
        job.setUpdatedAt(LocalDateTime.now());
        jobRepository.save(job);

        auditService.success("确认导入 MCP 工具", request.serviceName().trim(), "工具导入",
                "服务 " + service.id() + " · 导入 " + imported + "/" + request.tools().size() + " 个工具"
                        + (errors.isEmpty() ? "" : " · 跳过：" + String.join("；", errors)));

        return new McpImportDtos.ConfirmResult(job.getId(), service.id(), service.name(), imported, "已导入");
    }

    /* ============================================================
     * 历史查询
     * ============================================================ */

    /** 导入任务历史（按租户隔离） */
    @Transactional(readOnly = true)
    public List<McpImportDtos.JobView> listJobs() {
        return jobRepository.findAllByOrderByUpdatedAtDesc().stream()
                .filter(job -> tenantScope.canAccess(job.getTenantId()))
                .map(job -> new McpImportDtos.JobView(
                        job.getId(), job.getRepoUrl(), job.getRepoType(), job.getRepo(),
                        job.getBranch(), effectiveStatus(job), job.getParseMode(), job.getSummary(),
                        job.getFilesAnalyzed(),
                        job.getResultJson() == null || job.getResultJson().isBlank()
                                ? job.getImportedToolCount() : readToolCount(job.getResultJson()),
                        job.getImportedServiceId(), job.getOwnerActor(), job.getError(),
                        job.getUpdatedAt() == null ? "" : job.getUpdatedAt().format(TIME_FMT)))
                .toList();
    }

    /**
     * 任务真实状态：标记为「已导入」但服务已被删除时返回「服务已删除」。
     *
     * <p>否则历史页会显示「已导入」，用户去服务清单却找不到对应服务，
     * 容易误判为导入未同步。</p>
     *
     * <p>这里只用仓库判存在，不能调 {@code gatewayService.detail}：
     * 它抛出的 BizException 会把外层事务标记为 rollback-only，
     * 即便这里捕获也会导致提交时抛 UnexpectedRollbackException。</p>
     */
    private String effectiveStatus(McpImportJobEntity job) {
        if (!"已导入".equals(job.getStatus())) {
            return job.getStatus();
        }
        String serviceId = job.getImportedServiceId();
        if (serviceId == null || serviceId.isBlank() || serviceRepository.findById(serviceId).isEmpty()) {
            return "服务已删除";
        }
        return job.getStatus();
    }

    /** 任务详情（确认页刷新候选清单用） */
    @Transactional(readOnly = true)
    public McpImportDtos.ParseResult jobDetail(String jobId) {
        McpImportJobEntity job = require(jobId);
        List<McpImportDtos.CandidateTool> tools = readTools(job.getResultJson());
        return new McpImportDtos.ParseResult(
                job.getId(), job.getRepoUrl(), job.getRepoType(), job.getOwner(), job.getRepo(),
                job.getBranch(), "", job.getParseMode(), job.getSummary(), job.getFilesAnalyzed(),
                job.getRepo() == null ? "" : job.getRepo().toLowerCase(Locale.ROOT) + "-mcp",
                null, tools);
    }

    /* ============================================================
     * 内部工具
     * ============================================================ */

    /** 定位任务并校验租户权限 */
    private McpImportJobEntity require(String id) {
        if (id == null || id.isBlank()) {
            throw BizException.badRequest("导入任务 ID 不能为空");
        }
        return jobRepository.findById(id)
                .filter(job -> tenantScope.canAccess(job.getTenantId()))
                .orElseThrow(() -> BizException.notFound("导入任务不存在或无权访问：" + id));
    }

    /** 读取任务中的候选工具清单 */
    private List<McpImportDtos.CandidateTool> readTools(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json,
                    objectMapper.getTypeFactory().constructParametricType(List.class,
                            McpImportDtos.CandidateTool.class));
        } catch (Exception e) {
            log.warn("候选工具清单反序列化失败：{}", e.getMessage());
            return List.of();
        }
    }

    /** 候选工具数量（历史视图展示用） */
    private int readToolCount(String json) {
        return readTools(json).size();
    }

    /** 摘要截断 */
    private String abbreviate(String text, int limit) {
        if (text == null) {
            return "";
        }
        return text.length() <= limit ? text : text.substring(0, limit) + "…";
    }
}

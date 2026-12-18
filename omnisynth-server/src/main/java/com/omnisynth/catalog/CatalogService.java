package com.omnisynth.catalog;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.approval.ApprovalService;
import com.omnisynth.audit.AuditService;
import com.omnisynth.notification.NotificationService;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 组件中心与原子库服务。
 */
@Service
public class CatalogService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    static final Set<String> COMPONENT_CATEGORIES = Set.of(
            "RAG", "工具适配", "HITL", "安全脱敏", "多模态", "留痕审计");
    private static final Set<String> ATOM_CATEGORIES = Set.of(
            "知识问答", "内容生成", "审核检测", "数据分析");

    private final ComponentRepository componentRepository;
    private final AtomRepository atomRepository;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final SkillMetaParser skillMetaParser;
    private final ApprovalService approvalService;
    private final SkillScanService skillScanService;
    private final NotificationService notificationService;

    public CatalogService(ComponentRepository componentRepository, AtomRepository atomRepository,
                          AuditService auditService, ObjectMapper objectMapper,
                          SkillMetaParser skillMetaParser, ApprovalService approvalService,
                          SkillScanService skillScanService, NotificationService notificationService) {
        this.componentRepository = componentRepository;
        this.atomRepository = atomRepository;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.skillMetaParser = skillMetaParser;
        this.approvalService = approvalService;
        this.skillScanService = skillScanService;
        this.notificationService = notificationService;
    }

    /* ============================ 组件 ============================ */

    @Transactional(readOnly = true)
    public List<CatalogDtos.ComponentView> listComponents(String category) {
        return componentRepository.findAllByOrderByUpdatedAtDesc().stream()
                .filter(c -> category == null || category.isBlank() || category.equals(c.getCategory()))
                .map(this::toComponentView).toList();
    }

    @Transactional
    public CatalogDtos.ComponentView createComponent(CatalogDtos.ComponentRequest request) {
        String name = request.name().trim();
        if (componentRepository.existsByName(name)) {
            throw BizException.conflict("组件名称已存在：" + name);
        }
        ComponentEntity entity = new ComponentEntity();
        entity.setId(Ids.next("comp"));
        applyComponent(entity, request);
        entity.setUpdatedAt(LocalDateTime.now());
        componentRepository.save(entity);
        auditService.success("新建组件", entity.getName(), "组件", entity.getCategory());
        return toComponentView(entity);
    }

    @Transactional
    public CatalogDtos.ComponentView updateComponent(String id, CatalogDtos.ComponentRequest request) {
        ComponentEntity entity = componentRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("组件不存在：" + id));
        applyComponent(entity, request);
        entity.setUpdatedAt(LocalDateTime.now());
        componentRepository.save(entity);
        auditService.success("更新组件", entity.getName(), "组件", entity.getStatus());
        return toComponentView(entity);
    }

    @Transactional
    public void deleteComponent(String id) {
        ComponentEntity entity = componentRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("组件不存在：" + id));
        // T-M3-15：沿用 MCP 服务的约束，已上架组件/技能一旦被删除，工作流与技能调用会直接失效，
        // 因此必须先下架再删除
        if ("已上架".equals(entity.getStatus())) {
            throw BizException.conflict("「" + entity.getName() + "」已上架，请先下架后再删除");
        }
        componentRepository.delete(entity);
        auditService.success("删除组件", entity.getName(), "组件", id);
    }

    /**
     * 技能上下架（T-M3-15）。
     *
     * <p>只允许「已上架 → 已下架」与「已下架 → 待上架」两种迁移：
     * 上架必须走审批（T-M3-11）与安全扫描，这里不能绕过。</p>
     */
    @Transactional
    public CatalogDtos.SkillCardView changeSkillStatus(String componentId, String status) {
        ComponentEntity entity = componentRepository.findById(componentId)
                .orElseThrow(() -> BizException.notFound("技能不存在：" + componentId));
        SkillMeta meta = readSkillMeta(entity);
        if (meta == null || !meta.isSkill()) {
            throw BizException.badRequest("该组件不是技能：" + entity.getName());
        }
        String current = entity.getStatus();
        boolean offline = "已下架".equals(status) && "已上架".equals(current);
        boolean restore = "待上架".equals(status) && "已下架".equals(current);
        if (!offline && !restore) {
            throw BizException.badRequest(restore
                    ? "技能当前为「" + current + "」，不可恢复上架队列"
                    : "仅支持把已上架技能下架，或把已下架技能退回待上架；重新上架请提交审批");
        }
        entity.setStatus(status);
        entity.setUpdatedAt(LocalDateTime.now());
        componentRepository.save(entity);
        auditService.success(offline ? "下架技能" : "恢复技能待上架",
                entity.getName(), "技能", meta.alias());
        return toSkillCard(entity);
    }

    /**
     * 技能广场列表（T-M3-06）。
     *
     * <p>不是独立数据源：直接过滤组件中心里 {@code skillMeta.skill=true} 的记录，
     * 用量、状态、分类与组件广场完全同口径，避免两边数字对不上。</p>
     *
     * @param keyword  关键字，匹配名称 / 别名 / 描述 / 触发条件
     * @param category 组件分类筛选
     */
    @Transactional(readOnly = true)
    public CatalogDtos.SkillSquareView listSkills(String keyword, String category) {
        String kw = keyword == null ? null : keyword.trim().toLowerCase();
        List<ComponentEntity> all = componentRepository.findAllByOrderByUpdatedAtDesc();
        List<CatalogDtos.SkillCardView> items = all.stream()
                .map(this::toSkillCard)
                .filter(java.util.Objects::nonNull)
                .filter(card -> category == null || category.isBlank() || category.equals(card.category()))
                .filter(card -> kw == null || kw.isBlank() || matchesKeyword(card, kw))
                .toList();

        // 分类计数按全量技能统计，不含关键字过滤——否则筛选后角标会随搜索跳动
        Map<String, Long> counts = new TreeMap<>();
        for (CatalogDtos.SkillCardView card : all.stream().map(this::toSkillCard)
                .filter(java.util.Objects::nonNull).toList()) {
            counts.merge(card.category() == null ? "未分类" : card.category(), 1L, Long::sum);
        }
        return new CatalogDtos.SkillSquareView(items.size(), counts, items);
    }

    private boolean matchesKeyword(CatalogDtos.SkillCardView card, String kw) {
        return contains(card.name(), kw) || contains(card.alias(), kw) || contains(card.description(), kw)
                || card.triggers().stream().anyMatch(t -> contains(t, kw));
    }

    private boolean contains(String value, String kw) {
        return value != null && value.toLowerCase().contains(kw);
    }

    /** 组件转技能卡片；非技能组件返回 null，由调用方过滤 */
    private CatalogDtos.SkillCardView toSkillCard(ComponentEntity entity) {
        SkillMeta meta = readSkillMeta(entity);
        if (meta == null || !meta.isSkill()) {
            return null;
        }
        String target = meta.atomId() != null ? meta.atomId()
                : meta.workflowId() != null ? meta.workflowId() : meta.toolName();
        return new CatalogDtos.SkillCardView(entity.getId(), entity.getName(), meta.alias(),
                entity.getCategory(), entity.getVersion(), entity.getDescription(),
                meta.runtime() == null ? null : meta.runtime().name(), target,
                meta.triggers() == null ? List.of() : meta.triggers(),
                meta.inputs() == null ? 0 : meta.inputs().size(),
                meta.outputs() == null ? 0 : meta.outputs().size(),
                entity.getCalls(), entity.getSuccessRate(), entity.getStatus(),
                meta.skillDependencies() == null ? List.of() : meta.skillDependencies(),
                entity.getUpdatedAt() == null ? null : TIME_FMT.format(entity.getUpdatedAt()));
    }

    /**
     * 导入 SKILL.md 把既有组件升为技能（T-M3-02 / T-M3-03）。
     *
     * <p>无论是新建还是覆盖，最终都落在同一个 {@code ComponentEntity} 上，
     * 不产生技能表，符合「数据一体」约束。</p>
     *
     * @param id        目标组件 ID；为空表示按 SKILL.md 的 name 新建
     * @param content   SKILL.md 全文
     * @param overwrite 目标已存在时是否覆盖；false 则冲突报错
     */
    @Transactional
    public CatalogDtos.SkillImportResult importSkillMarkdown(String id, String content, boolean overwrite) {
        SkillMetaParser.ParseResult parsed = skillMetaParser.parse(content);
        SkillMeta meta = parsed.meta();

        ComponentEntity entity;
        if (id != null && !id.isBlank()) {
            entity = componentRepository.findById(id)
                    .orElseThrow(() -> BizException.notFound("组件不存在：" + id));
        } else {
            String name = parsed.meta().alias();
            ComponentEntity existing = findComponentByAlias(meta.alias());
            if (existing != null) {
                if (!overwrite) {
                    throw BizException.conflict("已存在同别名的技能：" + meta.alias()
                            + "（组件 " + existing.getId() + "），如需更新请开启覆盖");
                }
                entity = existing;
            } else {
                entity = new ComponentEntity();
                entity.setId(Ids.next("comp"));
                entity.setName(name);
                entity.setCategory(defaultIfBlank(
                        defaultIfBlank(parsed.category(), "工具适配"), "工具适配"));
                entity.setStatus("待上架");
            }
        }

        // 名称与分类允许由 SKILL.md 覆盖，但类别必须落在既有分类内，避免前端筛选器出现孤立分类
        if (parsed.category() != null && COMPONENT_CATEGORIES.contains(parsed.category())) {
            entity.setCategory(parsed.category());
        }
        if (entity.getCategory() == null) {
            entity.setCategory("工具适配");
        }
        // T-M3-14：版本号由平台按定义变更自动进位，已存在技能不再接受 SKILL.md 里的 version 覆盖，
        // 否则每次导入都把版本打回 v1.0，历史版本信息会丢失
        boolean existedSkill = entity.getSkillMetaJson() != null;
        if (parsed.version() != null && !existedSkill) {
            entity.setVersion(parsed.version());
        }
        String oldVersion = entity.getVersion();
        boolean definitionChanged = isDefinitionChanged(entity, meta, parsed);
        if (definitionChanged) {
            entity.setVersion(bumpVersion(oldVersion));
        }
        if (parsed.description() != null) {
            entity.setDescription(truncate(parsed.description(), 500));
        }
        entity.setSkillMetaJson(writeSkillMeta(meta));
        entity.setUpdatedAt(LocalDateTime.now());
        componentRepository.save(entity);
        auditService.success(id == null ? "导入技能包" : "更新技能包",
                entity.getName(), "技能", meta.alias() + " / " + meta.runtime());
        if (definitionChanged) {
            notifySkillUpdated(entity, meta, oldVersion);
        }
        return new CatalogDtos.SkillImportResult(entity.getId(), parsed.meta(), parsed.description(),
                entity.getCategory(), entity.getVersion(), parsed.warnings());
    }

    /** 技能定义是否变化：比对运行时目标、输入输出契约、触发条件这三类影响调用方的内容 */
    private boolean isDefinitionChanged(ComponentEntity entity, SkillMeta incoming,
                                        SkillMetaParser.ParseResult parsed) {
        SkillMeta current = readSkillMeta(entity);
        if (current == null || !current.isSkill()) {
            return false;
        }
        if (current.runtime() != incoming.runtime()
                || !java.util.Objects.equals(current.atomId(), incoming.atomId())
                || !java.util.Objects.equals(current.workflowId(), incoming.workflowId())
                || !java.util.Objects.equals(current.toolName(), incoming.toolName())) {
            return true;
        }
        if (!java.util.Objects.equals(fieldSignature(current.inputs()), fieldSignature(incoming.inputs()))
                || !java.util.Objects.equals(fieldSignature(current.outputs()),
                fieldSignature(incoming.outputs()))) {
            return true;
        }
        // 触发条件影响自动匹配结果，变化也算定义变更
        List<String> oldTriggers = current.triggers() == null ? List.of() : current.triggers();
        List<String> newTriggers = incoming.triggers() == null ? List.of() : incoming.triggers();
        return !oldTriggers.equals(newTriggers);
    }

    private List<String> fieldSignature(List<SkillMeta.SkillField> fields) {
        if (fields == null) {
            return List.of();
        }
        return fields.stream()
                .map(f -> f.name() + ":" + f.type() + ":" + f.required())
                .toList();
    }

    /** 版本号进位：v1.2 → v1.3，v1 → v1.1，非法格式回退 v1.1 */
    private String bumpVersion(String version) {
        if (version == null || version.isBlank()) {
            return "v1.1";
        }
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("^v?(\\d+)(?:\\.(\\d+))?(?:\\.(\\d+))?$")
                .matcher(version.trim());
        if (!matcher.matches()) {
            return "v1.1";
        }
        int major = Integer.parseInt(matcher.group(1));
        String minorText = matcher.group(2);
        String patchText = matcher.group(3);
        if (patchText != null) {
            return "v" + major + "." + Integer.parseInt(minorText) + "." + (Integer.parseInt(patchText) + 1);
        }
        int minor = minorText == null ? 0 : Integer.parseInt(minorText);
        return "v" + major + "." + (minor + 1);
    }

    /**
     * 向「已添加该技能」的用户推送版本更新（T-M3-14）。
     *
     * <p>组件中心没有单独的使用记录表，这里按审计日志中该技能的操作人聚合，
     * 排除本次修改者本人，避免自己给自己发通知。</p>
     */
    private void notifySkillUpdated(ComponentEntity entity, SkillMeta meta, String oldVersion) {
        String actor = com.omnisynth.common.ActorContext.get();
        String newVersion = entity.getVersion();
        Set<String> receivers = auditService.recentActorsOf(entity.getName(), "技能");
        receivers.remove(actor);
        for (String receiver : receivers) {
            notificationService.notify(receiver, "技能已更新：" + entity.getName(),
                    "「" + meta.alias() + "」已从 " + oldVersion + " 更新到 " + newVersion
                            + "，输入输出契约可能变化，请确认既有调用是否兼容",
                    "技能", "SKILL", entity.getId());
        }
    }

    /** 按技能别名查重（租户内唯一） */
    private ComponentEntity findComponentByAlias(String alias) {
        if (alias == null || alias.isBlank()) {
            return null;
        }
        for (ComponentEntity candidate : componentRepository.findAll()) {
            SkillMeta meta = readSkillMeta(candidate);
            if (meta != null && meta.isSkill() && alias.equals(meta.alias())) {
                return candidate;
            }
        }
        return null;
    }

    private String writeSkillMeta(SkillMeta meta) {
        try {
            return objectMapper.writeValueAsString(meta);
        } catch (Exception e) {
            throw BizException.badRequest("技能元数据序列化失败：" + e.getMessage());
        }
    }

    private String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    /**
     * 提交技能上架审核（T-M3-11）。
     *
     * <p>与 Agent / 工作流共用发布审批：只建 {@code SKILL} 类型审批单并流转状态，
     * 审批通过由 ApprovalService 把组件状态写回，技能侧不保存独立审核记录。</p>
     * <p>注意：技能本身已有「待上架」状态，这里不再改状态，只保证审批单存在，
     * 避免审批被驳回后技能状态与审批单不一致。</p>
     */
    @Transactional
    public CatalogDtos.SkillSubmitView submitSkillForApproval(String componentId) {
        ComponentEntity entity = componentRepository.findById(componentId)
                .orElseThrow(() -> BizException.notFound("组件不存在：" + componentId));
        SkillMeta meta = readSkillMeta(entity);
        if (meta == null || !meta.isSkill()) {
            throw BizException.badRequest("该组件不是技能，无法提交上架审核：" + entity.getName());
        }
        if ("已下架".equals(entity.getStatus())) {
            throw BizException.conflict("技能已下架，请先恢复后再提交上架");
        }
        // T-M3-12：上架前先过安全扫描，高危项（注入、硬编码凭据、路径穿越等）直接拒绝
        com.omnisynth.developer.DeveloperDtos.ScanResult scan =
                skillScanService.scan(entity.getId(), null);
        if (!skillScanService.passed(scan)) {
            throw BizException.badRequest("技能未通过安全扫描（" + scan.score() + " 分），请先整改后重新提交："
                    + scan.findings().stream().filter(f -> "高".equals(f.level()))
                    .map(f -> f.item()).findFirst().orElse("存在高危项"));
        }
        // 快照留存提交时的技能定义，审批人可据此判断本次上架内容
        approvalService.createRequest("SKILL", entity.getId(), entity.getName(),
                entity.getVersion(), writeSkillMeta(meta));
        auditService.success("提交技能上架", entity.getName(), "技能", meta.alias());
        return new CatalogDtos.SkillSubmitView(entity.getId(), meta.alias(), null, entity.getStatus());
    }

    /* ============================ 原子 ============================ */

    @Transactional(readOnly = true)
    public List<CatalogDtos.AtomView> listAtoms(String category) {
        return atomRepository.findAllByOrderByUpdatedAtDesc().stream()
                .filter(a -> category == null || category.isBlank() || category.equals(a.getCategory()))
                .map(this::toAtomView).toList();
    }

    @Transactional
    public CatalogDtos.AtomView createAtom(CatalogDtos.AtomRequest request) {
        String name = request.name().trim();
        if (atomRepository.existsByName(name)) {
            throw BizException.conflict("原子组件名称已存在：" + name);
        }
        AtomEntity entity = new AtomEntity();
        entity.setId(Ids.next("atom"));
        applyAtom(entity, request);
        entity.setUpdatedAt(LocalDateTime.now());
        atomRepository.save(entity);
        auditService.success("新建原子组件", entity.getName(), "原子组件", entity.getCategory());
        return toAtomView(entity);
    }

    @Transactional
    public CatalogDtos.AtomView updateAtom(String id, CatalogDtos.AtomRequest request) {
        AtomEntity entity = atomRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("原子组件不存在：" + id));
        applyAtom(entity, request);
        entity.setUpdatedAt(LocalDateTime.now());
        atomRepository.save(entity);
        auditService.success("更新原子组件", entity.getName(), "原子组件", entity.getStatus());
        return toAtomView(entity);
    }

    @Transactional
    public void deleteAtom(String id) {
        AtomEntity entity = atomRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("原子组件不存在：" + id));
        atomRepository.delete(entity);
        auditService.success("删除原子组件", entity.getName(), "原子组件", id);
    }

    @Transactional(readOnly = true)
    public CatalogDtos.StatsView stats() {
        long components = componentRepository.count();
        long atoms = atomRepository.count();
        long online = componentRepository.findAll().stream()
                .filter(c -> "已上架".equals(c.getStatus())).count();
        long calls = componentRepository.findAll().stream().mapToLong(ComponentEntity::getCalls).sum();
        return new CatalogDtos.StatsView(components, atoms, online, calls);
    }

    /* ============================ 内部 ============================ */

    private void applyComponent(ComponentEntity entity, CatalogDtos.ComponentRequest request) {
        if (!COMPONENT_CATEGORIES.contains(request.category())) {
            throw BizException.badRequest("不支持的组件分类：" + request.category());
        }
        entity.setName(request.name().trim());
        entity.setCategory(request.category());
        entity.setVersion(defaultIfBlank(request.version(), "v1.0"));
        entity.setDescription(request.description());
        entity.setDependenciesJson(write(request.dependencies()));
        entity.setStatus(defaultIfBlank(request.status(), "待上架"));
        if (request.calls() != null) {
            entity.setCalls(Math.max(0, request.calls()));
        }
        if (request.successRate() != null) {
            entity.setSuccessRate(request.successRate());
        }
        applySkillMeta(entity, request.skillMeta());
    }

    /**
     * 写入技能元数据（T-M3-01）。
     *
     * <p>传 null 表示保持原状（表单只改描述时不会误清空技能形态）；
     * 传 {@code skill=false} 的元数据才表示显式退回普通组件。</p>
     */
    private void applySkillMeta(ComponentEntity entity, SkillMeta meta) {
        if (meta == null) {
            return;
        }
        if (meta.isSkill()) {
            SkillMetaValidator.validate(meta);
        }
        entity.setSkillMetaJson(dataToJson(meta));
    }

    private void applyAtom(AtomEntity entity, CatalogDtos.AtomRequest request) {
        if (!ATOM_CATEGORIES.contains(request.category())) {
            throw BizException.badRequest("不支持的原子分类：" + request.category());
        }
        entity.setName(request.name().trim());
        entity.setCategory(request.category());
        entity.setEngine(defaultIfBlank(request.engine(), "本地引擎"));
        entity.setDescription(request.description());
        entity.setVersion(defaultIfBlank(request.version(), "v1.0"));
        entity.setStatus(defaultIfBlank(request.status(), "可用"));
        if (request.calls() != null) {
            entity.setCalls(Math.max(0, request.calls()));
        }
        if (request.p95() != null) {
            entity.setP95(Math.max(0, request.p95()));
        }
        if (request.successRate() != null) {
            entity.setSuccessRate(request.successRate());
        }
    }

    private CatalogDtos.ComponentView toComponentView(ComponentEntity entity) {
        return new CatalogDtos.ComponentView(entity.getId(), entity.getName(), entity.getCategory(),
                entity.getVersion(), entity.getDescription(), readList(entity.getDependenciesJson()),
                entity.getCalls(), entity.getSuccessRate(), entity.getStatus(),
                entity.getUpdatedAt() == null ? "" : entity.getUpdatedAt().format(TIME_FMT),
                readSkillMeta(entity));
    }

    /** 反序列化技能元数据；脏 JSON 不让整张列表 500，降级为 null 并由日志暴露 */
    private SkillMeta readSkillMeta(ComponentEntity entity) {
        String json = entity.getSkillMetaJson();
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, SkillMeta.class);
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(CatalogService.class)
                    .warn("技能元数据解析失败，按普通组件处理：component={} 原因={}", entity.getId(), e.getMessage());
            return null;
        }
    }

    private String dataToJson(SkillMeta meta) {
        try {
            return objectMapper.writeValueAsString(meta);
        } catch (Exception e) {
            throw BizException.badRequest("技能元数据序列化失败：" + e.getMessage());
        }
    }

    private CatalogDtos.AtomView toAtomView(AtomEntity entity) {
        return new CatalogDtos.AtomView(entity.getId(), entity.getName(), entity.getCategory(),
                entity.getEngine(), entity.getDescription(), entity.getVersion(),
                entity.getCalls(), entity.getP95(), entity.getSuccessRate(), entity.getStatus(),
                entity.getUpdatedAt() == null ? "" : entity.getUpdatedAt().format(TIME_FMT));
    }

    private List<String> readList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }

    private String write(List<String> values) {
        try {
            return objectMapper.writeValueAsString(values == null ? List.of() : values);
        } catch (Exception e) {
            return "[]";
        }
    }

    private String defaultIfBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }
}

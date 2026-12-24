package com.omnisynth.agent;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.approval.ApprovalService;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 智能体服务。
 *
 * <p>覆盖智能体的完整生命周期：新建草稿、保存配置、提交审核、灰度发布、
 * 正式上线、下线与删除，并提供收藏能力。所有管理动作写入审计日志。</p>
 */
@Service
public class AgentService {

    private static final Logger log = LoggerFactory.getLogger(AgentService.class);
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final AgentRepository agentRepository;
    private final AgentFavoriteRepository favoriteRepository;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final ApprovalService approvalService;
    private final com.omnisynth.common.TenantScope tenantScope;
    private final com.omnisynth.square.SubscriptionService subscriptionService;
    private final com.omnisynth.eval.RegressionGate regressionGate;
    /** 外部接入密钥加解密：只落 aes: 密文引用，接口下发时脱敏 */
    private final com.omnisynth.secret.LocalSecretProvider secretProvider;

    public AgentService(AgentRepository agentRepository, AgentFavoriteRepository favoriteRepository,
                        AuditService auditService, ObjectMapper objectMapper,
                        ApprovalService approvalService,
                        com.omnisynth.common.TenantScope tenantScope,
                        com.omnisynth.square.SubscriptionService subscriptionService,
                        com.omnisynth.eval.RegressionGate regressionGate,
                        com.omnisynth.secret.LocalSecretProvider secretProvider) {
        this.agentRepository = agentRepository;
        this.favoriteRepository = favoriteRepository;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.approvalService = approvalService;
        this.tenantScope = tenantScope;
        this.subscriptionService = subscriptionService;
        this.regressionGate = regressionGate;
        this.secretProvider = secretProvider;
    }

    /* ============================================================
     * 查询
     * ============================================================ */

    @Transactional(readOnly = true)
    public List<AgentDtos.AgentView> list(String status, String domain, String keyword, String owner) {
        String actor = ActorContext.get();
        Set<String> favorites = favoriteIds(actor);
        String kw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        return agentRepository.findAllByOrderByUpdatedAtDesc().stream()
                .filter(a -> tenantScope.canAccess(a.getTenantId()))
                .filter(a -> status == null || status.isBlank() || status.equals(a.getStatus()))
                .filter(a -> domain == null || domain.isBlank() || domain.equals(a.getDomain()))
                .filter(a -> owner == null || owner.isBlank() || owner.equals(a.getOwner()))
                .filter(a -> kw.isEmpty()
                        || contains(a.getName(), kw)
                        || contains(a.getDomain(), kw)
                        || contains(a.getDescription(), kw))
                .map(a -> toView(a, favorites.contains(a.getId())))
                .toList();
    }

    @Transactional(readOnly = true)
    public AgentDtos.AgentView detail(String id) {
        AgentEntity entity = require(id);
        return toView(entity, favoriteRepository.existsByOwnerAndAgentId(ActorContext.get(), id));
    }

    /**
     * 仅更新头像。
     *
     * <p>头像属于展示层的个性化配置，不进入版本链、不影响提示词/模型等业务配置，
     * 因此不受「已上线 / 待审核禁止编辑」的生命周期状态限制，系统设置中可随时更换。</p>
     */
    @Transactional
    public AgentDtos.AgentView updateAvatar(String id, String avatar) {
        AgentEntity entity = require(id);
        // 空串或 null 一律视为清除头像，前端回退到按形态渲染的默认图标
        entity.setAvatar(avatar == null || avatar.isBlank() ? null : avatar);
        entity.setUpdatedAt(LocalDateTime.now());
        agentRepository.save(entity);
        return toView(entity, favoriteRepository.existsByOwnerAndAgentId(ActorContext.get(), id));
    }

    @Transactional(readOnly = true)
    public AgentDtos.StatsView stats() {
        // 与列表接口使用同一租户口径，保证控制台与门户展示的「已上线」数量始终一致
        List<AgentEntity> all = agentRepository.findAll().stream()
                .filter(a -> tenantScope.canAccess(a.getTenantId()))
                .toList();
        long online = all.stream().filter(a -> "已上线".equals(a.getStatus())).count();
        long gray = all.stream().filter(a -> "灰度中".equals(a.getStatus())).count();
        long pending = all.stream().filter(a -> "待审核".equals(a.getStatus())).count();
        long draft = all.stream().filter(a -> "草稿".equals(a.getStatus())).count();
        return new AgentDtos.StatsView(all.size(), online, gray, pending, draft);
    }

    /* ============================================================
     * 生命周期
     * ============================================================ */

    @Transactional
    public AgentDtos.AgentView create(AgentDtos.AgentRequest request) {
        String name = request.name().trim();
        if (agentRepository.existsByName(name)) {
            throw BizException.conflict("智能体名称已存在：" + name);
        }
        AgentEntity entity = new AgentEntity();
        entity.setId(Ids.next("agent"));
        entity.setName(name);
        entity.setOwner(defaultIfBlank(request.owner(), ActorContext.get()));
        entity.setStatus("草稿");
        entity.setVersion("v0.1");
        entity.setCreatedAt(LocalDateTime.now());
        apply(entity, request);
        initVersions(entity);
        agentRepository.save(entity);
        auditService.success("新建智能体", entity.getName(), "智能体", "创建草稿");
        return toView(entity, false);
    }

    @Transactional
    public AgentDtos.AgentView update(String id, AgentDtos.AgentRequest request) {
        AgentEntity entity = require(id);
        // 待审核 / 灰度中 / 已上线不允许直接改配置：避免线上版本与审批版本脱节
        if (!Set.of("草稿", "已下线").contains(entity.getStatus())) {
            throw BizException.conflict("当前状态为「" + entity.getStatus() + "」，请先下线或等待审批结束后再编辑");
        }
        String name = request.name().trim();
        if (!entity.getName().equals(name) && agentRepository.existsByName(name)) {
            throw BizException.conflict("智能体名称已存在：" + name);
        }
        entity.setName(name);
        apply(entity, request);
        agentRepository.save(entity);
        // 用户可自填版本号（受控）：留空则按规则自动递增
        String customVersion = (request.version() == null || request.version().isBlank())
                ? null : normalizeCustomVersion(entity, request.version());
        recordVersion(entity, customVersion == null ? nextVersion(entity.getVersion()) : customVersion,
                "保存工作台配置");
        auditService.success("更新智能体", entity.getName(), "智能体", "保存工作台配置");
        return toView(entity, favoriteRepository.existsByOwnerAndAgentId(ActorContext.get(), id));
    }

    @Transactional
    public void delete(String id) {
        AgentEntity entity = require(id);
        // 只有创建人本人可删：复制出的草稿责任人就是复制者，他人草稿不应被误删
        String actor = ActorContext.get();
        if (!Objects.equals(entity.getOwner(), actor)) {
            throw BizException.conflict("仅创建人可删除该智能体（责任人：" + entity.getOwner() + "）");
        }
        // 只有未上架的对象允许删除，保留审批与线上运行记录
        if (!Set.of("草稿", "已下线").contains(entity.getStatus())) {
            throw BizException.conflict("仅草稿或已下线智能体可删除，请先下线");
        }
        // 先清理收藏关系，避免残留脏数据
        favoriteRepository.deleteByAgentId(id);
        agentRepository.delete(entity);
        auditService.success("删除智能体", entity.getName(), "智能体", "删除智能体及其收藏关系");
    }

    /** 保存草稿：仅草稿或已下线可回到草稿继续编辑 */
    @Transactional
    public AgentDtos.AgentView saveDraft(String id) {
        AgentEntity entity = require(id);
        requireStatus(entity, Set.of("草稿", "已下线"), "保存草稿");
        entity.setStatus("草稿");
        entity.setUpdatedAt(LocalDateTime.now());
        agentRepository.save(entity);
        auditService.success("保存草稿", entity.getName(), "智能体", "状态变更为 草稿");
        return toView(entity, favoriteRepository.existsByOwnerAndAgentId(ActorContext.get(), id));
    }

    /** 提交审核：草稿 / 已下线可提交，并生成统一审批单 */
    @Transactional
    public AgentDtos.AgentView submitReview(String id) {
        AgentEntity entity = require(id);
        requireStatus(entity, Set.of("草稿", "已下线"), "提交审核");
        entity.setStatus("待审核");
        entity.setUpdatedAt(LocalDateTime.now());
        agentRepository.save(entity);
        approvalService.createRequest("AGENT", entity.getId(), entity.getName(),
                entity.getVersion(), snapshot(entity));
        auditService.success("提交审核", entity.getName(), "智能体", "版本 " + entity.getVersion() + " 进入待审核");
        return toView(entity, favoriteRepository.existsByOwnerAndAgentId(ActorContext.get(), id));
    }

    /** 正式上线：审批通过进入灰度后，才允许全量发布 */
    @Transactional
    public AgentDtos.AgentView goLive(String id) {
        AgentEntity entity = require(id);
        requireStatus(entity, Set.of("灰度中"), "正式上线（需先由审批中心审核通过进入灰度）");
        // T-M9-06 回归门禁：通过率不达标一律拦截进入正式灰度后的放量，阈值 omni.eval.passThreshold
        regressionGate.enforce(entity.getId(), entity.getName());
        entity.setStatus("已上线");
        entity.setUpdatedAt(LocalDateTime.now());
        agentRepository.save(entity);
        // 正式发布升主版本（v0.9 → v1.0），并把上线这一刻的配置固化为该版本快照
        recordVersion(entity, nextReleaseVersion(entity.getVersion()), "正式上线");
        auditService.success("正式上线", entity.getName(), "智能体", "版本 " + entity.getVersion() + " 已上线");
        // 订阅推送（T-M12-06）：上架后主动通知订阅者，开发者本人跳过
        subscriptionService.notifySubscribers(com.omnisynth.square.SubscriptionService.TYPE_AGENT, id,
                "你订阅的智能体已上线", "「" + entity.getName() + "」已正式上线，可直接使用");
        return toView(entity, favoriteRepository.existsByOwnerAndAgentId(ActorContext.get(), id));
    }

    /** 下线：灰度中 / 已上线可下线 */
    @Transactional
    public AgentDtos.AgentView offline(String id) {
        AgentEntity entity = require(id);
        requireStatus(entity, Set.of("灰度中", "已上线"), "下线");
        entity.setStatus("已下线");
        entity.setUpdatedAt(LocalDateTime.now());
        agentRepository.save(entity);
        auditService.success("下线智能体", entity.getName(), "智能体", "状态变更为 已下线");
        return toView(entity, favoriteRepository.existsByOwnerAndAgentId(ActorContext.get(), id));
    }

    /** 状态守卫：只允许在指定状态下执行动作 */
    private void requireStatus(AgentEntity entity, Set<String> allowed, String action) {
        if (!allowed.contains(entity.getStatus())) {
            throw BizException.conflict("当前状态为「" + entity.getStatus() + "」，不能" + action);
        }
    }

    /** 提交审核时的配置快照，审批人据此判断变更内容 */
    private String snapshot(AgentEntity entity) {
        try {
            return objectMapper.writeValueAsString(toView(entity, false));
        } catch (Exception e) {
            log.warn("智能体审批快照序列化失败：{}", entity.getId(), e);
            return "{}";
        }
    }

    /* ============================================================
     * 版本历史：查看 / 对比 / 回滚
     * ============================================================ */

    @Transactional(readOnly = true)
    public List<AgentDtos.VersionItem> versions(String id) {
        return readVersions(require(id));
    }

    @Transactional(readOnly = true)
    public AgentDtos.VersionSnapshot version(String id, String version) {
        Snapshot snapshot = readSnapshots(require(id)).get(version);
        if (snapshot == null) {
            throw BizException.notFound("版本快照不存在：" + version);
        }
        return new AgentDtos.VersionSnapshot(snapshot.version(), snapshot.savedAt(),
                snapshot.operator(), snapshot.note(), snapshot.config());
    }

    @Transactional(readOnly = true)
    public AgentDtos.VersionDiff compare(String id, String left, String right) {
        Map<String, Snapshot> snapshots = readSnapshots(require(id));
        Snapshot l = snapshots.get(left);
        Snapshot r = snapshots.get(right);
        if (l == null || r == null) {
            throw BizException.notFound("版本快照不存在：" + (l == null ? left : right));
        }
        List<String> changed = new java.util.ArrayList<>();
        java.util.Set<String> keys = new java.util.LinkedHashSet<>(l.config().keySet());
        keys.addAll(r.config().keySet());
        for (String key : keys) {
            if (!java.util.Objects.equals(l.config().get(key), r.config().get(key))) {
                changed.add(key);
            }
        }
        return new AgentDtos.VersionDiff(left, right, changed, l.config(), r.config(),
                "变更字段 " + changed.size() + " 个");
    }

    /** 回滚：恢复历史配置并生成新版本，保留追溯链 */
    @Transactional
    public AgentDtos.AgentView rollback(String id, String version) {
        AgentEntity entity = require(id);
        requireStatus(entity, Set.of("草稿", "已下线"), "回滚版本");
        Snapshot snapshot = readSnapshots(entity).get(version);
        if (snapshot == null) {
            throw BizException.notFound("版本快照不存在：" + version);
        }
        applyConfig(entity, snapshot.config());
        agentRepository.save(entity);
        recordVersion(entity, "回滚自 " + version);
        auditService.success("回滚智能体版本", entity.getName(), "智能体", "回滚自 " + version);
        return toView(entity, favoriteRepository.existsByOwnerAndAgentId(ActorContext.get(), id));
    }

    private void initVersions(AgentEntity entity) {
        String savedAt = LocalDateTime.now().format(TIME_FMT);
        entity.setVersionsJson(write(List.of(new AgentDtos.VersionItem("v0.1", savedAt,
                entity.getOwner(), "初始版本"))));
        Map<String, Snapshot> snapshots = new java.util.LinkedHashMap<>();
        snapshots.put("v0.1", new Snapshot("v0.1", savedAt, entity.getOwner(), "初始版本", captureConfig(entity)));
        entity.setVersionsSnapshotJson(writeSnapshots(snapshots));
    }

    private void recordVersion(AgentEntity entity, String note) {
        recordVersion(entity, nextVersion(entity.getVersion()), note);
    }

    /**
     * 记录版本快照。
     *
     * <p>调用方必须先把最新配置写入 entity 再调用本方法，否则快照抓到的会是上一次的配置。</p>
     */
    private void recordVersion(AgentEntity entity, String version, String note) {
        String savedAt = LocalDateTime.now().format(TIME_FMT);
        entity.setVersion(version);
        List<AgentDtos.VersionItem> versions = new ArrayList<>(readVersions(entity));
        versions.add(0, new AgentDtos.VersionItem(version, savedAt, ActorContext.get(), note));
        entity.setVersionsJson(write(versions));
        Map<String, Snapshot> snapshots = readSnapshots(entity);
        snapshots.put(version, new Snapshot(version, savedAt, ActorContext.get(), note, captureConfig(entity)));
        entity.setVersionsSnapshotJson(writeSnapshots(snapshots));
        agentRepository.save(entity);
    }

    private List<AgentDtos.VersionItem> readVersions(AgentEntity entity) {
        if (entity.getVersionsJson() == null || entity.getVersionsJson().isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(entity.getVersionsJson(),
                    new TypeReference<List<AgentDtos.VersionItem>>() {
                    });
        } catch (Exception e) {
            return List.of();
        }
    }

    private Map<String, Snapshot> readSnapshots(AgentEntity entity) {
        if (entity.getVersionsSnapshotJson() == null || entity.getVersionsSnapshotJson().isBlank()) {
            return new java.util.LinkedHashMap<>();
        }
        try {
            return objectMapper.readValue(entity.getVersionsSnapshotJson(),
                    new TypeReference<java.util.LinkedHashMap<String, Snapshot>>() {
                    });
        } catch (Exception e) {
            return new java.util.LinkedHashMap<>();
        }
    }

    private String writeSnapshots(Map<String, Snapshot> snapshots) {
        try {
            return objectMapper.writeValueAsString(snapshots);
        } catch (Exception e) {
            return "{}";
        }
    }

    /** 捕获工作台配置，作为版本快照与对比依据 */
    private Map<String, Object> captureConfig(AgentEntity entity) {
        Map<String, Object> config = new java.util.LinkedHashMap<>();
        config.put("name", entity.getName());
        config.put("domain", entity.getDomain());
        config.put("group", entity.getGroup());
        config.put("form", entity.getForm());
        config.put("agentType", entity.getAgentType());
        config.put("owner", entity.getOwner());
        config.put("priority", entity.getPriority());
        config.put("description", entity.getDescription());
        config.put("hitl", entity.isHitl());
        config.put("workflowId", entity.getWorkflowId());
        config.put("prompt", entity.getPrompt());
        config.put("modelId", entity.getModelId());
        config.put("inputs", readMapList(entity.getInputsJson()));
        config.put("capabilities", readStringList(entity.getCapabilitiesJson()));
        config.put("visibleTo", readStringList(entity.getVisibleToJson()));
        config.put("usageScopes", readStringList(entity.getUsageScopesJson()));
        config.put("manageScopes", readStringList(entity.getManageScopesJson()));
        config.put("tools", readStringList(entity.getToolsJson()));
        config.put("knowledgeIds", readStringList(entity.getKnowledgeIdsJson()));
        config.put("temperature", entity.getTemperature());
        config.put("topP", entity.getTopP());
        config.put("maxTokens", entity.getMaxTokens());
        config.put("frequencyPenalty", entity.getFrequencyPenalty());
        return config;
    }

    /** 把历史配置写回实体，用于版本回滚 */
    private void applyConfig(AgentEntity entity, Map<String, Object> config) {
        entity.setName(str(config.get("name"), entity.getName()));
        entity.setDomain(str(config.get("domain"), entity.getDomain()));
        entity.setGroup(str(config.get("group"), entity.getGroup()));
        entity.setForm(str(config.get("form"), entity.getForm()));
        // 历史快照可能没有分类字段，回滚时保留当前分类，避免把专业智能体错误降级
        entity.setAgentType(AgentCategory.resolve(
                str(config.get("agentType"), entity.getAgentType()),
                entity.getDomain(), entity.getGroup(), entity.getName()));
        entity.setOwner(str(config.get("owner"), entity.getOwner()));
        entity.setPriority(str(config.get("priority"), entity.getPriority()));
        entity.setDescription(str(config.get("description"), entity.getDescription()));
        entity.setHitl(Boolean.TRUE.equals(config.get("hitl")));
        entity.setWorkflowId(str(config.get("workflowId"), null));
        entity.setPrompt(str(config.get("prompt"), null));
        entity.setModelId(str(config.get("modelId"), null));
        entity.setInputsJson(write(config.getOrDefault("inputs", List.of())));
        entity.setCapabilitiesJson(write(config.getOrDefault("capabilities", List.of())));
        entity.setVisibleToJson(write(config.getOrDefault("visibleTo", List.of("全员"))));
        entity.setUsageScopesJson(write(config.getOrDefault("usageScopes", List.of("角色/部门/个人"))));
        entity.setManageScopesJson(write(config.getOrDefault("manageScopes", List.of("平台管理员/Owner"))));
        entity.setToolsJson(write(config.getOrDefault("tools", List.of())));
        entity.setKnowledgeIdsJson(write(config.getOrDefault("knowledgeIds", List.of())));
        // 老快照没有生成参数字段，回滚时按 null 处理即可（走平台默认值）
        entity.setTemperature(num(config.get("temperature")));
        entity.setTopP(num(config.get("topP")));
        entity.setMaxTokens(intOrNull(config.get("maxTokens")));
        entity.setFrequencyPenalty(num(config.get("frequencyPenalty")));
        entity.setUpdatedAt(LocalDateTime.now());
    }

    /** 快照里的数值可能是 Integer/Double/String，统一转 Double，无法解析时返回 null */
    private Double num(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        try {
            return Double.valueOf(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Integer intOrNull(Object value) {
        Double parsed = num(value);
        return parsed == null ? null : parsed.intValue();
    }

    private String str(Object value, String fallback) {
        return value == null || String.valueOf(value).isBlank() ? fallback : String.valueOf(value);
    }

    /**
     * 生成下一个版本号。
     *
     * <p>日常保存只递增次版本（v0.1 → v0.2）；正式发布时调用 {@link #nextReleaseVersion}
     * 升主版本并把次版本归零（v0.9 → v1.0），符合常见的语义化版本习惯。</p>
     */
    private String nextVersion(String version) {
        int[] parsed = parseVersion(version);
        if (parsed == null) {
            return "v0.2";
        }
        return "v" + parsed[0] + "." + (parsed[1] + 1);
    }

    /** 发布版本号：主版本 +1，次版本归零（v0.9 → v1.0） */
    private String nextReleaseVersion(String version) {
        int[] parsed = parseVersion(version);
        if (parsed == null) {
            return "v1.0";
        }
        return "v" + (parsed[0] + 1) + ".0";
    }

    /** 解析 v主.次；格式非法返回 null */
    private int[] parseVersion(String version) {
        if (version == null || !version.startsWith("v")) {
            return null;
        }
        String[] parts = version.substring(1).split("\\.");
        try {
            int major = Integer.parseInt(parts[0]);
            int minor = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
            return new int[] { major, minor };
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 校验用户自填的版本号：必须是 v主.次 形式，且不与历史版本重复。
     * 允许用户通过这种受控方式自行指定版本，但不能绕过格式与唯一性约束。
     */
    private String normalizeCustomVersion(AgentEntity entity, String raw) {
        String version = raw == null ? "" : raw.trim();
        if (!version.matches("^v\\d{1,3}\\.\\d{1,3}$")) {
            throw BizException.badRequest("版本号格式应为 v主.次，例如 v1.0 或 v0.3");
        }
        boolean duplicated = readVersions(entity).stream()
                .anyMatch(item -> version.equals(item.version()));
        if (duplicated) {
            throw BizException.conflict("版本号已存在：" + version);
        }
        return version;
    }

    /** 版本快照载体 */
    private record Snapshot(String version, String savedAt, String operator, String note,
                            Map<String, Object> config) {
    }

    /* ============================================================
     * 收藏
     * ============================================================ */

    @Transactional
    public List<String> favorites() {
        return new ArrayList<>(favoriteIds(ActorContext.get()));
    }

    @Transactional
    public void favorite(String id, boolean favored) {
        require(id);
        String actor = ActorContext.get();
        boolean exists = favoriteRepository.existsByOwnerAndAgentId(actor, id);
        if (favored && !exists) {
            AgentFavoriteEntity entity = new AgentFavoriteEntity();
            entity.setId(Ids.next("fav"));
            entity.setOwner(actor);
            entity.setAgentId(id);
            entity.setCreatedAt(LocalDateTime.now());
            favoriteRepository.save(entity);
        } else if (!favored && exists) {
            favoriteRepository.findByOwnerAndAgentId(actor, id)
                    .ifPresent(favoriteRepository::delete);
        }
    }

    /* ============================================================
     * 内部工具
     * ============================================================ */

    private AgentEntity require(String id) {
        return agentRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("智能体不存在或已被删除：" + id));
    }

    private void apply(AgentEntity entity, AgentDtos.AgentRequest request) {
        entity.setDomain(defaultIfBlank(request.domain(), entity.getDomain()));
        entity.setGroup(defaultIfBlank(request.group(), entity.getGroup()));
        entity.setForm(defaultIfBlank(request.form(), "流程执行型"));
        // 分类显式选择优先；未选择则按业务域/场景组/名称推断，兼容历史数据与对话创建
        entity.setAgentType(AgentCategory.resolve(
                request.agentType() == null || request.agentType().isBlank()
                        ? entity.getAgentType() : request.agentType(),
                entity.getDomain(), entity.getGroup(), entity.getName()));
        entity.setOwner(defaultIfBlank(request.owner(), entity.getOwner()));
        entity.setPriority(defaultIfBlank(request.priority(), "P1"));
        entity.setDescription(request.description());
        entity.setHitl(Boolean.TRUE.equals(request.hitl()));
        entity.setWorkflowId(request.workflowId());
        entity.setInputsJson(write(defaultIfEmpty(request.inputs(), defaultInputs())));
        entity.setCapabilitiesJson(write(defaultIfEmpty(request.capabilities(), List.of())));
        entity.setVisibleToJson(write(defaultIfEmpty(request.visibleTo(), List.of("全员"))));
        entity.setUsageScopesJson(write(defaultIfEmpty(request.usageScopes(), List.of("角色/部门/个人"))));
        entity.setManageScopesJson(write(defaultIfEmpty(request.manageScopes(), List.of("平台管理员/Owner"))));
        entity.setPrompt(request.prompt());
        entity.setModelId(request.modelId());
        // 生成参数：null 表示本次不修改，避免工作台部分保存时把已有调参清空
        if (request.temperature() != null) {
            entity.setTemperature(request.temperature());
        }
        if (request.topP() != null) {
            entity.setTopP(request.topP());
        }
        if (request.maxTokens() != null) {
            entity.setMaxTokens(request.maxTokens());
        }
        if (request.frequencyPenalty() != null) {
            entity.setFrequencyPenalty(request.frequencyPenalty());
        }
        entity.setToolsJson(write(defaultIfEmpty(request.tools(), List.of())));
        entity.setKnowledgeIdsJson(write(defaultIfEmpty(request.knowledgeIds(), List.of())));
        // 头像：null 表示本次不修改（如工作台保存不携带），空串表示显式清除
        if (request.avatar() != null) {
            entity.setAvatar(request.avatar().isBlank() ? null : request.avatar());
        }
        applyAccess(entity, request);
        entity.setUpdatedAt(LocalDateTime.now());
    }

    /**
     * 接入方式落库：NATIVE 平台创建 / LINK 链接接入 / API API 接入。
     *
     * <p>切换接入方式时清空另一种方式的配置，避免残留互相矛盾的字段；
     * 密钥只存 {@code aes:} 密文引用，{@code null} 表示本次不修改，空串表示清除。</p>
     */
    private void applyAccess(AgentEntity entity, AgentDtos.AgentRequest request) {
        String mode = request.accessMode() == null || request.accessMode().isBlank()
                ? defaultIfBlank(entity.getAccessMode(), "NATIVE")
                : request.accessMode().trim().toUpperCase(Locale.ROOT);
        if (!Set.of("NATIVE", "LINK", "API").contains(mode)) {
            mode = "NATIVE";
        }
        entity.setAccessMode(mode);

        if ("LINK".equals(mode)) {
            entity.setExternalUrl(request.externalUrl());
            // 链接接入不使用 API 契约，清空避免脏数据
            entity.setApiBaseUrl(null);
            entity.setApiProtocol(null);
            entity.setApiModel(null);
            entity.setApiHeadersJson(null);
            entity.setApiKeyRef(null);
            return;
        }
        if ("API".equals(mode)) {
            entity.setApiBaseUrl(request.apiBaseUrl());
            entity.setApiProtocol(defaultIfBlank(request.apiProtocol(), "OPENAI"));
            entity.setApiModel(request.apiModel());
            entity.setApiHeadersJson(request.apiHeaders());
            if (request.apiKey() != null) {
                String plain = request.apiKey().trim();
                entity.setApiKeyRef(plain.isEmpty() ? null : secretProvider.encryptRef(plain));
            }
            return;
        }
        // NATIVE：平台内创建，外部接入字段全部置空
        entity.setExternalUrl(null);
        entity.setApiBaseUrl(null);
        entity.setApiProtocol(null);
        entity.setApiModel(null);
        entity.setApiHeadersJson(null);
        entity.setApiKeyRef(null);
    }

    private AgentDtos.AgentView toView(AgentEntity entity, boolean favorite) {
        return new AgentDtos.AgentView(
                entity.getId(),
                entity.getName(),
                entity.getDomain(),
                entity.getGroup(),
                entity.getForm(),
                entity.getAgentType(),
                entity.getOwner(),
                entity.getPriority(),
                entity.getStatus(),
                entity.getVersion(),
                entity.getDescription(),
                entity.isHitl(),
                entity.getCalls(),
                entity.getSuccessRate(),
                entity.getSatisfaction(),
                entity.getUpdatedAt() == null ? "" : entity.getUpdatedAt().format(TIME_FMT),
                readMapList(entity.getInputsJson()),
                readStringList(entity.getCapabilitiesJson()),
                entity.getWorkflowId(),
                readStringList(entity.getVisibleToJson()),
                readStringList(entity.getUsageScopesJson()),
                readStringList(entity.getManageScopesJson()),
                entity.getPrompt(),
                entity.getModelId(),
                readStringList(entity.getToolsJson()),
                readStringList(entity.getKnowledgeIdsJson()),
                entity.getAvatar(),
                favorite,
                defaultIfBlank(entity.getAccessMode(), "NATIVE"),
                entity.getExternalUrl(),
                entity.getApiBaseUrl(),
                entity.getApiProtocol(),
                entity.getApiModel(),
                entity.getApiHeadersJson(),
                // 密钥只回传「是否已配置」，明文永不离开后端
                entity.getApiKeyRef() != null && !entity.getApiKeyRef().isBlank(),
                entity.getTemperature(),
                entity.getTopP(),
                entity.getMaxTokens(),
                entity.getFrequencyPenalty());
    }

    private Set<String> favoriteIds(String owner) {
        Set<String> ids = new HashSet<>();
        favoriteRepository.findByOwner(owner).forEach(f -> ids.add(f.getAgentId()));
        return ids;
    }

    private List<Map<String, Object>> defaultInputs() {
        return List.of(
                Map.of("name", "task_input", "type", "string", "required", true,
                        "desc", "业务任务描述或待处理内容"),
                Map.of("name", "biz_context", "type", "object", "required", false,
                        "desc", "业务上下文（部门、项目、时间等）"),
                Map.of("name", "attachments", "type", "array", "required", false,
                        "desc", "关联附件（文档/表格/图片）"));
    }

    private List<Map<String, Object>> readMapList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<Map<String, Object>>>() {
            });
        } catch (Exception e) {
            log.warn("解析智能体 JSON 失败：{}", e.getMessage());
            return List.of();
        }
    }

    private List<String> readStringList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {
            });
        } catch (Exception e) {
            log.warn("解析智能体 JSON 失败：{}", e.getMessage());
            return List.of();
        }
    }

    private String write(Object value) {
        try {
            return objectMapper.writeValueAsString(value == null ? List.of() : value);
        } catch (Exception e) {
            log.warn("序列化智能体配置失败：{}", e.getMessage());
            return "[]";
        }
    }

    private boolean contains(String text, String keyword) {
        return text != null && text.toLowerCase(Locale.ROOT).contains(keyword);
    }

    private String defaultIfBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private <T> List<T> defaultIfEmpty(List<T> value, List<T> fallback) {
        return value == null || value.isEmpty() ? fallback : value;
    }
}

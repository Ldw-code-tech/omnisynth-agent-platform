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

    public AgentService(AgentRepository agentRepository, AgentFavoriteRepository favoriteRepository,
                        AuditService auditService, ObjectMapper objectMapper,
                        ApprovalService approvalService) {
        this.agentRepository = agentRepository;
        this.favoriteRepository = favoriteRepository;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.approvalService = approvalService;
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

    @Transactional(readOnly = true)
    public AgentDtos.StatsView stats() {
        List<AgentEntity> all = agentRepository.findAll();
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
        auditService.success("更新智能体", entity.getName(), "智能体", "保存工作台配置");
        return toView(entity, favoriteRepository.existsByOwnerAndAgentId(ActorContext.get(), id));
    }

    @Transactional
    public void delete(String id) {
        AgentEntity entity = require(id);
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
        requireStatus(entity, Set.of("灰度中"), "正式上线");
        entity.setStatus("已上线");
        entity.setUpdatedAt(LocalDateTime.now());
        agentRepository.save(entity);
        auditService.success("正式上线", entity.getName(), "智能体", "状态变更为 已上线");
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
        entity.setToolsJson(write(defaultIfEmpty(request.tools(), List.of())));
        entity.setKnowledgeIdsJson(write(defaultIfEmpty(request.knowledgeIds(), List.of())));
        entity.setUpdatedAt(LocalDateTime.now());
    }

    private AgentDtos.AgentView toView(AgentEntity entity, boolean favorite) {
        return new AgentDtos.AgentView(
                entity.getId(),
                entity.getName(),
                entity.getDomain(),
                entity.getGroup(),
                entity.getForm(),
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
                favorite);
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

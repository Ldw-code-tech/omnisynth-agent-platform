package com.omnisynth.prompt;

import com.omnisynth.approval.ApprovalService;
import com.omnisynth.audit.AuditService;
import com.omnisynth.catalog.SkillExecutionService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.common.TenantScope;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 专家资产（T-M6-05、T-M6-07）。
 *
 * <p>专家 = 方法论 + SOP + 推荐工具/技能组合 + 可选绑定的提示词模板。
 * 上架走统一发布审批（objectType=EXPERT），审批通过才在专家广场可见并可被 {@code @专家} 命中。</p>
 */
@Service
public class ExpertService {

    private static final List<String> DEFAULT_CATEGORIES =
            List.of("通用", "财务", "法务", "人力", "营销", "研发", "数据分析", "运营");

    private final ExpertRepository expertRepository;
    private final PromptTemplateService templateService;
    private final SkillExecutionService skillExecutionService;
    private final TenantScope tenantScope;
    private final AuditService auditService;
    private final ApprovalService approvalService;

    public ExpertService(ExpertRepository expertRepository, PromptTemplateService templateService,
                         SkillExecutionService skillExecutionService, TenantScope tenantScope,
                         AuditService auditService, ApprovalService approvalService) {
        this.expertRepository = expertRepository;
        this.templateService = templateService;
        this.skillExecutionService = skillExecutionService;
        this.tenantScope = tenantScope;
        this.auditService = auditService;
        this.approvalService = approvalService;
    }

    @Transactional(readOnly = true)
    public List<String> categories() {
        List<String> result = new ArrayList<>(DEFAULT_CATEGORIES);
        for (ExpertEntity entity : expertRepository.findByTenantIdOrderByUsageCountDescUpdatedAtDesc(
                tenantScope.currentTenantId())) {
            String category = entity.getCategory();
            if (category != null && !category.isBlank() && !result.contains(category)) {
                result.add(category);
            }
        }
        return result;
    }

    /**
     * 专家列表。
     *
     * @param scope mine 我创建的 / square 专家广场（仅已发布） / all 全部
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(String scope, String keyword, String category) {
        String tenantId = tenantScope.currentTenantId();
        String normalized = scope == null || scope.isBlank() ? "square" : scope;
        List<ExpertEntity> rows = "square".equals(normalized)
                ? expertRepository.findByTenantIdAndStatusOrderByUsageCountDescUpdatedAtDesc(tenantId, "已发布")
                : expertRepository.findByTenantIdOrderByUsageCountDescUpdatedAtDesc(tenantId);
        String kw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        String cat = category == null ? "" : category.trim();
        List<Map<String, Object>> result = new ArrayList<>();
        for (ExpertEntity entity : rows) {
            if ("mine".equals(normalized) && !currentUser().equals(entity.getOwner())) {
                continue;
            }
            if (!kw.isEmpty() && !matches(entity, kw)) {
                continue;
            }
            if (!cat.isEmpty() && !"全部".equals(cat) && !cat.equals(entity.getCategory())) {
                continue;
            }
            result.add(toView(entity));
        }
        return result;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> detail(String id) {
        return toView(requireExpert(id));
    }

    @Transactional
    public Map<String, Object> create(String name, String alias, String avatar, String category,
                                      String description, String methodology, String sop,
                                      String tools, String skills, String promptTemplateId,
                                      String greeting) {
        String tenantId = tenantScope.currentTenantId();
        String trimmedName = requireText(name, "专家名称不能为空");
        if (trimmedName.length() > 80) {
            throw BizException.badRequest("专家名称不能超过 80 字");
        }
        String trimmedAlias = normalizeAlias(alias, trimmedName);
        expertRepository.findFirstByTenantIdAndAlias(tenantId, trimmedAlias).ifPresent(other -> {
            throw BizException.conflict("@别名已被「" + other.getName() + "」占用");
        });
        ExpertEntity entity = new ExpertEntity();
        entity.setId(Ids.next("ex"));
        entity.setTenantId(tenantId);
        entity.setName(trimmedName);
        entity.setAlias(trimmedAlias);
        entity.setAvatar(avatar);
        entity.setCategory(category == null || category.isBlank() ? "通用" : category.trim());
        entity.setDescription(description);
        entity.setMethodology(methodology);
        entity.setSop(sop);
        entity.setTools(tools);
        entity.setSkills(skills);
        entity.setPromptTemplateId(normalizeTemplateRef(promptTemplateId));
        entity.setGreeting(greeting);
        entity.setStatus("草稿");
        entity.setOwner(currentUser());
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        ExpertEntity saved = expertRepository.save(entity);
        auditService.success("创建专家", saved.getName(), "专家", "@" + saved.getAlias());
        return toView(saved);
    }

    @Transactional
    public Map<String, Object> update(String id, String name, String alias, String avatar, String category,
                                      String description, String methodology, String sop,
                                      String tools, String skills, String promptTemplateId,
                                      String greeting) {
        ExpertEntity entity = requireExpert(id);
        String tenantId = tenantScope.currentTenantId();
        if (name != null && !name.isBlank()) {
            String trimmedName = name.trim();
            if (trimmedName.length() > 80) {
                throw BizException.badRequest("专家名称不能超过 80 字");
            }
            entity.setName(trimmedName);
        }
        if (alias != null && !alias.isBlank()) {
            String trimmedAlias = normalizeAlias(alias, entity.getName());
            expertRepository.findFirstByTenantIdAndAlias(tenantId, trimmedAlias)
                    .filter(other -> !other.getId().equals(entity.getId()))
                    .ifPresent(other -> {
                        throw BizException.conflict("@别名已被「" + other.getName() + "」占用");
                    });
            entity.setAlias(trimmedAlias);
        }
        if (avatar != null) {
            entity.setAvatar(avatar.isBlank() ? null : avatar);
        }
        if (category != null && !category.isBlank()) {
            entity.setCategory(category.trim());
        }
        if (description != null) {
            entity.setDescription(description);
        }
        if (methodology != null) {
            entity.setMethodology(methodology);
        }
        if (sop != null) {
            entity.setSop(sop);
        }
        if (tools != null) {
            entity.setTools(tools);
        }
        if (skills != null) {
            entity.setSkills(skills);
        }
        if (promptTemplateId != null) {
            entity.setPromptTemplateId(normalizeTemplateRef(promptTemplateId));
        }
        if (greeting != null) {
            entity.setGreeting(greeting);
        }
        entity.setUpdatedAt(LocalDateTime.now());
        ExpertEntity saved = expertRepository.save(entity);
        auditService.success("更新专家", saved.getName(), "专家", "@" + saved.getAlias());
        return toView(saved);
    }

    @Transactional
    public void delete(String id) {
        ExpertEntity entity = requireExpert(id);
        if (entity.isBuiltin()) {
            throw BizException.conflict("内置专家不能删除");
        }
        if ("已发布".equals(entity.getStatus())) {
            throw BizException.conflict("已发布专家不能直接删除，请先下架");
        }
        expertRepository.delete(entity);
        auditService.success("删除专家", entity.getName(), "专家", "@" + entity.getAlias());
    }

    /** 提交上架审批（objectType=EXPERT） */
    @Transactional
    public Map<String, Object> submit(String id) {
        ExpertEntity entity = requireExpert(id);
        if (!"草稿".equals(entity.getStatus())) {
            throw BizException.conflict("只有草稿状态的专家可以提交审批");
        }
        if (entity.getMethodology() == null || entity.getMethodology().isBlank()) {
            throw BizException.badRequest("提交审批前请先填写方法论");
        }
        approvalService.createRequest("EXPERT", entity.getId(), entity.getName(), "v1.0", exportOf(entity));
        entity.setStatus("待审批");
        entity.setUpdatedAt(LocalDateTime.now());
        return toView(expertRepository.save(entity));
    }

    @Transactional
    public Map<String, Object> offline(String id) {
        ExpertEntity entity = requireExpert(id);
        if ("已下架".equals(entity.getStatus())) {
            return toView(entity);
        }
        entity.setStatus("已下架");
        entity.setUpdatedAt(LocalDateTime.now());
        ExpertEntity saved = expertRepository.save(entity);
        auditService.success("下架专家", saved.getName(), "专家", "@" + saved.getAlias());
        return toView(saved);
    }

    /** 专家包导出：纯文本 KV 结构，便于人工审阅与版本库托管 */
    @Transactional(readOnly = true)
    public Map<String, Object> exportPackage(String id) {
        ExpertEntity entity = requireExpert(id);
        Map<String, Object> pack = new LinkedHashMap<>();
        pack.put("format", "omnisynth-expert-v1");
        pack.put("exportedAt", LocalDateTime.now().toString());
        pack.put("name", entity.getName());
        pack.put("alias", entity.getAlias());
        pack.put("category", entity.getCategory());
        pack.put("description", entity.getDescription() == null ? "" : entity.getDescription());
        pack.put("methodology", entity.getMethodology() == null ? "" : entity.getMethodology());
        pack.put("sop", entity.getSop() == null ? "" : entity.getSop());
        pack.put("tools", splitList(entity.getTools()));
        pack.put("skills", splitList(entity.getSkills()));
        pack.put("greeting", entity.getGreeting() == null ? "" : entity.getGreeting());
        // 模板按名字导出：跨环境导入时 id 必然不同，按名字重新解析
        PromptTemplateEntity template = templateService.resolveRef(entity.getPromptTemplateId());
        pack.put("promptTemplate", template == null ? "" : template.getName());
        return pack;
    }

    /**
     * 专家包导入：别名冲突时可重命名；不覆盖已有专家。
     */
    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> importPackage(Map<String, Object> pack) {
        if (pack == null || pack.isEmpty()) {
            throw BizException.badRequest("专家包内容为空");
        }
        Object format = pack.get("format");
        if (format != null && !"omnisynth-expert-v1".equals(String.valueOf(format))) {
            throw BizException.badRequest("不支持的专家包格式：" + format);
        }
        String name = str(pack.get("name"));
        if (name.isBlank()) {
            throw BizException.badRequest("专家包缺少 name");
        }
        String alias = str(pack.get("alias"));
        String templateName = str(pack.get("promptTemplate"));
        String templateId = null;
        if (!templateName.isBlank()) {
            PromptTemplateEntity template = templateService.resolveRef(templateName);
            templateId = template == null ? null : template.getId();
        }
        List<String> tools = pack.get("tools") instanceof List<?> list
                ? list.stream().map(String::valueOf).toList() : List.of();
        List<String> skills = pack.get("skills") instanceof List<?> list
                ? list.stream().map(String::valueOf).toList() : List.of();
        return create(name, alias, null, str(pack.get("category")), str(pack.get("description")),
                str(pack.get("methodology")), str(pack.get("sop")),
                String.join(",", tools), String.join(",", skills), templateId, str(pack.get("greeting")));
    }

    /**
     * 被 {@code @专家} 命中后，把专家资产拼成系统提示词片段。
     *
     * <p>顺序固定为：身份 → 方法论 → SOP → 可用技能/工具 → 开场白。
     * 方法论与 SOP 是行为约束，必须排在技能清单前面，避免模型先看工具就急着调。</p>
     */
    @Transactional(readOnly = true)
    public String systemPromptOf(ExpertEntity expert) {
        if (expert == null) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        builder.append("你现在扮演专家「").append(expert.getName()).append("」");
        if (expert.getDescription() != null && !expert.getDescription().isBlank()) {
            builder.append("。").append(expert.getDescription().trim());
        }
        builder.append("。\n");
        if (expert.getMethodology() != null && !expert.getMethodology().isBlank()) {
            builder.append("【方法论】\n").append(expert.getMethodology().trim()).append("\n");
        }
        if (expert.getSop() != null && !expert.getSop().isBlank()) {
            builder.append("【标准步骤】\n").append(expert.getSop().trim()).append("\n");
        }
        List<String> skills = splitList(expert.getSkills());
        if (!skills.isEmpty()) {
            builder.append("【可用技能】").append(String.join("、", skills))
                    .append("（需要时用 @技能别名 调用）\n");
        }
        List<String> tools = splitList(expert.getTools());
        if (!tools.isEmpty()) {
            builder.append("【可用工具】").append(String.join("、", tools)).append("\n");
        }
        if (expert.getPromptTemplateId() != null && !expert.getPromptTemplateId().isBlank()) {
            PromptTemplateEntity template = templateService.resolveRef(expert.getPromptTemplateId());
            if (template != null && "已发布".equals(template.getStatus())) {
                // 专家引用的模板不带变量值，这里只作为「表达风格」参考，不做插值替换
                builder.append("【表达风格参考】\n").append(template.getContent().trim()).append("\n");
            }
        }
        return builder.toString();
    }

    /** 记录一次使用（专家广场「添加」或对话 @ 命中） */
    @Transactional
    public void touch(String id) {
        expertRepository.findByIdAndTenantId(id, tenantScope.currentTenantId()).ifPresent(entity -> {
            entity.setUsageCount(entity.getUsageCount() + 1);
            expertRepository.save(entity);
        });
    }

    /** 按 @别名 / 名称找专家（对话解析用） */
    public ExpertEntity findByAlias(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        String tenantId = tenantScope.currentTenantId();
        String key = token.trim();
        return expertRepository.findFirstByTenantIdAndAlias(tenantId, key)
                .or(() -> expertRepository.findFirstByTenantIdAndName(tenantId, key))
                .orElse(null);
    }

    // ==================== 内部 ====================

    private boolean matches(ExpertEntity entity, String keyword) {
        return contains(entity.getName(), keyword) || contains(entity.getAlias(), keyword)
                || contains(entity.getDescription(), keyword) || contains(entity.getCategory(), keyword)
                || contains(entity.getMethodology(), keyword);
    }

    private boolean contains(String value, String keyword) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(keyword);
    }

    private ExpertEntity requireExpert(String id) {
        return expertRepository.findByIdAndTenantId(id, tenantScope.currentTenantId())
                .orElseThrow(() -> BizException.notFound("专家不存在：" + id));
    }

    private String requireText(String value, String message) {
        String text = value == null ? "" : value.trim();
        if (text.isEmpty()) {
            throw BizException.badRequest(message);
        }
        return text;
    }

    /** @别名归一化：去 @ 前缀与空白；未填时用名称兜底 */
    private String normalizeAlias(String alias, String fallbackName) {
        String raw = alias == null ? "" : alias.trim();
        while (raw.startsWith("@")) {
            raw = raw.substring(1).trim();
        }
        String value = raw.isEmpty() ? (fallbackName == null ? "" : fallbackName.trim()) : raw;
        if (value.isEmpty()) {
            throw BizException.badRequest("@别名不能为空");
        }
        if (value.length() > 80) {
            throw BizException.badRequest("@别名不能超过 80 字");
        }
        if (value.chars().anyMatch(Character::isWhitespace)) {
            throw BizException.badRequest("@别名不能包含空格");
        }
        return value;
    }

    /** 模板引用归一化：传名称或 id 都允许；找不到时保留 null（不阻断创建） */
    private String normalizeTemplateRef(String ref) {
        if (ref == null || ref.isBlank()) {
            return null;
        }
        PromptTemplateEntity template = templateService.resolveRef(ref);
        return template == null ? null : template.getId();
    }

    private List<String> splitList(String raw) {
        List<String> result = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return result;
        }
        for (String part : raw.split("[,，\\n]")) {
            String value = part.trim();
            if (!value.isEmpty() && !result.contains(value)) {
                result.add(value);
            }
        }
        return result;
    }

    private String str(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private String currentUser() {
        String actor = ActorContext.get();
        return actor == null || actor.isBlank() ? "anonymous" : actor;
    }

    /** 审批快照：纯文本，便于审批人直接看懂专家内容 */
    private String exportOf(ExpertEntity entity) {
        StringBuilder builder = new StringBuilder();
        builder.append("@").append(entity.getAlias()).append(" ").append(entity.getName()).append("\n");
        if (entity.getDescription() != null) {
            builder.append("说明：").append(entity.getDescription()).append("\n");
        }
        if (entity.getMethodology() != null) {
            builder.append("方法论：").append(entity.getMethodology()).append("\n");
        }
        if (entity.getSop() != null) {
            builder.append("SOP：").append(entity.getSop()).append("\n");
        }
        if (entity.getSkills() != null) {
            builder.append("技能：").append(entity.getSkills()).append("\n");
        }
        return builder.toString();
    }

    private Map<String, Object> toView(ExpertEntity entity) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", entity.getId());
        view.put("name", entity.getName());
        view.put("alias", entity.getAlias());
        view.put("avatar", entity.getAvatar() == null ? "" : entity.getAvatar());
        view.put("category", entity.getCategory());
        view.put("description", entity.getDescription() == null ? "" : entity.getDescription());
        view.put("methodology", entity.getMethodology() == null ? "" : entity.getMethodology());
        view.put("sop", entity.getSop() == null ? "" : entity.getSop());
        view.put("tools", splitList(entity.getTools()));
        view.put("skills", splitList(entity.getSkills()));
        view.put("promptTemplateId", entity.getPromptTemplateId() == null ? "" : entity.getPromptTemplateId());
        view.put("greeting", entity.getGreeting() == null ? "" : entity.getGreeting());
        view.put("status", entity.getStatus());
        view.put("owner", entity.getOwner() == null ? "" : entity.getOwner());
        view.put("builtin", entity.isBuiltin());
        view.put("usageCount", entity.getUsageCount());
        view.put("rating", entity.getRating());
        view.put("createdAt", entity.getCreatedAt() == null ? "" : entity.getCreatedAt().toString());
        view.put("updatedAt", entity.getUpdatedAt() == null ? "" : entity.getUpdatedAt().toString());
        return view;
    }
}

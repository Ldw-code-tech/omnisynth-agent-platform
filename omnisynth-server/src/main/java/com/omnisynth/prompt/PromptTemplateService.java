package com.omnisynth.prompt;

import com.omnisynth.approval.ApprovalService;
import com.omnisynth.audit.AuditService;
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
 * 提示词模板库（T-M6-02）。
 *
 * <p>四件事：CRUD、变量插值、分类标签、版本管理。版本管理只在正文或变量声明变化时留档，
 * 仅改描述/分类不产生新版本，避免版本历史被无关改动刷屏。</p>
 */
@Service
public class PromptTemplateService {

    private static final List<String> DEFAULT_CATEGORIES =
            List.of("通用", "写作", "分析", "客服", "研发", "营销", "翻译", "汇总");

    private final PromptTemplateRepository templateRepository;
    private final PromptTemplateVersionRepository versionRepository;
    private final TenantScope tenantScope;
    private final AuditService auditService;
    private final ApprovalService approvalService;

    public PromptTemplateService(PromptTemplateRepository templateRepository,
                                 PromptTemplateVersionRepository versionRepository,
                                 TenantScope tenantScope, AuditService auditService,
                                 ApprovalService approvalService) {
        this.templateRepository = templateRepository;
        this.versionRepository = versionRepository;
        this.tenantScope = tenantScope;
        this.auditService = auditService;
        this.approvalService = approvalService;
    }

    /** 分类标签：内置分类 + 库里已用到的分类，去重后返回 */
    @Transactional(readOnly = true)
    public List<String> categories() {
        List<String> result = new ArrayList<>(DEFAULT_CATEGORIES);
        for (PromptTemplateEntity entity : templateRepository.findByTenantIdOrderByUpdatedAtDesc(
                tenantScope.currentTenantId())) {
            String category = entity.getCategory();
            if (category != null && !category.isBlank() && !result.contains(category)) {
                result.add(category);
            }
        }
        return result;
    }

    /** 模板列表：keyword 匹配名称/描述/分类；status 为空则不限 */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(String keyword, String status) {
        String tenantId = tenantScope.currentTenantId();
        List<PromptTemplateEntity> rows = (status == null || status.isBlank())
                ? templateRepository.findByTenantIdOrderByUpdatedAtDesc(tenantId)
                : templateRepository.findByTenantIdAndStatusOrderByUpdatedAtDesc(tenantId, status.trim());
        String kw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        List<Map<String, Object>> result = new ArrayList<>();
        for (PromptTemplateEntity entity : rows) {
            if (!kw.isEmpty() && !matches(entity, kw)) {
                continue;
            }
            result.add(toView(entity));
        }
        return result;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> detail(String id) {
        return toView(requireTemplate(id));
    }

    @Transactional
    public Map<String, Object> create(String name, String category, String description, String content,
                                      String variables, String defaultValues, String systemHint,
                                      boolean publicFlag) {
        String tenantId = tenantScope.currentTenantId();
        String trimmedName = requireText(name, "模板名称不能为空");
        if (trimmedName.length() > 120) {
            throw BizException.badRequest("模板名称不能超过 120 字");
        }
        if (templateRepository.findFirstByTenantIdAndName(tenantId, trimmedName).isPresent()) {
            throw BizException.conflict("模板名称已存在：" + trimmedName);
        }
        PromptTemplateEntity entity = new PromptTemplateEntity();
        entity.setId(Ids.next("pt"));
        entity.setTenantId(tenantId);
        entity.setName(trimmedName);
        entity.setCategory(normalizeCategory(category));
        entity.setDescription(description);
        entity.setContent(requireText(content, "模板正文不能为空"));
        entity.setVariables(variables);
        entity.setDefaultValues(defaultValues);
        entity.setSystemHint(systemHint);
        entity.setVersion("v1.0");
        entity.setStatus("草稿");
        entity.setOwner(currentUser());
        entity.setPublicFlag(publicFlag);
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        // 变量自检：正文用到但没声明的变量，直接拦下（模板作者疏漏，越早暴露越好）
        List<String> declared = PromptInterpolator.parseDeclared(variables);
        List<String> used = PromptInterpolator.scan(entity.getContent());
        List<String> undeclared = used.stream().filter(var -> !declared.contains(var)).toList();
        if (!undeclared.isEmpty() && !declared.isEmpty()) {
            throw BizException.badRequest("正文使用了未声明的变量：" + String.join("、", undeclared));
        }
        PromptTemplateEntity saved = templateRepository.save(entity);
        saveVersion(saved, "初始版本", currentUser());
        auditService.success("创建提示词模板", saved.getName(), "提示词模板", "版本 " + saved.getVersion());
        return toView(saved);
    }

    /**
     * 更新模板。
     *
     * <p>正文或变量声明变化时版本号自增并留档；仅改元信息（描述/分类/公开标记）不动版本。</p>
     */
    @Transactional
    public Map<String, Object> update(String id, String name, String category, String description,
                                      String content, String variables, String defaultValues,
                                      String systemHint, Boolean publicFlag, String note) {
        PromptTemplateEntity entity = requireTemplate(id);
        String tenantId = tenantScope.currentTenantId();
        if (name != null && !name.isBlank()) {
            String trimmedName = name.trim();
            templateRepository.findFirstByTenantIdAndName(tenantId, trimmedName)
                    .filter(other -> !other.getId().equals(entity.getId()))
                    .ifPresent(other -> {
                        throw BizException.conflict("模板名称已存在：" + trimmedName);
                    });
            entity.setName(trimmedName);
        }
        if (category != null && !category.isBlank()) {
            entity.setCategory(normalizeCategory(category));
        }
        if (description != null) {
            entity.setDescription(description);
        }
        if (defaultValues != null) {
            entity.setDefaultValues(defaultValues);
        }
        if (systemHint != null) {
            entity.setSystemHint(systemHint);
        }
        if (publicFlag != null) {
            entity.setPublicFlag(publicFlag);
        }
        boolean contentChanged = false;
        if (content != null && !content.isBlank()) {
            String trimmed = content.trim();
            if (!trimmed.equals(entity.getContent())) {
                entity.setContent(trimmed);
                contentChanged = true;
            }
        }
        if (variables != null && !variables.equals(entity.getVariables())) {
            entity.setVariables(variables);
            contentChanged = true;
        }
        if (contentChanged) {
            // 改过正文就要重新走审批：已发布的模板直接退回草稿，避免未审内容继续被引用
            List<String> declared = PromptInterpolator.parseDeclared(entity.getVariables());
            List<String> undeclared = PromptInterpolator.scan(entity.getContent()).stream()
                    .filter(var -> !declared.contains(var)).toList();
            if (!undeclared.isEmpty() && !declared.isEmpty()) {
                throw BizException.badRequest("正文使用了未声明的变量：" + String.join("、", undeclared));
            }
            entity.setVersion(nextVersion(entity.getVersion()));
            if ("已发布".equals(entity.getStatus())) {
                entity.setStatus("草稿");
            }
        }
        entity.setUpdatedAt(LocalDateTime.now());
        PromptTemplateEntity saved = templateRepository.save(entity);
        if (contentChanged) {
            saveVersion(saved, note == null || note.isBlank() ? "内容更新" : note.trim(), currentUser());
        }
        auditService.success("更新提示词模板", saved.getName(), "提示词模板", "版本 " + saved.getVersion());
        return toView(saved);
    }

    @Transactional
    public void delete(String id) {
        PromptTemplateEntity entity = requireTemplate(id);
        if ("已发布".equals(entity.getStatus())) {
            throw BizException.conflict("已发布模板不能直接删除，请先下架");
        }
        versionRepository.deleteByTemplateId(entity.getId());
        templateRepository.delete(entity);
        auditService.success("删除提示词模板", entity.getName(), "提示词模板", "版本 " + entity.getVersion());
    }

    /** 模板历史版本列表 */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> versions(String id) {
        requireTemplate(id);
        List<Map<String, Object>> result = new ArrayList<>();
        for (PromptTemplateVersionEntity version : versionRepository.findByTemplateIdOrderByCreatedAtDesc(id)) {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("id", version.getId());
            view.put("version", version.getVersion());
            view.put("content", version.getContent());
            view.put("variables", version.getVariables() == null ? "" : version.getVariables());
            view.put("note", version.getNote() == null ? "" : version.getNote());
            view.put("editor", version.getEditor() == null ? "" : version.getEditor());
            view.put("createdAt", version.getCreatedAt() == null ? "" : version.getCreatedAt().toString());
            result.add(view);
        }
        return result;
    }

    /** 回滚到某个历史版本：正文与变量声明写回，版本号继续自增（不倒退，避免引用方混淆） */
    @Transactional
    public Map<String, Object> rollback(String id, String versionId) {
        PromptTemplateEntity entity = requireTemplate(id);
        PromptTemplateVersionEntity target = versionRepository.findById(versionId)
                .filter(version -> version.getTemplateId().equals(entity.getId()))
                .orElseThrow(() -> BizException.notFound("模板版本不存在"));
        entity.setContent(target.getContent());
        entity.setVariables(target.getVariables());
        entity.setVersion(nextVersion(entity.getVersion()));
        entity.setUpdatedAt(LocalDateTime.now());
        if ("已发布".equals(entity.getStatus())) {
            entity.setStatus("草稿");
        }
        PromptTemplateEntity saved = templateRepository.save(entity);
        saveVersion(saved, "回滚至 " + target.getVersion(), currentUser());
        auditService.success("回滚提示词模板", saved.getName(), "提示词模板",
                "回滚至 " + target.getVersion() + "，新版本 " + saved.getVersion());
        return toView(saved);
    }

    /** 提交上架审批（objectType=PROMPT） */
    @Transactional
    public Map<String, Object> submit(String id) {
        PromptTemplateEntity entity = requireTemplate(id);
        if (!"草稿".equals(entity.getStatus())) {
            throw BizException.conflict("只有草稿状态的模板可以提交审批");
        }
        approvalService.createRequest("PROMPT", entity.getId(), entity.getName(), entity.getVersion(),
                entity.getContent());
        entity.setStatus("待审批");
        entity.setUpdatedAt(LocalDateTime.now());
        return toView(templateRepository.save(entity));
    }

    /** 下架：已发布 / 待审批 → 已下架 */
    @Transactional
    public Map<String, Object> offline(String id) {
        PromptTemplateEntity entity = requireTemplate(id);
        if ("已下架".equals(entity.getStatus())) {
            return toView(entity);
        }
        entity.setStatus("已下架");
        entity.setUpdatedAt(LocalDateTime.now());
        PromptTemplateEntity saved = templateRepository.save(entity);
        auditService.success("下架提示词模板", saved.getName(), "提示词模板", "版本 " + saved.getVersion());
        return toView(saved);
    }

    /**
     * 运行时插值（供智能体 / 调试 / 专家引用）。
     *
     * <p>只允许引用「已发布」模板：草稿与待审批的模板不能被线上对话使用。</p>
     */
    @Transactional
    public PromptInterpolator.Result render(String templateId, Map<String, ?> values, boolean allowDraft) {
        PromptTemplateEntity entity = requireTemplate(templateId);
        if (!allowDraft && !"已发布".equals(entity.getStatus())) {
            throw BizException.badRequest("模板「" + entity.getName() + "」未发布，不能用于线上对话");
        }
        entity.setUsageCount(entity.getUsageCount() + 1);
        templateRepository.save(entity);
        return PromptInterpolator.render(entity.getContent(), values,
                PromptInterpolator.parseDeclared(entity.getVariables()));
    }

    /** 按名称或 id 找模板：智能体配置里可能存的是名字（便于导出/导入） */
    @Transactional(readOnly = true)
    public PromptTemplateEntity resolveRef(String ref) {
        if (ref == null || ref.isBlank()) {
            return null;
        }
        String tenantId = tenantScope.currentTenantId();
        return templateRepository.findByIdAndTenantId(ref.trim(), tenantId)
                .or(() -> templateRepository.findFirstByTenantIdAndName(tenantId, ref.trim()))
                .orElse(null);
    }

    // ==================== 内部 ====================

    private boolean matches(PromptTemplateEntity entity, String keyword) {
        return contains(entity.getName(), keyword)
                || contains(entity.getDescription(), keyword)
                || contains(entity.getCategory(), keyword);
    }

    private boolean contains(String value, String keyword) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(keyword);
    }

    private PromptTemplateEntity requireTemplate(String id) {
        return templateRepository.findByIdAndTenantId(id, tenantScope.currentTenantId())
                .orElseThrow(() -> BizException.notFound("提示词模板不存在：" + id));
    }

    private String normalizeCategory(String category) {
        if (category == null || category.isBlank()) {
            return "通用";
        }
        String trimmed = category.trim();
        if (trimmed.length() > 40) {
            throw BizException.badRequest("分类标签不能超过 40 字");
        }
        return trimmed;
    }

    private String requireText(String value, String message) {
        String text = value == null ? "" : value.trim();
        if (text.isEmpty()) {
            throw BizException.badRequest(message);
        }
        return text;
    }

    /** 版本号自增：v1.0 → v1.1、v1.9 → v2.0；非 vX.Y 结构统一回到 v1.1 */
    static String nextVersion(String current) {
        if (current == null || !current.startsWith("v")) {
            return "v1.1";
        }
        String[] parts = current.substring(1).split("\\.");
        try {
            int major = Integer.parseInt(parts[0]);
            int minor = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
            // 小版本到 9 进位到大版本，避免出现 v1.10 这种与历史排序不一致的版本号
            if (minor >= 9) {
                return "v" + (major + 1) + ".0";
            }
            return "v" + major + "." + (minor + 1);
        } catch (NumberFormatException e) {
            return "v1.1";
        }
    }

    private void saveVersion(PromptTemplateEntity entity, String note, String editor) {
        PromptTemplateVersionEntity version = new PromptTemplateVersionEntity();
        version.setId(Ids.next("ptv"));
        version.setTemplateId(entity.getId());
        version.setTenantId(entity.getTenantId());
        version.setVersion(entity.getVersion());
        version.setContent(entity.getContent());
        version.setVariables(entity.getVariables());
        version.setNote(note);
        version.setEditor(editor);
        version.setCreatedAt(LocalDateTime.now());
        versionRepository.save(version);
    }

    private String currentUser() {
        String actor = ActorContext.get();
        return actor == null || actor.isBlank() ? "anonymous" : actor;
    }

    private Map<String, Object> toView(PromptTemplateEntity entity) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", entity.getId());
        view.put("name", entity.getName());
        view.put("category", entity.getCategory());
        view.put("description", entity.getDescription() == null ? "" : entity.getDescription());
        view.put("content", entity.getContent());
        view.put("variables", PromptInterpolator.parseDeclared(entity.getVariables()));
        view.put("defaultValues", entity.getDefaultValues() == null ? "" : entity.getDefaultValues());
        view.put("systemHint", entity.getSystemHint() == null ? "" : entity.getSystemHint());
        view.put("version", entity.getVersion());
        view.put("status", entity.getStatus());
        view.put("owner", entity.getOwner() == null ? "" : entity.getOwner());
        view.put("public", entity.isPublicFlag());
        view.put("usageCount", entity.getUsageCount());
        view.put("usedVariables", PromptInterpolator.scan(entity.getContent()));
        view.put("updatedAt", entity.getUpdatedAt() == null ? "" : entity.getUpdatedAt().toString());
        view.put("createdAt", entity.getCreatedAt() == null ? "" : entity.getCreatedAt().toString());
        return view;
    }
}

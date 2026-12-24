package com.omnisynth.prompt;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.common.TenantScope;
import com.omnisynth.model.ModelDtos;
import com.omnisynth.model.ModelRouterService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 模板调试（T-M6-04）：同一输入下多模板 / 多模型并排对比。
 *
 * <p>设计口径：</p>
 * <ul>
 *   <li>笛卡尔积上限 9 格（3 模板 × 3 模型），避免一次点击打爆模型配额；</li>
 *   <li>单格失败不影响其他格，失败原因写回该格，前端能看出「是模板问题还是模型问题」；</li>
 *   <li>对比结果可保存为一条记录，保存后模板改版不影响历史对比。</li>
 * </ul>
 */
@Service
public class PromptDebugService {

    /** 单次对比最多格子数，超出直接拒绝而不是静默截断 */
    private static final int MAX_CELLS = 9;

    private final PromptTemplateService templateService;
    private final ModelRouterService modelRouterService;
    private final PromptDebugRunRepository runRepository;
    private final TenantScope tenantScope;
    private final AuditService auditService;

    public PromptDebugService(PromptTemplateService templateService, ModelRouterService modelRouterService,
                              PromptDebugRunRepository runRepository, TenantScope tenantScope,
                              AuditService auditService) {
        this.templateService = templateService;
        this.modelRouterService = modelRouterService;
        this.runRepository = runRepository;
        this.tenantScope = tenantScope;
        this.auditService = auditService;
    }

    /**
     * 执行对比。
     *
     * @param templateIds 参与对比的模板 id 或名称
     * @param modelRefs   参与对比的模型 ref；空表表示用模板默认模型（首个可用模型）
     * @param input       用户输入
     * @param variables   变量值
     */
    @Transactional
    public Map<String, Object> compare(List<String> templateIds, List<String> modelRefs,
                                       String input, Map<String, ?> variables) {
        List<String> templates = templateIds == null ? List.of()
                : templateIds.stream().filter(id -> id != null && !id.isBlank()).toList();
        if (templates.isEmpty()) {
            throw BizException.badRequest("请至少选择一个模板");
        }
        List<String> models = modelRefs == null ? List.of()
                : modelRefs.stream().filter(ref -> ref != null && !ref.isBlank()).toList();
        if (models.isEmpty()) {
            models = List.of("");
        }
        if ((long) templates.size() * models.size() > MAX_CELLS) {
            throw BizException.badRequest("单次对比最多 " + MAX_CELLS + " 组（模板数 × 模型数），请减少选择");
        }
        String question = input == null ? "" : input.trim();
        if (question.isEmpty()) {
            throw BizException.badRequest("调试输入不能为空");
        }

        List<Map<String, Object>> cells = new ArrayList<>();
        for (String templateRef : templates) {
            PromptTemplateEntity template = templateService.resolveRef(templateRef);
            if (template == null) {
                cells.add(cell(templateRef, "", "模板不存在：" + templateRef, false, 0));
                continue;
            }
            PromptInterpolator.Result rendered = PromptInterpolator.render(template.getContent(), variables,
                    PromptInterpolator.parseDeclared(template.getVariables()));
            for (String modelRef : models) {
                String systemPrompt = template.getSystemHint();
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("templateId", template.getId());
                result.put("templateName", template.getName());
                result.put("templateVersion", template.getVersion());
                result.put("modelRef", modelRef);
                if (!rendered.missing().isEmpty()) {
                    Map<String, Object> failed = cell(template.getName(), modelRef,
                            "缺少变量：" + String.join("、", rendered.missing()), false, 0);
                    failed.put("missing", rendered.missing());
                    failed.put("templateId", template.getId());
                    result.putAll(failed);
                    cells.add(result);
                    continue;
                }
                long start = System.currentTimeMillis();
                try {
                    ModelDtos.ChatResult chat = modelRouterService.chatMessages(modelRef, systemPrompt, null,
                            rendered.text() + "\n\n" + question, null, 0, (Double) null);
                    long cost = System.currentTimeMillis() - start;
                    Map<String, Object> ok = cell(template.getName(), chat.modelName(), chat.content(), true, cost);
                    ok.put("templateId", template.getId());
                    ok.put("prompt", rendered.text());
                    result.putAll(ok);
                } catch (RuntimeException e) {
                    long cost = System.currentTimeMillis() - start;
                    Map<String, Object> failed = cell(template.getName(), modelRef,
                            "调用失败：" + e.getMessage(), false, cost);
                    failed.put("templateId", template.getId());
                    result.putAll(failed);
                }
                cells.add(result);
            }
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("input", question);
        response.put("cells", cells);
        return response;
    }

    /** 保存一次对比结果 */
    @Transactional
    public Map<String, Object> save(String title, String input, String variables, String results,
                                    List<String> templateIds, List<String> modelRefs) {
        PromptDebugRunEntity entity = new PromptDebugRunEntity();
        entity.setId(Ids.next("pdr"));
        entity.setTenantId(tenantScope.currentTenantId());
        String name = title == null ? "" : title.trim();
        entity.setTitle(name.isEmpty() ? "未命名对比" : name);
        entity.setInput(input);
        entity.setVariables(variables);
        entity.setResults(results);
        entity.setTemplateIds(templateIds == null ? "" : String.join(",", templateIds));
        entity.setModelRefs(modelRefs == null ? "" : String.join(",", modelRefs));
        entity.setOwner(currentUser());
        entity.setCreatedAt(LocalDateTime.now());
        PromptDebugRunEntity saved = runRepository.save(entity);
        auditService.success("保存模板对比", saved.getTitle(), "提示词模板", "对比记录 " + saved.getId());
        return toView(saved);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listRuns() {
        List<Map<String, Object>> result = new ArrayList<>();
        for (PromptDebugRunEntity entity : runRepository.findByTenantIdOrderByCreatedAtDesc(
                tenantScope.currentTenantId())) {
            result.add(toView(entity));
        }
        return result;
    }

    @Transactional
    public void deleteRun(String id) {
        PromptDebugRunEntity entity = runRepository.findByIdAndTenantId(id, tenantScope.currentTenantId())
                .orElseThrow(() -> BizException.notFound("对比记录不存在：" + id));
        runRepository.delete(entity);
    }

    private Map<String, Object> cell(String templateName, String modelName, String output,
                                     boolean ok, long costMs) {
        Map<String, Object> cell = new LinkedHashMap<>();
        cell.put("templateName", templateName);
        cell.put("modelName", modelName == null ? "" : modelName);
        cell.put("output", output == null ? "" : output);
        cell.put("ok", ok);
        cell.put("costMs", costMs);
        return cell;
    }

    private String currentUser() {
        String actor = ActorContext.get();
        return actor == null || actor.isBlank() ? "anonymous" : actor;
    }

    private Map<String, Object> toView(PromptDebugRunEntity entity) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", entity.getId());
        view.put("title", entity.getTitle());
        view.put("input", entity.getInput() == null ? "" : entity.getInput());
        view.put("variables", entity.getVariables() == null ? "" : entity.getVariables());
        view.put("results", entity.getResults() == null ? "" : entity.getResults());
        view.put("templateIds", entity.getTemplateIds() == null ? "" : entity.getTemplateIds());
        view.put("modelRefs", entity.getModelRefs() == null ? "" : entity.getModelRefs());
        view.put("owner", entity.getOwner() == null ? "" : entity.getOwner());
        view.put("createdAt", entity.getCreatedAt() == null ? "" : entity.getCreatedAt().toString());
        return view;
    }
}

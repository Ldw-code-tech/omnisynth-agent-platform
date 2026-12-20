package com.omnisynth.prompt;

import com.omnisynth.common.ApiResult;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 提示词模板接口（M6）：模板库、版本、调试对比 */
@RestController
@RequestMapping("/api/v1/prompts")
public class PromptController {

    private final PromptTemplateService templateService;
    private final PromptDebugService debugService;

    public PromptController(PromptTemplateService templateService, PromptDebugService debugService) {
        this.templateService = templateService;
        this.debugService = debugService;
    }

    /** 分类标签 */
    @GetMapping("/categories")
    public ApiResult<List<String>> categories() {
        return ApiResult.ok(templateService.categories());
    }

    /** 模板库列表 */
    @GetMapping
    public ApiResult<List<Map<String, Object>>> list(@RequestParam(required = false) String keyword,
                                                     @RequestParam(required = false) String status) {
        return ApiResult.ok(templateService.list(keyword, status));
    }

    @GetMapping("/{id}")
    public ApiResult<Map<String, Object>> detail(@PathVariable String id) {
        return ApiResult.ok(templateService.detail(id));
    }

    @PostMapping
    public ApiResult<Map<String, Object>> create(@RequestBody Map<String, Object> body) {
        return ApiResult.ok(templateService.create(text(body, "name"), text(body, "category"),
                text(body, "description"), text(body, "content"), text(body, "variables"),
                text(body, "defaultValues"), text(body, "systemHint"), flag(body, "public")));
    }

    @PutMapping("/{id}")
    public ApiResult<Map<String, Object>> update(@PathVariable String id,
                                                 @RequestBody Map<String, Object> body) {
        return ApiResult.ok(templateService.update(id, text(body, "name"), text(body, "category"),
                text(body, "description"), text(body, "content"), text(body, "variables"),
                text(body, "defaultValues"), text(body, "systemHint"), optionalFlag(body, "public"),
                text(body, "note")));
    }

    @DeleteMapping("/{id}")
    public ApiResult<Void> delete(@PathVariable String id) {
        templateService.delete(id);
        return ApiResult.ok(null);
    }

    /** 历史版本 */
    @GetMapping("/{id}/versions")
    public ApiResult<List<Map<String, Object>>> versions(@PathVariable String id) {
        return ApiResult.ok(templateService.versions(id));
    }

    /** 回滚到指定历史版本 */
    @PostMapping("/{id}/versions/{versionId}/rollback")
    public ApiResult<Map<String, Object>> rollback(@PathVariable String id, @PathVariable String versionId) {
        return ApiResult.ok(templateService.rollback(id, versionId));
    }

    /** 提交上架审批 */
    @PostMapping("/{id}/submit")
    public ApiResult<Map<String, Object>> submit(@PathVariable String id) {
        return ApiResult.ok(templateService.submit(id));
    }

    /** 下架 */
    @PostMapping("/{id}/offline")
    public ApiResult<Map<String, Object>> offline(@PathVariable String id) {
        return ApiResult.ok(templateService.offline(id));
    }

    /** 插值预览：只回显渲染结果与问题清单，不调用模型 */
    @PostMapping("/{id}/render")
    public ApiResult<Map<String, Object>> render(@PathVariable String id,
                                                 @RequestBody(required = false) Map<String, Object> body) {
        Map<String, Object> values = variables(body);
        PromptInterpolator.Result result = templateService.render(id, values, true);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("text", result.text());
        view.put("used", result.used());
        view.put("missing", result.missing());
        view.put("undeclared", result.undeclared());
        view.put("unused", result.unused());
        return ApiResult.ok(view);
    }

    // ==================== 调试对比 ====================

    /** 多模板 / 多模型并排对比 */
    @PostMapping("/debug/compare")
    public ApiResult<Map<String, Object>> compare(@RequestBody Map<String, Object> body) {
        return ApiResult.ok(debugService.compare(stringList(body, "templateIds"), stringList(body, "modelRefs"),
                text(body, "input"), variables(body)));
    }

    /** 保存对比结果 */
    @PostMapping("/debug/runs")
    public ApiResult<Map<String, Object>> saveRun(@RequestBody Map<String, Object> body) {
        return ApiResult.ok(debugService.save(text(body, "title"), text(body, "input"),
                text(body, "variables"), text(body, "results"),
                stringList(body, "templateIds"), stringList(body, "modelRefs")));
    }

    @GetMapping("/debug/runs")
    public ApiResult<List<Map<String, Object>>> listRuns() {
        return ApiResult.ok(debugService.listRuns());
    }

    @DeleteMapping("/debug/runs/{id}")
    public ApiResult<Void> deleteRun(@PathVariable String id) {
        debugService.deleteRun(id);
        return ApiResult.ok(null);
    }

    // ==================== 工具 ====================

    private String text(Map<String, Object> body, String key) {
        if (body == null) {
            return null;
        }
        Object value = body.get(key);
        return value == null ? null : String.valueOf(value);
    }

    private boolean flag(Map<String, Object> body, String key) {
        return body != null && body.get(key) instanceof Boolean value && value;
    }

    private Boolean optionalFlag(Map<String, Object> body, String key) {
        if (body == null) {
            return null;
        }
        return body.get(key) instanceof Boolean value ? value : null;
    }

    private List<String> stringList(Map<String, Object> body, String key) {
        if (body == null || !(body.get(key) instanceof List<?> list)) {
            return List.of();
        }
        return list.stream().filter(item -> item != null && !String.valueOf(item).isBlank())
                .map(String::valueOf).toList();
    }

    /** 变量值：支持 {"variables": {...}} 或直接扁平 KV */
    @SuppressWarnings("unchecked")
    private Map<String, Object> variables(Map<String, Object> body) {
        if (body == null) {
            return Map.of();
        }
        Object nested = body.get("variables");
        if (nested instanceof Map<?, ?> map) {
            Map<String, Object> values = new LinkedHashMap<>();
            map.forEach((key, value) -> values.put(String.valueOf(key), value));
            return values;
        }
        return Map.of();
    }
}

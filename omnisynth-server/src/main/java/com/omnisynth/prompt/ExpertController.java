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

import java.util.List;
import java.util.Map;

/** 专家体系接口（M6）：专家广场、创建、导出导入、上架审批 */
@RestController
@RequestMapping("/api/v1/experts")
public class ExpertController {

    private final ExpertService expertService;
    private final ExpertMentionResolver mentionResolver;

    public ExpertController(ExpertService expertService, ExpertMentionResolver mentionResolver) {
        this.expertService = expertService;
        this.mentionResolver = mentionResolver;
    }

    @GetMapping("/categories")
    public ApiResult<List<String>> categories() {
        return ApiResult.ok(expertService.categories());
    }

    /**
     * 专家列表。
     *
     * @param scope square 专家广场（默认，仅已发布） / mine 我创建的 / all 全部
     */
    @GetMapping
    public ApiResult<List<Map<String, Object>>> list(@RequestParam(required = false) String scope,
                                                     @RequestParam(required = false) String keyword,
                                                     @RequestParam(required = false) String category) {
        return ApiResult.ok(expertService.list(scope, keyword, category));
    }

    @GetMapping("/{id}")
    public ApiResult<Map<String, Object>> detail(@PathVariable String id) {
        return ApiResult.ok(expertService.detail(id));
    }

    @PostMapping
    public ApiResult<Map<String, Object>> create(@RequestBody Map<String, Object> body) {
        return ApiResult.ok(expertService.create(text(body, "name"), text(body, "alias"),
                text(body, "avatar"), text(body, "category"), text(body, "description"),
                text(body, "methodology"), text(body, "sop"), text(body, "tools"), text(body, "skills"),
                text(body, "promptTemplateId"), text(body, "greeting")));
    }

    @PutMapping("/{id}")
    public ApiResult<Map<String, Object>> update(@PathVariable String id,
                                                 @RequestBody Map<String, Object> body) {
        return ApiResult.ok(expertService.update(id, text(body, "name"), text(body, "alias"),
                text(body, "avatar"), text(body, "category"), text(body, "description"),
                text(body, "methodology"), text(body, "sop"), text(body, "tools"), text(body, "skills"),
                text(body, "promptTemplateId"), text(body, "greeting")));
    }

    @DeleteMapping("/{id}")
    public ApiResult<Void> delete(@PathVariable String id) {
        expertService.delete(id);
        return ApiResult.ok(null);
    }

    /** 提交上架审批 */
    @PostMapping("/{id}/submit")
    public ApiResult<Map<String, Object>> submit(@PathVariable String id) {
        return ApiResult.ok(expertService.submit(id));
    }

    /** 下架 */
    @PostMapping("/{id}/offline")
    public ApiResult<Map<String, Object>> offline(@PathVariable String id) {
        return ApiResult.ok(expertService.offline(id));
    }

    /** 导出专家包 */
    @GetMapping("/{id}/export")
    public ApiResult<Map<String, Object>> exportPackage(@PathVariable String id) {
        return ApiResult.ok(expertService.exportPackage(id));
    }

    /** 导入专家包 */
    @PostMapping("/import")
    public ApiResult<Map<String, Object>> importPackage(@RequestBody Map<String, Object> body) {
        return ApiResult.ok(expertService.importPackage(body));
    }

    /** 解析文本中的 @专家（供输入框提示与预览） */
    @PostMapping("/resolve")
    public ApiResult<Map<String, Object>> resolve(@RequestBody Map<String, Object> body) {
        ExpertMentionResolver.ResolveResult result = mentionResolver.resolve(text(body, "text"));
        Map<String, Object> view = new java.util.LinkedHashMap<>();
        view.put("hit", result.hit());
        view.put("alias", result.alias() == null ? "" : result.alias());
        view.put("cleaned", result.cleaned());
        view.put("warnings", result.warnings());
        view.put("expert", result.expert() == null ? null : expertService.detail(result.expert().getId()));
        return ApiResult.ok(view);
    }

    private String text(Map<String, Object> body, String key) {
        if (body == null) {
            return null;
        }
        Object value = body.get(key);
        return value == null ? null : String.valueOf(value);
    }
}

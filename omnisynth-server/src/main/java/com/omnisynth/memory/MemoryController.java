package com.omnisynth.memory;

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

/** 记忆系统接口（M4）：版本、条目、待确认、遗忘清理 */
@RestController
@RequestMapping("/api/v1/memory")
public class MemoryController {

    private final MemoryService memoryService;
    private final MemoryExtractor extractor;

    public MemoryController(MemoryService memoryService, MemoryExtractor extractor) {
        this.memoryService = memoryService;
        this.extractor = extractor;
    }

    /** 记忆总览统计 */
    @GetMapping("/stats")
    public ApiResult<Map<String, Object>> stats() {
        return ApiResult.ok(memoryService.stats());
    }

    /** 可选记忆类型 */
    @GetMapping("/categories")
    public ApiResult<List<String>> categories() {
        return ApiResult.ok(extractor.categories());
    }

    // ==================== 版本 ====================

    @GetMapping("/versions")
    public ApiResult<List<Map<String, Object>>> listVersions() {
        return ApiResult.ok(memoryService.listVersions());
    }

    @PostMapping("/versions")
    public ApiResult<Map<String, Object>> createVersion(@RequestBody Map<String, Object> body) {
        return ApiResult.ok(memoryService.createVersion(text(body, "name"), text(body, "description")));
    }

    @PutMapping("/versions/{id}")
    public ApiResult<Map<String, Object>> updateVersion(@PathVariable String id,
                                                        @RequestBody Map<String, Object> body) {
        return ApiResult.ok(memoryService.renameVersion(id, text(body, "name"), text(body, "description")));
    }

    @PostMapping("/versions/{id}/activate")
    public ApiResult<Map<String, Object>> activateVersion(@PathVariable String id) {
        return ApiResult.ok(memoryService.activateVersion(id));
    }

    @DeleteMapping("/versions/{id}")
    public ApiResult<Void> deleteVersion(@PathVariable String id) {
        memoryService.deleteVersion(id);
        return ApiResult.ok(null);
    }

    // ==================== 条目 ====================

    @GetMapping("/items")
    public ApiResult<List<Map<String, Object>>> listItems(@RequestParam(required = false) String versionId,
                                                          @RequestParam(required = false) String status,
                                                          @RequestParam(required = false) String keyword) {
        return ApiResult.ok(memoryService.listItems(versionId, status, keyword));
    }

    @PostMapping("/items")
    public ApiResult<Map<String, Object>> createItem(@RequestBody Map<String, Object> body) {
        double importance = body.get("importance") instanceof Number number ? number.doubleValue() : 0.5;
        return ApiResult.ok(memoryService.createItem(text(body, "versionId"), text(body, "category"),
                text(body, "content"), importance));
    }

    @PutMapping("/items/{id}")
    public ApiResult<Map<String, Object>> updateItem(@PathVariable String id,
                                                     @RequestBody Map<String, Object> body) {
        Double importance = body.get("importance") instanceof Number number ? number.doubleValue() : null;
        Boolean enabled = body.get("enabled") instanceof Boolean flag ? flag : null;
        return ApiResult.ok(memoryService.updateItem(id, text(body, "category"), text(body, "content"),
                importance, enabled));
    }

    @DeleteMapping("/items/{id}")
    public ApiResult<Void> deleteItem(@PathVariable String id) {
        memoryService.deleteItem(id);
        return ApiResult.ok(null);
    }

    // ==================== 待确认 ====================

    /** 采纳一条待确认记忆（可同时修改正文） */
    @PostMapping("/items/{id}/confirm")
    public ApiResult<Map<String, Object>> confirmItem(@PathVariable String id,
                                                      @RequestBody(required = false) Map<String, Object> body) {
        return ApiResult.ok(memoryService.confirmItem(id, body == null ? null : text(body, "content")));
    }

    /** 批量采纳或忽略待确认记忆 */
    @PostMapping("/pending/batch")
    @SuppressWarnings("unchecked")
    public ApiResult<Map<String, Object>> batchConfirm(@RequestBody Map<String, Object> body) {
        List<String> ids = body.get("ids") instanceof List<?> list
                ? list.stream().filter(item -> item instanceof String).map(item -> (String) item).toList()
                : List.of();
        boolean accept = !(body.get("accept") instanceof Boolean flag) || flag;
        return ApiResult.ok(memoryService.batchConfirm(ids, accept));
    }

    /** 从一段文本立即抽取（用于「从现在这条对话记住」的即时入口，不落库，只回显候选） */
    @PostMapping("/extract")
    public ApiResult<Map<String, Object>> extract(@RequestBody Map<String, Object> body) {
        List<MemoryExtractor.Candidate> candidates = extractor.extract(text(body, "text"));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("candidates", candidates);
        return ApiResult.ok(result);
    }

    // ==================== 遗忘 ====================

    /** 扫描可遗忘记忆（不删除，只标记） */
    @PostMapping("/forget/scan")
    public ApiResult<Map<String, Object>> scanStale() {
        return ApiResult.ok(memoryService.scanStale());
    }

    /** 清理所有已标记为可遗忘的记忆 */
    @PostMapping("/forget/purge")
    public ApiResult<Map<String, Object>> purgeStale() {
        return ApiResult.ok(memoryService.purgeStale());
    }

    private String text(Map<String, Object> body, String key) {
        if (body == null) {
            return null;
        }
        Object value = body.get(key);
        return value == null ? null : String.valueOf(value);
    }
}

package com.omnisynth.knowledge;

import com.omnisynth.common.ApiResult;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 知识库接口（P2-B）。
 *
 * <p>路径与前端 {@code runtime.ts} 一一对应；页面在运行模式为 server 时
 * 直接调用本控制器，Mock 模式则走本地模拟数据。</p>
 */
@RestController
@RequestMapping("/api/v1/knowledge-bases")
public class KnowledgeController {

    private final KnowledgeService knowledgeService;

    public KnowledgeController(KnowledgeService knowledgeService) {
        this.knowledgeService = knowledgeService;
    }

    /** 知识库列表 */
    @GetMapping
    public ApiResult<List<KnowledgeDtos.KbView>> list() {
        return ApiResult.ok(knowledgeService.list());
    }

    /** 新建知识库 */
    @PostMapping
    public ApiResult<KnowledgeDtos.KbView> create(@Valid @RequestBody KnowledgeDtos.KbCreateRequest request) {
        return ApiResult.ok(knowledgeService.create(request));
    }

    /** 知识库详情 */
    @GetMapping("/{id}")
    public ApiResult<KnowledgeDtos.KbView> detail(@PathVariable String id) {
        return ApiResult.ok(knowledgeService.detail(id));
    }

    /** 删除知识库（级联文档与切片） */
    @DeleteMapping("/{id}")
    public ApiResult<Void> delete(@PathVariable String id) {
        knowledgeService.delete(id);
        return ApiResult.ok();
    }

    /** 文档列表 */
    @GetMapping("/{id}/documents")
    public ApiResult<List<KnowledgeDtos.DocView>> documents(@PathVariable String id) {
        return ApiResult.ok(knowledgeService.listDocuments(id));
    }

    /** 上传文档：提交 UTF-8 文本内容，入库后立即切分 */
    @PostMapping("/{id}/documents")
    public ApiResult<KnowledgeDtos.DocView> upload(@PathVariable String id,
                                                   @Valid @RequestBody KnowledgeDtos.DocUploadRequest request) {
        return ApiResult.ok(knowledgeService.uploadDocument(id, request));
    }

    /** 检索测试：支持指定知识库与 TopK */
    @PostMapping("/retrieve")
    public ApiResult<KnowledgeDtos.RetrieveResponse> retrieve(
            @Valid @RequestBody KnowledgeDtos.RetrieveRequest request) {
        return ApiResult.ok(knowledgeService.retrieve(request));
    }
}

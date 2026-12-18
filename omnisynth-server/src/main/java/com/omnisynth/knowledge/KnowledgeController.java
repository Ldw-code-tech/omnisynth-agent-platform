package com.omnisynth.knowledge;

import com.omnisynth.common.ApiResult;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * 知识库接口（P2-B / M17 全功能补齐）。
 *
 * <p>路径规划：</p>
 * <ul>
 *   <li>{@code /knowledge-bases} 知识库 CRUD；</li>
 *   <li>{@code /knowledge-bases/{id}/documents} 文档四种来源统一入口；</li>
 *   <li>{@code /knowledge-bases/sources} 数据源适配器清单；</li>
 *   <li>{@code /knowledge-bases/chunk-preview} 切分预览；</li>
 *   <li>{@code /knowledge-bases/migrate}、{@code /stats}、{@code /vector-status} 运维端点。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/knowledge-bases")
public class KnowledgeController {

    /** 单文件上传上限：与前端提示保持一致 */
    private static final long MAX_UPLOAD_BYTES = 20L * 1024 * 1024;

    private final KnowledgeService knowledgeService;

    public KnowledgeController(KnowledgeService knowledgeService) {
        this.knowledgeService = knowledgeService;
    }

    /* ============================================================
     * 知识库管理
     * ============================================================ */

    @GetMapping
    public ApiResult<List<KnowledgeDtos.KbView>> list() {
        return ApiResult.ok(knowledgeService.list());
    }

    @GetMapping("/{id}")
    public ApiResult<KnowledgeDtos.KbView> detail(@PathVariable String id) {
        return ApiResult.ok(knowledgeService.detail(id));
    }

    @PostMapping
    public ApiResult<KnowledgeDtos.KbView> create(@Valid @RequestBody KnowledgeDtos.KbCreateRequest request) {
        return ApiResult.ok(knowledgeService.create(request));
    }

    /** 更新知识库检索与切分配置（T-M17-23） */
    @PutMapping("/{id}")
    public ApiResult<KnowledgeDtos.KbView> update(@PathVariable String id,
                                                  @RequestBody KnowledgeDtos.KbUpdateRequest request) {
        return ApiResult.ok(knowledgeService.update(id, request));
    }

    @DeleteMapping("/{id}")
    public ApiResult<Void> delete(@PathVariable String id) {
        knowledgeService.delete(id);
        return ApiResult.ok();
    }

    /* ============================================================
     * 文档
     * ============================================================ */

    @GetMapping("/{id}/documents")
    public ApiResult<List<KnowledgeDtos.DocView>> documents(@PathVariable String id) {
        return ApiResult.ok(knowledgeService.listDocuments(id));
    }

    /** 解析任务列表（T-M17-02）：仅返回未完成的文档，供前端进度轮询 */
    @GetMapping("/{id}/parse-jobs")
    public ApiResult<List<KnowledgeDtos.ParseJobView>> parseJobs(@PathVariable String id) {
        return ApiResult.ok(knowledgeService.listParseJobs(id));
    }

    /** 文本内容上传（兼容一期） */
    @PostMapping("/{id}/documents")
    public ApiResult<KnowledgeDtos.DocView> upload(@PathVariable String id,
                                                   @Valid @RequestBody KnowledgeDtos.DocUploadRequest request) {
        return ApiResult.ok(knowledgeService.uploadDocument(id, request));
    }

    /**
     * 文件上传（T-M17-02 / T-M17-04 / T-M17-05）。
     *
     * <p>multipart 提交原始字节，服务端按扩展名路由解析器；
     * 大小上限 20MB，防止误传大文件阻塞线程。</p>
     */
    @PostMapping(value = "/{id}/documents/upload", consumes = "multipart/form-data")
    public ApiResult<KnowledgeDtos.DocView> uploadFile(
            @PathVariable String id,
            @RequestPart("file") MultipartFile file,
            @RequestParam(required = false) String chunkStrategy,
            @RequestParam(required = false) Integer chunkSize,
            @RequestParam(required = false) Integer chunkOverlap) throws IOException {
        if (file == null || file.isEmpty()) {
            return ApiResult.fail(400, "请选择要上传的文件");
        }
        if (file.getSize() > MAX_UPLOAD_BYTES) {
            return ApiResult.fail(400, "文件超过 20MB 上限，请拆分后上传");
        }
        KnowledgeDtos.DocFileUploadRequest request = new KnowledgeDtos.DocFileUploadRequest(
                file.getOriginalFilename(), null, chunkStrategy, chunkSize, chunkOverlap,
                file.getBytes());
        return ApiResult.ok(knowledgeService.uploadFile(id, request));
    }

    /** 网页抓取入库（T-M17-06） */
    @PostMapping("/{id}/documents/url")
    public ApiResult<KnowledgeDtos.DocView> uploadUrl(@PathVariable String id,
                                                      @Valid @RequestBody KnowledgeDtos.UrlIngestRequest request) {
        return ApiResult.ok(knowledgeService.uploadUrl(id, request));
    }

    /** 工作空间文件接入（T-M17-07） */
    @PostMapping("/{id}/documents/workspace")
    public ApiResult<KnowledgeDtos.DocView> uploadWorkspace(
            @PathVariable String id,
            @Valid @RequestBody KnowledgeDtos.WorkspaceIngestRequest request) {
        return ApiResult.ok(knowledgeService.uploadWorkspace(id, request));
    }

    /**
     * 知识库文档回写工作空间（T-M17-25 反向链路）。
     *
     * <p>把知识库里的文档按切片还原为文本复制到工作空间，打通「工作空间 ↔ 知识库」双向链路，
     * 便于任务直接引用与交付。</p>
     */
    @PostMapping("/{id}/documents/export-workspace")
    public ApiResult<KnowledgeDtos.ExportToWorkspaceResponse> exportToWorkspace(
            @PathVariable String id,
            @RequestBody(required = false) KnowledgeDtos.ExportToWorkspaceRequest request) {
        KnowledgeDtos.ExportToWorkspaceRequest body = request == null
                ? new KnowledgeDtos.ExportToWorkspaceRequest(null, null, null, null) : request;
        return ApiResult.ok(knowledgeService.exportToWorkspace(id, body));
    }

    /** 数据源接入（T-M17-08） */    @PostMapping("/{id}/documents/datasource")
    public ApiResult<KnowledgeDtos.DocView> uploadDatasource(
            @PathVariable String id,
            @Valid @RequestBody KnowledgeDtos.DatasourceIngestRequest request) {
        return ApiResult.ok(knowledgeService.uploadDatasource(id, request));
    }

    /** 删除文档并同步清理向量（T-M17-13） */
    @DeleteMapping("/{id}/documents/{docId}")
    public ApiResult<Void> deleteDocument(@PathVariable String id, @PathVariable String docId) {
        knowledgeService.deleteDocument(id, docId);
        return ApiResult.ok();
    }

    /** 重试解析失败文档（T-M17-02） */
    @PostMapping("/{id}/documents/{docId}/retry")
    public ApiResult<KnowledgeDtos.DocView> retry(@PathVariable String id, @PathVariable String docId) {
        return ApiResult.ok(knowledgeService.retryParse(id, docId));
    }

    /* ============================================================
     * 切分预览 / 数据源
     * ============================================================ */

    /** 切分预览（T-M17-09）：纯计算，可反复调节参数 */
    @PostMapping("/chunk-preview")
    public ApiResult<KnowledgeDtos.ChunkPreviewResponse> chunkPreview(
            @Valid @RequestBody KnowledgeDtos.ChunkPreviewRequest request) {
        return ApiResult.ok(knowledgeService.previewChunks(request));
    }

    /** 数据源清单（T-M17-08） */
    @GetMapping("/sources")
    public ApiResult<List<KnowledgeDtos.SourceView>> sources() {
        return ApiResult.ok(knowledgeService.listSources());
    }

    /** 数据源条目列表：用于选择具体接入对象 */
    @GetMapping("/sources/{code}/items")
    public ApiResult<List<KnowledgeDtos.SourceItem>> sourceItems(
            @PathVariable String code,
            @RequestParam(required = false) Map<String, String> params) {
        return ApiResult.ok(knowledgeService.listSourceItems(code, params));
    }

    /** 支持的文件类型：前端上传控件 accept 与提示文案 */
    @GetMapping("/file-types")
    public ApiResult<List<String>> fileTypes() {
        return ApiResult.ok(knowledgeService.supportedFileTypes());
    }

    /* ============================================================
     * 检索
     * ============================================================ */

    /** 检索测试台（T-M17-19 / T-M17-22） */
    @PostMapping("/retrieve")
    public ApiResult<KnowledgeDtos.RetrieveResponse> retrieve(
            @Valid @RequestBody KnowledgeDtos.RetrieveRequest request) {
        return ApiResult.ok(knowledgeService.retrieve(request));
    }

    /* ============================================================
     * 运维
     * ============================================================ */

    /** 重建索引（T-M17-14） */
    @PostMapping("/{id}/reindex")
    public ApiResult<KnowledgeDtos.MigrateResponse> reindex(@PathVariable String id,
                                                            @RequestBody(required = false)
                                                            KnowledgeDtos.ReindexRequest request) {
        return ApiResult.ok(knowledgeService.reindex(id, request));
    }

    /** 存量向量迁移（T-M17-15）：全库或指定知识库 */
    @PostMapping("/migrate")
    public ApiResult<KnowledgeDtos.MigrateResponse> migrate(@RequestBody(required = false)
                                                            KnowledgeDtos.MigrateRequest request) {
        return ApiResult.ok(knowledgeService.migrate(request));
    }

    /** 统计看板（T-M17-24） */
    @GetMapping("/stats")
    public ApiResult<KnowledgeDtos.StatsView> stats() {
        return ApiResult.ok(knowledgeService.stats());
    }

    /** 向量后端状态（T-M17-16） */
    @GetMapping("/vector-status")
    public ApiResult<KnowledgeDtos.VectorBackendView> vectorStatus() {
        return ApiResult.ok(knowledgeService.vectorStatus());
    }
}

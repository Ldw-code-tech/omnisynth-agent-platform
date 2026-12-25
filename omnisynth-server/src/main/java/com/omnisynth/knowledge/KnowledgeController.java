package com.omnisynth.knowledge;

import com.omnisynth.common.ApiResult;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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
import java.time.Duration;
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
    /** 治理能力（T-KB-06）：文件夹树、标签与自定义元数据 */
    private final KnowledgeGovernanceService governanceService;
    /** 切片编辑（T-KB-07）：分块编辑、版本历史、回滚 */
    private final KnowledgeChunkEditService chunkEditService;
    /** 配额与限流（T-KB-08） */
    private final KnowledgeQuotaService quotaService;

    public KnowledgeController(KnowledgeService knowledgeService,
                               KnowledgeGovernanceService governanceService,
                               KnowledgeChunkEditService chunkEditService,
                               KnowledgeQuotaService quotaService) {
        this.knowledgeService = knowledgeService;
        this.governanceService = governanceService;
        this.chunkEditService = chunkEditService;
        this.quotaService = quotaService;
    }

    /* ============================================================
     * 知识库管理
     * ============================================================ */

    /**
     * 知识库列表（T-KB-18）：支持 scope（all / mine / favorite / recent）、
     * sort（updatedAt / createdAt / name）与 order（desc / asc），不传时保持默认行为。
     */
    @GetMapping
    public ApiResult<List<KnowledgeDtos.KbView>> list(
            @RequestParam(required = false) String scope,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String order) {
        return ApiResult.ok(knowledgeService.list(scope, sort, order));
    }

    /** 切换收藏（T-KB-18） */
    @PostMapping("/{id}/favorite")
    public ApiResult<Map<String, Object>> favorite(@PathVariable String id) {
        return ApiResult.ok(knowledgeService.toggleFavorite(id));
    }

    /** 记录最近访问（T-KB-18） */
    @PostMapping("/{id}/visit")
    public ApiResult<Void> visit(@PathVariable String id) {
        knowledgeService.visit(id);
        return ApiResult.ok();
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

    /**
     * 文档列表（T-KB-06 支持筛选）：tagId 按标签筛选，folderId 按文件夹筛选
     * （folderId=root 表示根目录）。
     */
    @GetMapping("/{id}/documents")
    public ApiResult<List<KnowledgeDtos.DocView>> documents(
            @PathVariable String id,
            @RequestParam(required = false) String tagId,
            @RequestParam(required = false) String folderId) {
        return ApiResult.ok(knowledgeService.listDocuments(id, tagId, folderId));
    }

    /** 解析任务列表（T-M17-02）：仅返回未完成的文档，供前端进度轮询 */
    @GetMapping("/{id}/parse-jobs")
    public ApiResult<List<KnowledgeDtos.ParseJobView>> parseJobs(@PathVariable String id) {
        return ApiResult.ok(knowledgeService.listParseJobs(id));
    }

    /** 单文档解析详情（T-KB-15）：阶段时间线、排队中与疑似卡住状态 */
    @GetMapping("/{id}/documents/{docId}/parse-job")
    public ApiResult<KnowledgeDtos.ParseJobView> parseJob(@PathVariable String id,
                                                          @PathVariable String docId) {
        return ApiResult.ok(knowledgeService.parseJob(id, docId));
    }

    /** 停止解析（T-KB-15）：终止任务并置文档为失败可重试，不破坏既有切片 */
    @PostMapping("/{id}/documents/{docId}/stop")
    public ApiResult<KnowledgeDtos.ParseJobView> stopParse(@PathVariable String id,
                                                           @PathVariable String docId) {
        return ApiResult.ok(knowledgeService.stopParse(id, docId));
    }

    /** 批量重新解析（第四批追加）：按原始来源重解析，不可回溯时退化重建索引 */
    @PostMapping("/{id}/documents/batch-reparse")
    public ApiResult<KnowledgeDtos.BatchReparseResponse> batchReparse(
            @PathVariable String id,
            @RequestBody(required = false) KnowledgeDtos.BatchReparseRequest request) {
        return ApiResult.ok(knowledgeService.batchReparse(id, request));
    }

    /** 批量下载原始文件（第四批追加）：打包 ZIP，无留存原文件的文档按切片还原文本 */
    @PostMapping("/{id}/documents/batch-download")
    public ResponseEntity<byte[]> batchDownload(
            @PathVariable String id,
            @RequestBody(required = false) KnowledgeDtos.DocBatchRequest request) {
        KnowledgeService.DocZip zip = knowledgeService.batchDownloadZip(id, request);
        String encoded = java.net.URLEncoder.encode(zip.fileName(),
                java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/zip"))
                .header("Content-Disposition",
                        "attachment; filename=\"documents.zip\"; filename*=UTF-8''" + encoded)
                .body(zip.bytes());
    }

    /** 上传任务列表（T-KB-16）：不传 kbId 时返回当前用户可见库的最近任务 */
    @GetMapping("/tasks")
    public ApiResult<List<KnowledgeDtos.TaskView>> tasks(
            @RequestParam(required = false) String kbId) {
        return ApiResult.ok(knowledgeService.listTasks(kbId));
    }

    /** 取消任务（T-KB-16）：待执行直接取消，处理中由 Worker 在检查点收敛 */
    @PostMapping("/tasks/{taskId}/cancel")
    public ApiResult<KnowledgeDtos.TaskView> cancelTask(@PathVariable String taskId) {
        return ApiResult.ok(knowledgeService.cancelTask(taskId));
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
     * 切片编辑 / 版本快照 / 回滚（T-KB-07）
     * ============================================================ */

    /** 文档切片列表：分块编辑区数据源 */
    @GetMapping("/{id}/documents/{docId}/chunks")
    public ApiResult<List<KnowledgeDtos.ChunkView>> chunks(@PathVariable String id,
                                                           @PathVariable String docId) {
        return ApiResult.ok(chunkEditService.listChunks(id, docId));
    }

    /** 编辑切片：带 expectedVersion 乐观锁，版本不一致返回 409 */
    @PutMapping("/chunks/{chunkId}")
    public ApiResult<KnowledgeDtos.ChunkView> updateChunk(
            @PathVariable String chunkId,
            @Valid @RequestBody KnowledgeDtos.ChunkUpdateRequest request) {
        return ApiResult.ok(chunkEditService.updateChunk(chunkId, request));
    }

    /** 切片历史版本：新版本在前 */
    @GetMapping("/chunks/{chunkId}/versions")
    public ApiResult<List<KnowledgeDtos.ChunkVersionView>> chunkVersions(@PathVariable String chunkId) {
        return ApiResult.ok(chunkEditService.versions(chunkId));
    }

    /** 回滚切片到指定历史版本（生成新版本，不删除历史） */
    @PostMapping("/chunks/{chunkId}/rollback")
    public ApiResult<KnowledgeDtos.ChunkView> rollbackChunk(
            @PathVariable String chunkId,
            @RequestBody KnowledgeDtos.ChunkRollbackRequest request) {
        return ApiResult.ok(chunkEditService.rollback(chunkId, request));
    }

    /** 校对图片描述 / OCR 文本（T-KB-17）：带 expectedVersion 乐观锁，同步重算检索内容 */
    @PutMapping("/chunks/{chunkId}/image-text")
    public ApiResult<KnowledgeDtos.ChunkView> updateImageText(
            @PathVariable String chunkId,
            @RequestBody KnowledgeDtos.ImageTextUpdateRequest request) {
        return ApiResult.ok(chunkEditService.updateImageText(chunkId, request));
    }

    /* ============================================================
     * 图片画廊（T-KB-13）
     * ============================================================ */

    /** 图片列表：支持按描述 / OCR / 文档名过滤，T-KB-17 追加来源文档过滤 */
    @GetMapping("/{id}/images")
    public ApiResult<List<KnowledgeDtos.ImageItem>> images(
            @PathVariable String id,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String docId) {
        return ApiResult.ok(knowledgeService.listImages(id, q, docId));
    }

    /**
     * 图片画廊分页（T-KB-17）：返回 items + total + 来源文档聚合。
     * docIds 为逗号分隔的文档 ID 列表，空表示不限。
     */
    @GetMapping("/{id}/images/page")
    public ApiResult<KnowledgeDtos.ImagePageView> imagePage(
            @PathVariable String id,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String docIds,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "12") int size) {
        List<String> docList = docIds == null || docIds.isBlank()
                ? List.of()
                : List.of(docIds.split(",")).stream().map(String::trim)
                .filter(item -> !item.isEmpty()).toList();
        return ApiResult.ok(knowledgeService.listImagesPage(id, q, docList, page, size));
    }

    /** 图片原图：前端以带 token 的地址直接引用（缩略图 / 大图预览） */
    @GetMapping("/{id}/images/{chunkId}/raw")
    public ResponseEntity<byte[]> imageRaw(@PathVariable String id, @PathVariable String chunkId) {
        KnowledgeService.ImageBinary image = knowledgeService.imageBinary(id, chunkId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(image.mimeType()))
                .cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePrivate())
                .body(image.bytes());
    }

    /* ============================================================
     * 治理能力：文件夹树 / 标签 / 自定义元数据（T-KB-06）
     * ============================================================ */

    /** 文件夹列表：平铺返回，path 表达层级 */
    @GetMapping("/{id}/folders")
    public ApiResult<List<KnowledgeDtos.FolderView>> folders(@PathVariable String id) {
        return ApiResult.ok(governanceService.listFolders(id));
    }

    /** 新建文件夹 */
    @PostMapping("/{id}/folders")
    public ApiResult<KnowledgeDtos.FolderView> createFolder(
            @PathVariable String id,
            @Valid @RequestBody KnowledgeDtos.FolderCreateRequest request) {
        return ApiResult.ok(governanceService.createFolder(id, request));
    }

    /** 更新/移动文件夹 */
    @PutMapping("/{id}/folders/{folderId}")
    public ApiResult<KnowledgeDtos.FolderView> updateFolder(
            @PathVariable String id,
            @PathVariable String folderId,
            @RequestBody KnowledgeDtos.FolderUpdateRequest request) {
        return ApiResult.ok(governanceService.updateFolder(id, folderId, request));
    }

    /** 删除文件夹：非空时拒绝 */
    @DeleteMapping("/{id}/folders/{folderId}")
    public ApiResult<Void> deleteFolder(@PathVariable String id, @PathVariable String folderId) {
        governanceService.deleteFolder(id, folderId);
        return ApiResult.ok();
    }

    /** 批量移动文档到文件夹 */
    @PostMapping("/{id}/documents/batch-move")
    public ApiResult<Map<String, Object>> moveDocuments(
            @PathVariable String id,
            @RequestBody KnowledgeDtos.DocBatchMoveRequest request) {
        int moved = governanceService.moveDocs(id, request);
        return ApiResult.ok(Map.of("moved", moved));
    }

    /** 批量设置文档标签（覆盖原标签，空列表表示清空） */
    @PostMapping("/{id}/documents/batch-tags")
    public ApiResult<Map<String, Object>> setDocumentTags(
            @PathVariable String id,
            @RequestBody KnowledgeDtos.DocBatchTagRequest request) {
        int updated = governanceService.setDocTags(id, request);
        return ApiResult.ok(Map.of("updated", updated));
    }

    /** 设置文档自定义元数据（整体覆盖，最多 20 项） */
    @PutMapping("/{id}/documents/{docId}/metadata")
    public ApiResult<Map<String, String>> setDocumentMetadata(
            @PathVariable String id,
            @PathVariable String docId,
            @RequestBody KnowledgeDtos.DocMetadataRequest request) {
        return ApiResult.ok(governanceService.updateMetadata(id, docId, request));
    }

    /* ============================================================
     * 配额与限流（T-KB-08）
     * ============================================================ */

    /** 知识库活动流（T-KB-10）：按时间倒序聚合该库操作与检索事件 */
    @GetMapping("/{id}/activities")
    public ApiResult<List<KnowledgeDtos.ActivityView>> activities(
            @PathVariable String id,
            @RequestParam(defaultValue = "50") int limit) {
        return ApiResult.ok(knowledgeService.activities(id, limit));
    }

    /** 当前租户知识库配额与用量 */
    @GetMapping("/quota")
    public ApiResult<KnowledgeDtos.QuotaView> quota() {
        return ApiResult.ok(quotaService.currentQuota());
    }

    /** 调整当前租户知识库配额：仅管理员，字段为空不改，0 表示不限量 */
    @PutMapping("/quota")
    public ApiResult<KnowledgeDtos.QuotaView> updateQuota(
            @RequestBody KnowledgeDtos.QuotaUpdateRequest request) {
        return ApiResult.ok(quotaService.updateQuota(request));
    }

    /** 标签列表（租户级） */
    @GetMapping("/tags")
    public ApiResult<List<KnowledgeDtos.TagView>> tags() {
        return ApiResult.ok(governanceService.listTags());
    }

    /** 新建标签 */
    @PostMapping("/tags")
    public ApiResult<KnowledgeDtos.TagView> createTag(
            @Valid @RequestBody KnowledgeDtos.TagCreateRequest request) {
        return ApiResult.ok(governanceService.createTag(request));
    }

    /** 更新标签 */
    @PutMapping("/tags/{tagId}")
    public ApiResult<KnowledgeDtos.TagView> updateTag(
            @PathVariable String tagId,
            @RequestBody KnowledgeDtos.TagUpdateRequest request) {
        return ApiResult.ok(governanceService.updateTag(tagId, request));
    }

    /** 删除标签 */
    @DeleteMapping("/tags/{tagId}")
    public ApiResult<Void> deleteTag(@PathVariable String tagId) {
        governanceService.deleteTag(tagId);
        return ApiResult.ok();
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

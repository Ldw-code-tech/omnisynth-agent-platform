package com.omnisynth.workspace;

import com.omnisynth.common.ApiResult;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 工作空间与文件管理接口（M1 / T-M1-07 ~ T-M1-12）。
 *
 * <p>路径约定：{@code /api/v1/workspaces}。</p>
 */
@RestController
@RequestMapping("/api/v1/workspaces")
public class WorkspaceController {

    private final WorkspaceService workspaceService;
    private final WorkspacePaths paths;

    public WorkspaceController(WorkspaceService workspaceService, WorkspacePaths paths) {
        this.workspaceService = workspaceService;
        this.paths = paths;
    }

    // ============================ 空间 ============================

    /** 默认空间：不存在自动创建（T-M1-07） */
    @GetMapping("/default")
    public ApiResult<WorkspaceDtos.WorkspaceView> defaultWorkspace() {
        return ApiResult.ok(workspaceService.ensureDefaultWorkspace());
    }

    @GetMapping
    public ApiResult<List<WorkspaceDtos.WorkspaceView>> listSpaces() {
        return ApiResult.ok(workspaceService.listMine());
    }

    @PostMapping
    public ApiResult<WorkspaceDtos.WorkspaceView> createSpace(
            @RequestBody WorkspaceDtos.CreateWorkspaceRequest request) {
        return ApiResult.ok(workspaceService.createSpace(request));
    }

    /** 新建「我的工作空间」：用户自建的运行目录，可与项目空间并行持有沙箱 */
    @PostMapping("/mine")
    public ApiResult<WorkspaceDtos.WorkspaceView> createMySpace(
            @RequestBody WorkspaceDtos.CreateMySpaceRequest request) {
        return ApiResult.ok(workspaceService.createMySpace(request));
    }

    @GetMapping("/{workspaceId}")
    public ApiResult<WorkspaceDtos.WorkspaceView> detail(@PathVariable String workspaceId) {
        return ApiResult.ok(workspaceService.detail(workspaceId));
    }

    @DeleteMapping("/{workspaceId}")
    public ApiResult<Void> deleteSpace(@PathVariable String workspaceId) {
        workspaceService.deleteSpace(workspaceId);
        return ApiResult.ok();
    }

    // ============================ 目录与文件 ============================

    /** 目录内容（含面包屑） */
    @GetMapping("/{workspaceId}/files")
    public ApiResult<WorkspaceDtos.DirectoryView> list(@PathVariable String workspaceId,
                                                       @RequestParam(required = false) String path) {
        return ApiResult.ok(workspaceService.list(workspaceId, path));
    }

    /**
     * 多文件上传（T-M1-08）：逐文件返回结果，失败项带原因，不因单个失败中断整批。
     */
    @PostMapping("/{workspaceId}/upload")
    public ApiResult<List<WorkspaceDtos.UploadResult>> upload(@PathVariable String workspaceId,
                                                              @RequestParam(required = false) String path,
                                                              @RequestPart("files") List<MultipartFile> files)
            throws IOException {
        paths.validateCount(files.size());
        List<WorkspaceDtos.UploadResult> results = new ArrayList<>();
        for (MultipartFile file : files) {
            String name = file.getOriginalFilename() == null ? "未命名文件" : file.getOriginalFilename();
            try {
                WorkspaceDtos.FileView view = workspaceService.upload(workspaceId, path, name, file.getBytes());
                results.add(new WorkspaceDtos.UploadResult(name, view.path(), true, "上传成功"));
            } catch (RuntimeException e) {
                // 单文件失败不阻断整批，逐条返回结构化原因
                results.add(new WorkspaceDtos.UploadResult(name, null, false, e.getMessage()));
            }
        }
        return ApiResult.ok(results);
    }

    /** 新建目录 */
    @PostMapping("/{workspaceId}/mkdir")
    public ApiResult<WorkspaceDtos.FileView> mkdir(@PathVariable String workspaceId,
                                                   @RequestBody WorkspaceDtos.MkdirRequest request) {
        return ApiResult.ok(workspaceService.mkdir(workspaceId, request));
    }

    /** 重命名 */
    @PostMapping("/{workspaceId}/rename")
    public ApiResult<WorkspaceDtos.FileView> rename(@PathVariable String workspaceId,
                                                    @RequestParam String path,
                                                    @RequestBody WorkspaceDtos.RenameRequest request) {
        return ApiResult.ok(workspaceService.rename(workspaceId, path, request));
    }

    /** 移动 */
    @PostMapping("/{workspaceId}/move")
    public ApiResult<WorkspaceDtos.FileView> move(@PathVariable String workspaceId,
                                                  @RequestParam String path,
                                                  @RequestBody WorkspaceDtos.MoveRequest request) {
        return ApiResult.ok(workspaceService.move(workspaceId, path, request));
    }

    /** 删除（软删除，目录递归） */
    @DeleteMapping("/{workspaceId}/file")
    public ApiResult<Void> delete(@PathVariable String workspaceId, @RequestParam String path) {
        workspaceService.delete(workspaceId, path);
        return ApiResult.ok();
    }

    /** 搜索 */
    @GetMapping("/{workspaceId}/search")
    public ApiResult<List<WorkspaceDtos.FileView>> search(@PathVariable String workspaceId,
                                                          @RequestParam(required = false) String keyword,
                                                          @RequestParam(required = false) String ext,
                                                          @RequestParam(defaultValue = "50") int limit) {
        return ApiResult.ok(workspaceService.search(workspaceId, keyword, ext, limit));
    }

    /**
     * 预览 / 下载（T-M1-12）：内联返回文件流；超过内联上限返回 413，
     * 提示前端走分片加载或下载，避免一次性拉取大文件。
     */
    @GetMapping("/{workspaceId}/content")
    public ResponseEntity<byte[]> content(@PathVariable String workspaceId,
                                          @RequestParam String path,
                                          @RequestParam(defaultValue = "false") boolean download) {
        WorkspaceDtos.FileContent content = workspaceService.read(workspaceId, path);
        MediaType mediaType = content.mimeType() == null
                ? MediaType.APPLICATION_OCTET_STREAM
                : MediaType.parseMediaType(content.mimeType());
        ContentDisposition disposition = download
                ? ContentDisposition.attachment().filename(content.name(), StandardCharsets.UTF_8).build()
                : ContentDisposition.inline().filename(content.name(), StandardCharsets.UTF_8).build();
        return ResponseEntity.ok()
                .contentType(mediaType)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentLength(content.sizeBytes())
                .body(content.data());
    }
}

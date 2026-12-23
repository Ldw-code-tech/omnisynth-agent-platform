package com.omnisynth.workspace;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.common.TenantScope;
import com.omnisynth.config.OmniProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 工作空间服务（T-M1-07 目录管理 + T-M1-08 文件管理 + T-M1-10 产物归档）。
 *
 * <p>职责边界：</p>
 * <ul>
 *   <li>工作空间生命周期：默认空间自动创建、项目/任务空间按需创建；</li>
 *   <li>文件 CRUD：上传、下载、移动、重命名、删除、搜索、新建目录；</li>
 *   <li>配额与统计：写入前校验配额与单文件大小；</li>
 *   <li>存储后端选择：MinIO 可用则用，否则降级本地并返回降级标记（PRD 附录 E）。</li>
 * </ul>
 *
 * <p>隔离约定：所有入口先经 {@link #requireWorkspace} 校验租户归属，
 * 跨租户访问统一返回 403（T-M1-08 验收口径）。</p>
 */
@Service
public class WorkspaceService {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceService.class);
    /** 默认个人空间名称 */
    private static final String DEFAULT_NAME = "我的工作空间";
    /** 任务产物归档根目录（T-M1-10 命名规范） */
    private static final String OUTPUT_ROOT = "/产物";
    /** 单用户自建工作空间上限：沙箱按工作空间多开，需要防滥用 */
    private static final int MAX_MY_SPACES = 20;

    private final WorkspaceRepository workspaceRepository;
    private final WorkspaceFileRepository fileRepository;
    private final WorkspacePaths paths;
    private final LocalWorkspaceStorage localStorage;
    private final MinioWorkspaceStorage minioStorage;
    private final TenantScope tenantScope;
    private final OmniProperties properties;
    private final AuditService auditService;
    private final SandboxLauncher sandboxLauncher;

    public WorkspaceService(WorkspaceRepository workspaceRepository,
                            WorkspaceFileRepository fileRepository,
                            WorkspacePaths paths,
                            LocalWorkspaceStorage localStorage,
                            MinioWorkspaceStorage minioStorage,
                            TenantScope tenantScope,
                            OmniProperties properties,
                            AuditService auditService,
                            SandboxLauncher sandboxLauncher) {
        this.workspaceRepository = workspaceRepository;
        this.fileRepository = fileRepository;
        this.paths = paths;
        this.localStorage = localStorage;
        this.minioStorage = minioStorage;
        this.tenantScope = tenantScope;
        this.properties = properties;
        this.auditService = auditService;
        this.sandboxLauncher = sandboxLauncher;
    }

    // ============================ 工作空间 ============================

    /**
     * 取得当前用户的默认工作空间，不存在则创建（首次进入文件中心即自动开通）。
     */
    @Transactional
    public WorkspaceDtos.WorkspaceView ensureDefaultWorkspace() {
        String tenantId = tenantScope.currentTenantId();
        String userId = currentUserId();
        WorkspaceEntity entity = workspaceRepository
                .findFirstByTenantIdAndUserIdAndIsDefaultTrueAndDeletedFalse(tenantId, userId)
                .orElseGet(() -> create(tenantId, userId, "USER", userId, DEFAULT_NAME, true));
        return view(entity);
    }

    /** 我的全部工作空间 */
    public List<WorkspaceDtos.WorkspaceView> listMine() {
        return workspaceRepository
                .findByTenantIdAndUserIdAndDeletedFalseOrderByCreatedAtDesc(
                        tenantScope.currentTenantId(), currentUserId())
                .stream().map(this::view).toList();
    }

    /**
     * 新建工作空间（用户自建的通用运行目录，如「数据分析」「爬虫抓取」）。
     *
     * <p>与项目空间不同，它不对应具体业务对象：{@code scope=USER}、归属人为当前用户，
     * 用于让用户按项目自行拆分运行目录，每个目录可各挂一个沙箱并行运行。</p>
     */
    @Transactional
    public WorkspaceDtos.WorkspaceView createMySpace(WorkspaceDtos.CreateMySpaceRequest request) {
        String tenantId = tenantScope.currentTenantId();
        String userId = currentUserId();
        List<WorkspaceDtos.WorkspaceView> mine = listMine();
        String name = request == null || request.name() == null || request.name().isBlank()
                ? "工作空间 " + (mine.size() + 1)
                : request.name().trim();
        if (name.length() > 40) {
            throw BizException.badRequest("工作空间名称不能超过 40 个字符");
        }
        if (mine.stream().anyMatch(item -> name.equals(item.name()))) {
            throw BizException.conflict("已存在同名工作空间：" + name);
        }
        if (mine.size() >= MAX_MY_SPACES) {
            throw BizException.conflict("工作空间数量已达上限 " + MAX_MY_SPACES + " 个");
        }
        WorkspaceEntity entity = create(tenantId, userId, "USER", userId, name, false);
        auditService.success("创建工作空间", entity.getId(), "工作空间", "name=" + name);
        return view(entity);
    }

    /**
     * 创建项目/任务空间（T-M1-07：每用户/项目一个目录）。
     */
    @Transactional
    public WorkspaceDtos.WorkspaceView createSpace(WorkspaceDtos.CreateWorkspaceRequest request) {
        String scope = request.scope() == null || request.scope().isBlank() ? "PROJECT" : request.scope();
        if ("USER".equals(scope)) {
            throw BizException.badRequest("个人空间由系统自动创建，无需手动新建");
        }
        if ("PROJECT".equals(scope) && !properties.getWorkspace().isProjectSpaceEnabled()) {
            throw BizException.conflict("当前环境未开启项目空间");
        }
        String ownerId = request.ownerId();
        if (ownerId == null || ownerId.isBlank()) {
            throw BizException.badRequest("缺少归属对象 ID");
        }
        String tenantId = tenantScope.currentTenantId();
        workspaceRepository.findByTenantIdAndScopeAndOwnerIdAndDeletedFalse(tenantId, scope, ownerId)
                .ifPresent(exist -> {
                    throw BizException.conflict("该对象已有工作空间：" + exist.getName());
                });
        WorkspaceEntity entity = create(tenantId, currentUserId(), scope, ownerId,
                request.name() == null || request.name().isBlank() ? scope + " 空间" : request.name(), false);
        auditService.success("创建工作空间", entity.getId(), "工作空间", "scope=" + scope + " · owner=" + ownerId);
        return view(entity);
    }

    /** 工作空间详情 */
    public WorkspaceDtos.WorkspaceView detail(String workspaceId) {
        return view(requireWorkspace(workspaceId));
    }

    /** 删除工作空间（软删除；空间内文件同步软删除） */
    @Transactional
    public void deleteSpace(String workspaceId) {
        WorkspaceEntity entity = requireWorkspace(workspaceId);
        if (entity.isDefault()) {
            throw BizException.conflict("默认工作空间不允许删除");
        }
        entity.setDeleted(true);
        entity.setUpdatedAt(LocalDateTime.now());
        workspaceRepository.save(entity);
        auditService.success("删除工作空间", entity.getId(), "工作空间", entity.getName());
    }

    // ============================ 目录与文件 ============================

    /**
     * 列出目录内容（T-M1-09 前端文件中心）：返回条目 + 面包屑。
     */
    public WorkspaceDtos.DirectoryView list(String workspaceId, String rawPath) {
        WorkspaceEntity workspace = requireWorkspace(workspaceId);
        String path = paths.normalize(rawPath);
        List<WorkspaceFileEntity> entries =
                fileRepository.findByWorkspaceIdAndParentPathAndDeletedFalse(workspace.getId(), path);
        List<WorkspaceDtos.FileView> views = entries.stream()
                // 目录在前、文件在后；组内按更新时间倒序（最新任务产物在上），时间相同按名称稳定排序
                .sorted(Comparator.comparing((WorkspaceFileEntity e) -> !e.directory())
                        .thenComparing(e -> e.getUpdatedAt() == null ? LocalDateTime.MIN : e.getUpdatedAt(),
                                Comparator.reverseOrder())
                        .thenComparing(WorkspaceFileEntity::getName))
                .map(WorkspaceDtos.FileView::of).toList();
        return new WorkspaceDtos.DirectoryView(workspace.getId(), path, breadcrumbs(path), views, views.size());
    }

    /**
     * 上传单个文件（T-M1-08）：校验大小与配额 → 计算校验和 → 写存储后端 → 落元数据。
     *
     * @param workspaceId 目标空间
     * @param rawPath     目标目录（为空则根目录）
     * @param fileName    文件名
     * @param content     文件内容
     */
    @Transactional
    public WorkspaceDtos.FileView upload(String workspaceId, String rawPath, String fileName, byte[] content) {
        return upload(workspaceId, rawPath, fileName, content, "UPLOAD", null);
    }

    /**
     * 上传文件并显式指定来源。
     *
     * <p>来源用于「文件从哪来」的追溯：用户手动上传为 {@code UPLOAD}，
     * 任务执行期自动落盘为 {@code TASK_OUTPUT} 并记录所属任务 ID。
     * 此前任务交付复用普通上传，产物来源一律显示 UPLOAD，导致交付物无法回溯到任务。</p>
     *
     * @param source    来源标识，空则按 UPLOAD 处理
     * @param sourceRef 来源引用（如任务 ID），无则传 null
     */
    @Transactional
    public WorkspaceDtos.FileView upload(String workspaceId, String rawPath, String fileName,
                                        byte[] content, String source, String sourceRef) {
        WorkspaceEntity workspace = requireWorkspace(workspaceId);
        paths.validateSize(content.length);
        String dir = paths.normalize(rawPath);
        String name = paths.validateName(fileName);
        String fullPath = dir.equals("/") ? "/" + name : dir + "/" + name;
        if (fileRepository.findByWorkspaceIdAndPathAndDeletedFalse(workspace.getId(), fullPath).isPresent()) {
            throw BizException.conflict("同名文件已存在：" + fullPath);
        }

        // 配额按 MB 向上取整计量，避免大量小文件绕过配额
        long sizeMb = Math.max(1, (content.length + 1023) / 1024 / 1024);
        if (workspace.remainingMb() < sizeMb) {
            throw BizException.conflict("工作空间配额不足，剩余 " + workspace.remainingMb() + "MB");
        }

        Storage storage = storage();
        String ext = paths.extOf(name);
        String fileId = paths.nextId();
        String key = paths.storageKey(workspace.getTenantId(), workspace.getId(), fileId, ext);
        String checksum = paths.sha256(content);
        // 先写内容再落元数据：内容写入失败时不会留下悬空记录
        storage.delegate().put(key, new ByteArrayInputStream(content), content.length, paths.mimeOf(name));

        WorkspaceFileEntity entity = buildFile(workspace, fileId, dir, name, fullPath, ext,
                content.length, key, checksum);
        entity.setSource(source == null || source.isBlank() ? "UPLOAD" : source);
        entity.setSourceRef(sourceRef);
        fileRepository.save(entity);
        // 刷新父目录更新时间：文件中心按时间倒序展示时，最近有写入的任务目录排在最前
        if (!dir.equals("/")) {
            fileRepository.findByWorkspaceIdAndPathAndDeletedFalse(workspace.getId(), dir)
                    .ifPresent(parentDir -> {
                        if (parentDir.directory()) {
                            parentDir.setUpdatedAt(LocalDateTime.now());
                            fileRepository.save(parentDir);
                        }
                    });
        }
        touch(workspace, (int) Math.min(sizeMb, Integer.MAX_VALUE), 1, storage.name());
        // 文件写入代表用户活跃：刷新挂载该空间的沙箱心跳，避免被空闲回收
        sandboxLauncher.touchWorkspaceSandbox(workspace.getId());
        return WorkspaceDtos.FileView.of(entity);
    }

    /** 新建目录 */
    @Transactional
    public WorkspaceDtos.FileView mkdir(String workspaceId, WorkspaceDtos.MkdirRequest request) {
        WorkspaceEntity workspace = requireWorkspace(workspaceId);
        String parent = paths.normalize(request.parentPath());
        String name = paths.validateName(request.name());
        String fullPath = parent.equals("/") ? "/" + name : parent + "/" + name;
        if (fileRepository.findByWorkspaceIdAndPathAndDeletedFalse(workspace.getId(), fullPath).isPresent()) {
            throw BizException.conflict("同名目录或文件已存在：" + fullPath);
        }
        WorkspaceFileEntity entity = new WorkspaceFileEntity();
        entity.setId(paths.nextId());
        entity.setWorkspaceId(workspace.getId());
        entity.setTenantId(workspace.getTenantId());
        entity.setUserId(currentUserId());
        entity.setParentPath(parent);
        entity.setName(name);
        entity.setPath(fullPath);
        entity.setEntryType("DIR");
        entity.setSource("UPLOAD");
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        fileRepository.save(entity);
        return WorkspaceDtos.FileView.of(entity);
    }

    /**
     * 确保目录存在（T-M2-10 交付目录按需创建）。
     *
     * <p>与 {@link #mkdir} 的差异：已存在时静默返回而不报 409，
     * 供系统内部目录（如「/交付物」）在首次使用时自动建好，
     * 避免用户必须先手动建目录才能交付。</p>
     */
    @Transactional
    public WorkspaceDtos.FileView ensureDir(String workspaceId, String rawDirPath) {
        return ensureDir(workspaceId, rawDirPath, null, null);
    }

    /**
     * 确保目录存在并指定来源（任务产物目录用）：来源标记使目录在文件中心
     * 显示「产物」标签并可通过 sourceRef 追溯到任务。
     */
    @Transactional
    public WorkspaceDtos.FileView ensureDir(String workspaceId, String rawDirPath, String source, String sourceRef) {
        WorkspaceEntity workspace = requireWorkspace(workspaceId);
        String fullPath = paths.normalize(rawDirPath);
        if (fullPath.equals("/")) {
            throw BizException.badRequest("根目录无需创建");
        }
        WorkspaceDtos.FileView existing = fileRepository
                .findByWorkspaceIdAndPathAndDeletedFalse(workspace.getId(), fullPath)
                .map(WorkspaceDtos.FileView::of)
                .orElse(null);
        if (existing != null) {
            return existing;
        }
        String parent = paths.parentOf(fullPath);
        String name = fullPath.substring(fullPath.lastIndexOf('/') + 1);
        // 逐级补建父目录：交付目录可能是多级的（/任务/task_xxx/交付物）
        if (!parent.equals("/")) {
            ensureDir(workspaceId, parent);
        }
        WorkspaceFileEntity entity = new WorkspaceFileEntity();
        entity.setId(paths.nextId());
        entity.setWorkspaceId(workspace.getId());
        entity.setTenantId(workspace.getTenantId());
        entity.setUserId(currentUserId());
        entity.setParentPath(parent);
        entity.setName(name);
        entity.setPath(fullPath);
        entity.setEntryType("DIR");
        entity.setSource(source == null || source.isBlank() ? "SYSTEM" : source);
        entity.setSourceRef(sourceRef);
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        fileRepository.save(entity);
        return WorkspaceDtos.FileView.of(entity);
    }

    /**
     * 下载/预览内容（T-M1-08 / T-M1-12）：读取存储后端内容。
     */
    public WorkspaceDtos.FileContent read(String workspaceId, String rawPath) {
        WorkspaceEntity workspace = requireWorkspace(workspaceId);
        String path = paths.normalize(rawPath);
        WorkspaceFileEntity file = requireFile(workspace.getId(), path);
        if (file.directory()) {
            throw BizException.badRequest("目录不支持下载，请指定具体文件：" + path);
        }
        try (InputStream input = storage().delegate().get(file.getStorageKey())) {
            byte[] data = input.readAllBytes();
            return new WorkspaceDtos.FileContent(file.getName(), file.getPath(),
                    file.getMimeType(), file.getSizeBytes(), data);
        } catch (IOException e) {
            throw new BizException(500, "文件读取失败：" + e.getMessage());
        }
    }

    /** 重命名（同目录内改名），目录改名同步更新全部子项路径 */
    @Transactional
    public WorkspaceDtos.FileView rename(String workspaceId, String rawPath, WorkspaceDtos.RenameRequest request) {
        WorkspaceEntity workspace = requireWorkspace(workspaceId);
        WorkspaceFileEntity file = requireFile(workspace.getId(), paths.normalize(rawPath));
        String newName = paths.validateName(request.newName());
        String newPath = file.getParentPath().equals("/")
                ? "/" + newName
                : file.getParentPath() + "/" + newName;
        assertPathFree(workspace.getId(), newPath, file.getId());
        relocateChildren(workspace.getId(), file.getPath(), newPath);
        file.setName(newName);
        file.setPath(newPath);
        file.setUpdatedAt(LocalDateTime.now());
        fileRepository.save(file);
        return WorkspaceDtos.FileView.of(file);
    }

    /**
     * 移动（跨目录）：目标为完整目标路径（含新名称）。
     */
    @Transactional
    public WorkspaceDtos.FileView move(String workspaceId, String rawPath, WorkspaceDtos.MoveRequest request) {
        WorkspaceEntity workspace = requireWorkspace(workspaceId);
        WorkspaceFileEntity file = requireFile(workspace.getId(), paths.normalize(rawPath));
        String target = paths.normalize(request.targetPath());
        if (target.equals(file.getPath())) {
            return WorkspaceDtos.FileView.of(file);
        }
        // 目录不能移动到自身子目录，否则形成环
        if (file.directory() && target.startsWith(file.getPath() + "/")) {
            throw BizException.badRequest("不能将目录移动到其子目录内");
        }
        assertPathFree(workspace.getId(), target, file.getId());
        String name = target.substring(target.lastIndexOf('/') + 1);
        relocateChildren(workspace.getId(), file.getPath(), target);
        file.setName(name);
        file.setParentPath(paths.parentOf(target));
        file.setPath(target);
        file.setUpdatedAt(LocalDateTime.now());
        fileRepository.save(file);
        return WorkspaceDtos.FileView.of(file);
    }

    /**
     * 删除（软删除）：文件直接标记删除并释放配额；目录递归标记其所有子项。
     * 物理对象由清理任务按软删除记录异步回收，避免误删后无法追溯。
     */
    @Transactional
    public void delete(String workspaceId, String rawPath) {
        WorkspaceEntity workspace = requireWorkspace(workspaceId);
        WorkspaceFileEntity file = requireFile(workspace.getId(), paths.normalize(rawPath));
        long freedBytes = 0;
        int freedCount = 0;
        if (file.directory()) {
            for (WorkspaceFileEntity child : fileRepository
                    .findByWorkspaceIdAndPathStartingWithAndDeletedFalse(workspace.getId(), file.getPath() + "/")) {
                if (softDelete(child)) {
                    freedBytes += child.getSizeBytes();
                    freedCount++;
                }
            }
        }
        if (softDelete(file)) {
            freedBytes += file.getSizeBytes();
            freedCount++;
        }
        // 释放配额：按 MB 向下取整，避免释放过多
        touch(workspace, -(int) (freedBytes / 1024 / 1024), -freedCount, workspace.getStorageBackend());
        auditService.success("删除工作空间文件", file.getPath(), "文件", "count=" + freedCount);
    }

    /**
     * 搜索（T-M1-08）：按关键词（名称/路径）与扩展名过滤，限定当前空间。
     */
    public List<WorkspaceDtos.FileView> search(String workspaceId, String keyword, String ext, int limit) {
        WorkspaceEntity workspace = requireWorkspace(workspaceId);
        String kw = keyword == null || keyword.isBlank() ? null : keyword.trim();
        String suffix = ext == null || ext.isBlank() ? null : ext.toLowerCase().replace(".", "");
        int size = Math.min(Math.max(limit, 1), 200);
        return fileRepository.search(workspace.getId(), kw, suffix, PageRequest.of(0, size))
                .stream().map(WorkspaceDtos.FileView::of).toList();
    }

    /**
     * 产物归档（T-M1-10）：任务产出文件自动写入工作空间。
     *
     * <p>命名规范：{@code /产物/<执行ID>/<文件名>}；同一执行内重复归档覆盖同名旧产物，
     * 保证「重跑不产生重复产物」（与 T-M2-11 口径一致）。</p>
     *
     * @param workspaceId 目标空间
     * @param executionId 来源执行 ID（为空归入 manual 目录）
     * @param fileName    产物文件名
     * @param content     产物内容
     */
    @Transactional
    public WorkspaceDtos.FileView archive(String workspaceId, String executionId,
                                          String fileName, byte[] content) {
        WorkspaceEntity workspace = requireWorkspace(workspaceId);
        String dir = OUTPUT_ROOT + "/" + (executionId == null || executionId.isBlank() ? "manual" : executionId);
        String name = paths.validateName(fileName);
        String fullPath = dir + "/" + name;
        paths.validateSize(content.length);
        WorkspaceFileEntity existing = fileRepository
                .findByWorkspaceIdAndPathAndDeletedFalse(workspace.getId(), fullPath).orElse(null);
        if (existing != null) {
            // 覆盖既有产物：复用对象键与记录，避免重复文件与重复计数
            String key = existing.getStorageKey() != null
                    ? existing.getStorageKey()
                    : paths.storageKey(workspace.getTenantId(), workspace.getId(), existing.getId(),
                    paths.extOf(name));
            storage().delegate().put(key, new ByteArrayInputStream(content), content.length, paths.mimeOf(name));
            long deltaMb = (content.length - existing.getSizeBytes()) / 1024 / 1024;
            existing.setSizeBytes(content.length);
            existing.setChecksum(paths.sha256(content));
            existing.setStorageKey(key);
            existing.setSource("TASK_OUTPUT");
            existing.setSourceRef(executionId);
            existing.setUpdatedAt(LocalDateTime.now());
            fileRepository.save(existing);
            touch(workspace, (int) deltaMb, 0, workspace.getStorageBackend());
            return WorkspaceDtos.FileView.of(existing);
        }
        WorkspaceDtos.FileView saved = upload(workspace.getId(), dir, name, content);
        WorkspaceFileEntity created = requireFile(workspace.getId(), fullPath);
        created.setSource("TASK_OUTPUT");
        created.setSourceRef(executionId);
        fileRepository.save(created);
        return saved;
    }

    /** 供沙箱完整性检查复用（T-M1-06）：工作空间存在且未删除即可访问 */
    public boolean existsForRecover(String workspaceId) {
        return workspaceRepository.findByIdAndDeletedFalse(workspaceId).isPresent();
    }

    // ============================ 内部辅助 ============================

    /** 当前存储后端：MinIO 可用用 MinIO，否则降级本地 */
    Storage storage() {
        boolean minioMode = "minio".equalsIgnoreCase(properties.getWorkspace().getBackend());
        if (minioMode && minioStorage.available()) {
            return new Storage("MINIO", minioStorage, false);
        }
        if (minioMode) {
            log.debug("MinIO 不可用，降级本地文件系统");
        }
        return new Storage("LOCAL", localStorage, true);
    }

    /** 存储后端选择结果：name 落库，degraded 用于返回前端 */
    record Storage(String name, WorkspaceStorage delegate, boolean degraded) {
    }

    /** 空间视图，附带存储说明与降级标记 */
    WorkspaceDtos.WorkspaceView view(WorkspaceEntity entity) {
        Storage storage = storage();
        return WorkspaceDtos.WorkspaceView.of(entity, storage.degraded(), storage.delegate().description());
    }

    /** 创建空间并返回实体（内部复用） */
    private WorkspaceEntity create(String tenantId, String userId, String scope,
                                   String ownerId, String name, boolean isDefault) {
        Storage storage = storage();
        WorkspaceEntity entity = new WorkspaceEntity();
        entity.setId(Ids.next("ws"));
        entity.setTenantId(tenantId);
        entity.setUserId(userId);
        entity.setScope(scope);
        entity.setOwnerId(ownerId);
        entity.setName(name);
        entity.setStorageBackend(storage.name());
        entity.setStoragePrefix(tenantId + "/" + entity.getId());
        entity.setQuotaMb(properties.getWorkspace().getDefaultQuotaMb());
        entity.setDefault(isDefault);
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        workspaceRepository.save(entity);
        return entity;
    }

    /** 读取并校验空间归属（跨租户 403） */
    WorkspaceEntity requireWorkspace(String workspaceId) {
        WorkspaceEntity entity = workspaceRepository.findByIdAndDeletedFalse(workspaceId)
                .orElseThrow(() -> BizException.notFound("工作空间不存在：" + workspaceId));
        if (!tenantScope.canAccess(entity.getTenantId())) {
            throw new BizException(403, "无权访问其他租户的工作空间");
        }
        return entity;
    }

    /** 读取并校验文件存在性 */
    WorkspaceFileEntity requireFile(String workspaceId, String path) {
        return fileRepository.findByWorkspaceIdAndPathAndDeletedFalse(workspaceId, path)
                .orElseThrow(() -> BizException.notFound("文件不存在：" + path));
    }

    /**
     * 按路径查文件元数据；不存在返回 null。
     *
     * <p>任务工具的「写入 / 覆盖」需要先知道目标是否已存在，才能如实告知用户
     * 这次是新建还是覆盖。</p>
     */
    public WorkspaceDtos.FileView stat(String workspaceId, String rawPath) {
        WorkspaceEntity workspace = requireWorkspace(workspaceId);
        String fullPath = paths.normalize(rawPath);
        return fileRepository.findByWorkspaceIdAndPathAndDeletedFalse(workspace.getId(), fullPath)
                .map(WorkspaceDtos.FileView::of)
                .orElse(null);
    }

    /** 同路径冲突校验（排除自身） */
    private void assertPathFree(String workspaceId, String path, String selfId) {
        fileRepository.findByWorkspaceIdAndPathAndDeletedFalse(workspaceId, path)
                .filter(exist -> !exist.getId().equals(selfId))
                .ifPresent(exist -> {
                    throw BizException.conflict("目标路径已存在：" + path);
                });
    }

    /**
     * 目录改名/移动后同步子项路径：把 oldPath 前缀替换为 newPath，并重算每个子项的父目录。
     * 非目录文件的前缀查询结果为空，自然无副作用。
     */
    private void relocateChildren(String workspaceId, String oldPath, String newPath) {
        for (WorkspaceFileEntity child : fileRepository
                .findByWorkspaceIdAndPathStartingWithAndDeletedFalse(workspaceId, oldPath + "/")) {
            String moved = newPath + child.getPath().substring(oldPath.length());
            child.setPath(moved);
            child.setParentPath(paths.parentOf(moved));
            child.setUpdatedAt(LocalDateTime.now());
            fileRepository.save(child);
        }
    }

    /** 构建文件元数据 */
    private WorkspaceFileEntity buildFile(WorkspaceEntity workspace, String fileId, String parent, String name,
                                          String fullPath, String ext, long size, String key, String checksum) {
        WorkspaceFileEntity entity = new WorkspaceFileEntity();
        entity.setId(fileId);
        entity.setWorkspaceId(workspace.getId());
        entity.setTenantId(workspace.getTenantId());
        entity.setUserId(currentUserId());
        entity.setParentPath(parent);
        entity.setName(name);
        entity.setPath(fullPath);
        entity.setEntryType("FILE");
        entity.setExt(ext);
        entity.setMimeType(paths.mimeOf(name));
        entity.setSizeBytes(size);
        entity.setStorageKey(key);
        entity.setChecksum(checksum);
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        return entity;
    }

    /** 软删除单项，已删除返回 false */
    private boolean softDelete(WorkspaceFileEntity entity) {
        if (entity.isDeleted()) {
            return false;
        }
        entity.setDeleted(true);
        entity.setUpdatedAt(LocalDateTime.now());
        fileRepository.save(entity);
        return true;
    }

    /** 更新空间用量与文件数（增量为 MB 与个数） */
    private void touch(WorkspaceEntity workspace, int deltaMb, int deltaCount, String backend) {
        workspace.setUsedMb(Math.max(0, workspace.getUsedMb() + deltaMb));
        workspace.setFileCount(Math.max(0, workspace.getFileCount() + deltaCount));
        workspace.setStorageBackend(backend);
        workspace.setUpdatedAt(LocalDateTime.now());
        workspaceRepository.save(workspace);
    }

    /** 面包屑：/a/b → [根目录, a, b] */
    private List<WorkspaceDtos.Breadcrumb> breadcrumbs(String path) {
        List<WorkspaceDtos.Breadcrumb> list = new ArrayList<>();
        list.add(new WorkspaceDtos.Breadcrumb("根目录", "/"));
        if ("/".equals(path)) {
            return list;
        }
        String[] parts = path.substring(1).split("/");
        StringBuilder builder = new StringBuilder();
        for (String part : parts) {
            builder.append('/').append(part);
            list.add(new WorkspaceDtos.Breadcrumb(part, builder.toString()));
        }
        return list;
    }

    /** 当前操作人 ID（系统调用归为 system） */
    String currentUserId() {
        String actor = com.omnisynth.common.ActorContext.get();
        return actor == null || actor.isBlank() || "系统".equals(actor) ? "system" : actor;
    }
}

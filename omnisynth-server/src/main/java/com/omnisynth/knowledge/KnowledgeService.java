package com.omnisynth.knowledge;

import com.omnisynth.audit.AuditService;
import com.omnisynth.auth.UserEntity;
import com.omnisynth.auth.UserRepository;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.common.TenantScope;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.knowledge.parse.ChunkStrategies;
import com.omnisynth.knowledge.parse.DocumentParserRegistry;
import com.omnisynth.knowledge.parse.ImageExtractor;
import com.omnisynth.knowledge.source.SourceAdapter;
import com.omnisynth.knowledge.source.SourceRegistry;
import com.omnisynth.knowledge.source.UrlFetcher;
import com.omnisynth.knowledge.vector.VectorStoreRouter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 知识库服务（P2-B / M17 全功能补齐）。
 *
 * <p>职责边界：</p>
 * <ul>
 *   <li>知识库生命周期：新建、列表、详情、更新、删除；</li>
 *   <li>文档入库：四种来源（本地上传 / 网页抓取 / 工作空间 / 第三方数据源）
 *       统一走「解析 → 切分 → 向量化 → 落库 → 写向量库」管线；</li>
 *   <li>检索编排：按可见性校验权限，混合关键词与向量两路召回，支持重排与权重调节；</li>
 *   <li>运维能力：切分预览、重建索引、存量向量迁移、统计看板与后端健康状态。</li>
 * </ul>
 *
 * <p>权限口径：公开 = 所有人；内部 = 登录用户；机密 = 负责人、管理员、审计员。
 * 检索审计默认只记录机密等级非「普通」的知识库（T-KB-10，可通过
 * {@code omnisynth.knowledge.retrieve-audit-mode} 调整为采样 / 全量 / 关闭），
 * 避免普通库检索产生大量噪音审计记录。</p>
 */
@Service
public class KnowledgeService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeService.class);
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /** 「疑似卡住」判定阈值（分钟）：处理中超过该时间无阶段进展即提示（T-KB-15） */
    @org.springframework.beans.factory.annotation.Value("${omnisynth.knowledge.stalled-minutes:20}")
    private int stalledMinutes;

    private final KnowledgeBaseRepository baseRepository;
    private final KnowledgeDocRepository docRepository;
    private final KnowledgeChunkRepository chunkRepository;
    private final UserRepository userRepository;
    private final AuditService auditService;
    private final OmniProperties properties;
    private final List<RetrievalEngine> engines;
    private final KnowledgeTextProcessor textProcessor;
    private final EmbeddingClient embeddingClient;
    private final KnowledgeReranker reranker;
    /** 持久化任务队列（T-KB-09）：解析/重建任务先落库再派发，重启可续跑 */
    private final KnowledgeTaskStore taskStore;
    /** 原始文件留存（T-KB-04）：支撑上传类文档失败重试 */
    private final KnowledgeFileStore fileStore;
    private final TenantScope tenantScope;
    /* ---- M17 新增依赖 ---- */
    private final DocumentParserRegistry parserRegistry;
    private final ChunkStrategies chunkStrategies;
    private final SourceRegistry sourceRegistry;
    private final UrlFetcher urlFetcher;
    private final VectorStoreRouter vectorStoreRouter;
    /** 细粒度权限裁决（T-M17-20）：集中管理可见性、机密等级与部门/角色白名单 */
    private final KnowledgePermissionService permissionService;
    /** 工作空间服务（T-M17-25 反向回写）：把知识库文档复制回工作空间 */
    private final com.omnisynth.workspace.WorkspaceService workspaceService;
    /** JSON 序列化（T-KB-05）：表格块随文档留存 */
    private final com.fasterxml.jackson.databind.ObjectMapper objectMapper;
    /** 治理能力（T-KB-06）：文件夹、标签与自定义元数据读取 */
    private final KnowledgeGovernanceService governanceService;
    /** 切片编辑服务（T-KB-07）：删除文档/知识库时清理切片版本历史 */
    private final KnowledgeChunkEditService chunkEditService;
    /** 配额与限流（T-KB-08）：上传前校验存储/文档配额，检索按租户日限流 */
    private final KnowledgeQuotaService quotaService;
    /** 文档抽图（T-KB-13）：PDF / Office / 直接上传图片统一抽取 */
    private final ImageExtractor imageExtractor;
    /** 图片留存（T-KB-13）：按内容哈希落盘，画廊与检索缩略图回读 */
    private final KnowledgeImageStore imageStore;
    /** 收藏与最近访问（T-KB-18） */
    private final KnowledgeFavoriteRepository favoriteRepository;
    private final KnowledgeRecentRepository recentRepository;
    /** 任务视图（T-KB-16）：上传任务面板列表与取消 */
    private final KnowledgeTaskRepository taskRepository;
    /** 解析阶段时间线（T-KB-15）：停止解析时收敛进行中阶段 */
    private final KnowledgeStageLog stageLog;

    public KnowledgeService(KnowledgeBaseRepository baseRepository,
                            KnowledgeDocRepository docRepository,
                            KnowledgeChunkRepository chunkRepository,
                            UserRepository userRepository,
                            AuditService auditService,
                            OmniProperties properties,
                            List<RetrievalEngine> engines,
                            KnowledgeTextProcessor textProcessor,
                            EmbeddingClient embeddingClient,
                            KnowledgeReranker reranker,
                            KnowledgeTaskStore taskStore,
                            KnowledgeFileStore fileStore,
                            TenantScope tenantScope,
                            DocumentParserRegistry parserRegistry,
                            ChunkStrategies chunkStrategies,
                            SourceRegistry sourceRegistry,
                            UrlFetcher urlFetcher,
                            VectorStoreRouter vectorStoreRouter,
                            KnowledgePermissionService permissionService,
                            com.omnisynth.workspace.WorkspaceService workspaceService,
                            com.fasterxml.jackson.databind.ObjectMapper objectMapper,
                            KnowledgeGovernanceService governanceService,
                            KnowledgeChunkEditService chunkEditService,
                            KnowledgeQuotaService quotaService,
                            ImageExtractor imageExtractor,
                            KnowledgeImageStore imageStore,
                            KnowledgeFavoriteRepository favoriteRepository,
                            KnowledgeRecentRepository recentRepository,
                            KnowledgeTaskRepository taskRepository,
                            KnowledgeStageLog stageLog) {
        this.baseRepository = baseRepository;
        this.docRepository = docRepository;
        this.chunkRepository = chunkRepository;
        this.userRepository = userRepository;
        this.auditService = auditService;
        this.properties = properties;
        this.engines = engines;
        this.textProcessor = textProcessor;
        this.embeddingClient = embeddingClient;
        this.reranker = reranker;
        this.taskStore = taskStore;
        this.fileStore = fileStore;
        this.tenantScope = tenantScope;
        this.parserRegistry = parserRegistry;
        this.chunkStrategies = chunkStrategies;
        this.sourceRegistry = sourceRegistry;
        this.urlFetcher = urlFetcher;
        this.vectorStoreRouter = vectorStoreRouter;
        this.permissionService = permissionService;
        this.workspaceService = workspaceService;
        this.objectMapper = objectMapper;
        this.governanceService = governanceService;
        this.chunkEditService = chunkEditService;
        this.quotaService = quotaService;
        this.imageExtractor = imageExtractor;
        this.imageStore = imageStore;
        this.favoriteRepository = favoriteRepository;
        this.recentRepository = recentRepository;
        this.taskRepository = taskRepository;
        this.stageLog = stageLog;
    }

    /* ============================================================
     * 知识库管理
     * ============================================================ */

    /** 知识库列表：按租户隔离，再按可见性过滤，机密库仅对授权角色展示 */
    @Transactional(readOnly = true)
    public List<KnowledgeDtos.KbView> list() {
        return list(null, null, null);
    }

    /**
     * 知识库列表（T-KB-18）：支持范围筛选、排序与当前用户收藏 / 最近访问标记。
     *
     * <p>不传参数时与历史行为一致（全部可见库、按更新时间倒序）。</p>
     *
     * @param scope 范围：all（默认）/ mine 我负责的 / favorite 我收藏的 / recent 我最近访问的
     * @param sort  排序字段：updatedAt（默认）/ createdAt / name；recent 范围默认按访问时间倒序
     * @param order 排序方向：desc（默认）/ asc
     */
    @Transactional(readOnly = true)
    public List<KnowledgeDtos.KbView> list(String scope, String sort, String order) {
        String actor = ActorContext.get();
        List<KnowledgeBaseEntity> visible = baseRepository.findAllByOrderByUpdatedAtDesc().stream()
                .filter(kb -> tenantScope.canAccess(kb.getTenantId()))
                .filter(kb -> canRead(kb, actor))
                .collect(Collectors.toCollection(ArrayList::new));
        Map<String, KnowledgeFavoriteEntity> favorites = favoriteRepository.findByUserId(actor).stream()
                .collect(Collectors.toMap(KnowledgeFavoriteEntity::getKbId, item -> item, (a, b) -> a));
        Map<String, KnowledgeRecentEntity> recents = recentRepository.findByUserId(actor).stream()
                .collect(Collectors.toMap(KnowledgeRecentEntity::getKbId, item -> item, (a, b) -> a));

        String sc = scope == null ? "" : scope.trim().toLowerCase(Locale.ROOT);
        if ("mine".equals(sc)) {
            visible.removeIf(kb -> !actor.equals(kb.getOwner()));
        } else if ("favorite".equals(sc)) {
            visible.removeIf(kb -> !favorites.containsKey(kb.getId()));
        } else if ("recent".equals(sc)) {
            visible.removeIf(kb -> !recents.containsKey(kb.getId()));
        }

        String sortKey = sort == null ? "" : sort.trim().toLowerCase(Locale.ROOT);
        boolean asc = "asc".equalsIgnoreCase(order == null ? "" : order.trim());
        Comparator<KnowledgeBaseEntity> comparator;
        if ("recent".equals(sc) && (sortKey.isEmpty() || "visitedat".equals(sortKey))) {
            comparator = Comparator.comparing(kb -> {
                KnowledgeRecentEntity rec = recents.get(kb.getId());
                return rec == null || rec.getVisitedAt() == null ? LocalDateTime.MIN : rec.getVisitedAt();
            });
        } else if ("name".equals(sortKey)) {
            java.text.Collator collator = java.text.Collator.getInstance(Locale.CHINA);
            comparator = Comparator.comparing(
                    kb -> kb.getName() == null ? "" : kb.getName(), collator);
        } else if ("createdat".equals(sortKey) || "created".equals(sortKey)) {
            comparator = Comparator.comparing(kb -> kb.getCreatedAt() == null
                    ? LocalDateTime.MIN : kb.getCreatedAt());
        } else {
            comparator = Comparator.comparing(kb -> kb.getUpdatedAt() == null
                    ? LocalDateTime.MIN : kb.getUpdatedAt());
        }
        if (!asc) {
            comparator = comparator.reversed();
        }
        visible.sort(comparator);
        return visible.stream().map(kb -> {
            KnowledgeRecentEntity rec = recents.get(kb.getId());
            return toView(kb, favorites.containsKey(kb.getId()),
                    rec == null ? null : fmt(rec.getVisitedAt()));
        }).toList();
    }

    /** 知识库详情 */
    @Transactional(readOnly = true)
    public KnowledgeDtos.KbView detail(String id) {
        KnowledgeBaseEntity kb = require(id);
        String actor = ActorContext.get();
        if (!canRead(kb, actor)) {
            throw new BizException(403, "无权访问该知识库");
        }
        boolean favorite = favoriteRepository.findByKbIdAndUserId(id, actor).isPresent();
        String visitedAt = recentRepository.findByKbIdAndUserId(id, actor)
                .map(rec -> fmt(rec.getVisitedAt())).orElse(null);
        return toView(kb, favorite, visitedAt);
    }

    /** 切换收藏（T-KB-18）：已收藏则取消，未收藏则收藏；仅影响当前用户 */
    @Transactional
    public Map<String, Object> toggleFavorite(String id) {
        KnowledgeBaseEntity kb = require(id);
        String actor = ActorContext.get();
        if (!canRead(kb, actor)) {
            throw new BizException(403, "无权访问该知识库");
        }
        KnowledgeFavoriteEntity existing = favoriteRepository.findByKbIdAndUserId(id, actor).orElse(null);
        boolean favorite;
        if (existing != null) {
            favoriteRepository.delete(existing);
            favorite = false;
        } else {
            KnowledgeFavoriteEntity entity = new KnowledgeFavoriteEntity();
            entity.setId(Ids.next("kfav"));
            entity.setKbId(id);
            entity.setUserId(actor);
            entity.setCreatedAt(LocalDateTime.now());
            favoriteRepository.save(entity);
            favorite = true;
        }
        return Map.of("kbId", id, "favorite", favorite);
    }

    /** 记录最近访问（T-KB-18）：打开文档管理 / 详情 / 检索测试时调用，重复访问刷新时间 */
    @Transactional
    public void visit(String id) {
        KnowledgeBaseEntity kb = require(id);
        String actor = ActorContext.get();
        if (!canRead(kb, actor)) {
            throw new BizException(403, "无权访问该知识库");
        }
        KnowledgeRecentEntity record = recentRepository.findByKbIdAndUserId(id, actor).orElse(null);
        if (record == null) {
            record = new KnowledgeRecentEntity();
            record.setId(Ids.next("krec"));
            record.setKbId(id);
            record.setUserId(actor);
        }
        record.setVisitedAt(LocalDateTime.now());
        recentRepository.save(record);
    }

    /** 新建知识库：负责人为当前操作人，部门取自用户档案 */
    @Transactional
    public KnowledgeDtos.KbView create(KnowledgeDtos.KbCreateRequest request) {
        String name = request.name().trim();
        if (baseRepository.existsByName(name)) {
            throw BizException.conflict("知识库名称已存在：" + name);
        }
        String actor = ActorContext.get();
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setId(Ids.next("kb"));
        kb.setName(name);
        kb.setDescription(defaultIfBlank(request.description(), "新建知识库，待上传文档"));
        kb.setOwner(actor);
        kb.setDepartment(defaultIfBlank(request.department(), departmentOf(actor)));
        kb.setVisibility(defaultIfBlank(request.visibility(), "内部"));
        kb.setRetrieval(defaultIfBlank(request.retrieval(), "混合检索"));
        kb.setEmbeddingModel(defaultIfBlank(request.embeddingModel(), "text-embedding-v3"));
        // 切分配置（T-M17-09）：未指定时取全局默认，保证入库参数始终明确
        kb.setChunkStrategy(chunkStrategies.normalize(defaultIfBlank(request.chunkStrategy(),
                properties.getKnowledge().getChunkStrategy())));
        kb.setChunkSize(request.chunkSize() != null && request.chunkSize() > 0
                ? request.chunkSize() : textProcessor.defaultChunkSize());
        kb.setChunkOverlap(request.chunkOverlap() != null && request.chunkOverlap() >= 0
                ? request.chunkOverlap() : textProcessor.defaultChunkOverlap());
        // 向量后端与密级（T-M17-11 / T-M17-23）
        kb.setVectorBackend(defaultIfBlank(request.vectorBackend(),
                properties.getKnowledge().getVectorBackend()));
        kb.setVectorCollection(vectorStoreRouter.collectionOf(kb));
        kb.setSecretLevel(defaultIfBlank(request.secretLevel(), "普通"));
        kb.setAllowedDepartments(trimToNull(request.allowedDepartments()));
        kb.setAllowedRoles(trimToNull(request.allowedRoles()));
        // 父子块（T-KB-14）：开启后入库额外生成父块，命中子块时回填完整上下文
        kb.setParentChild(Boolean.TRUE.equals(request.parentChild()));
        kb.setDocs(0);
        kb.setChunks(0);
        kb.setVectorized(false);
        kb.setBoundAgents(0);
        kb.setHitRate(0);
        kb.setStatus("启用");
        kb.setTenantId(tenantScope.currentTenantId());
        kb.setCreatedAt(LocalDateTime.now());
        kb.setUpdatedAt(LocalDateTime.now());
        baseRepository.save(kb);
        auditService.success("新建知识库", kb.getName(), "知识库",
                kb.getVisibility() + " · " + kb.getRetrieval());
        return toView(kb);
    }

    /**
     * 更新知识库配置（T-M17-23）。
     *
     * <p>只允许调整「影响后续解析与检索」的配置；切分参数变更不会自动重建
     * 存量切片，需显式调用重建索引，避免误操作导致大批量重算。</p>
     */
    @Transactional
    public KnowledgeDtos.KbView update(String id, KnowledgeDtos.KbUpdateRequest request) {
        KnowledgeBaseEntity kb = require(id);
        String actor = ActorContext.get();
        if (!canWrite(kb, actor)) {
            throw new BizException(403, "只能修改自己负责的知识库");
        }
        if (request.description() != null) {
            kb.setDescription(request.description().trim());
        }
        if (request.retrieval() != null && !request.retrieval().isBlank()) {
            kb.setRetrieval(request.retrieval().trim());
        }
        if (request.embeddingModel() != null && !request.embeddingModel().isBlank()) {
            kb.setEmbeddingModel(request.embeddingModel().trim());
        }
        if (request.chunkStrategy() != null && !request.chunkStrategy().isBlank()) {
            kb.setChunkStrategy(chunkStrategies.normalize(request.chunkStrategy()));
        }
        if (request.chunkSize() != null && request.chunkSize() > 0) {
            kb.setChunkSize(request.chunkSize());
        }
        if (request.chunkOverlap() != null && request.chunkOverlap() >= 0) {
            kb.setChunkOverlap(request.chunkOverlap());
        }
        if (request.vectorBackend() != null && !request.vectorBackend().isBlank()) {
            kb.setVectorBackend(request.vectorBackend().trim());
        }
        if (request.visibility() != null && !request.visibility().isBlank()) {
            kb.setVisibility(request.visibility().trim());
        }
        if (request.secretLevel() != null && !request.secretLevel().isBlank()) {
            kb.setSecretLevel(request.secretLevel().trim());
        }
        if (request.allowedDepartments() != null) {
            kb.setAllowedDepartments(trimToNull(request.allowedDepartments()));
        }
        if (request.allowedRoles() != null) {
            kb.setAllowedRoles(trimToNull(request.allowedRoles()));
        }
        // 父子块开关只影响后续入库：存量切片需重建索引才会生成父块
        if (request.parentChild() != null) {
            kb.setParentChild(request.parentChild());
        }
        if (request.status() != null && !request.status().isBlank()) {
            kb.setStatus(request.status().trim());
        }
        kb.setUpdatedAt(LocalDateTime.now());
        baseRepository.save(kb);
        auditService.success("更新知识库", kb.getName(), "知识库",
                "切分=" + kb.getChunkStrategy() + "/" + kb.getChunkSize()
                        + " · 检索=" + kb.getRetrieval());
        return toView(kb);
    }

    /**
     * 删除知识库：仅负责人或管理员可删除，文档与切片级联清理。
     *
     * <p>删除属于不可恢复动作，必须留痕；向量集合一并删除，
     * 避免外部向量库残留孤儿数据（T-M17-13）。</p>
     */
    @Transactional
    public void delete(String id) {
        KnowledgeBaseEntity kb = require(id);
        String actor = ActorContext.get();
        if (!actor.equals(kb.getOwner()) && !"admin".equals(roleOf(actor))) {
            throw new BizException(403, "只能删除自己负责的知识库");
        }
        int docs = kb.getDocs();
        int chunks = kb.getChunks();
        // T-KB-07：切片版本历史随切片一并清理
        chunkEditService.deleteVersions(chunkRepository.findByKbId(id).stream()
                .map(KnowledgeChunkEntity::getId).toList());
        chunkRepository.deleteByKbId(id);
        // T-KB-06：先清文件夹与文档标签关联（需要读取文档 ID，必须在删文档之前）
        governanceService.removeKbGovernance(id);
        docRepository.deleteByKbId(id);
        taskStore.deleteForKb(id);
        // T-KB-18：收藏与最近访问记录随知识库一并清理
        favoriteRepository.deleteByKbId(id);
        recentRepository.deleteByKbId(id);
        baseRepository.delete(kb);
        // 向量集合删除失败只记日志：MySQL 侧已删，残留集合可由迁移任务清理
        try {
            vectorStoreRouter.drop(kb);
        } catch (Exception e) {
            log.warn("删除向量集合失败，留待人工清理：kb={} 原因={}", id, e.getMessage());
        }
        auditService.success("删除知识库", kb.getName(), "知识库",
                "级联删除 " + docs + " 篇文档 / " + chunks + " 个切片");
    }

    /* ============================================================
     * 文档入库
     * ============================================================ */

    /** 文档列表 */
    @Transactional(readOnly = true)
    public List<KnowledgeDtos.DocView> listDocuments(String kbId) {
        return listDocuments(kbId, null, null);
    }

    /**
     * 文档列表（T-KB-06 支持按标签与文件夹筛选）。
     *
     * @param tagId    标签 ID，空表示不限
     * @param folderId 文件夹 ID；传 {@code root} 表示只看根目录文档，空表示不限
     */
    @Transactional(readOnly = true)
    public List<KnowledgeDtos.DocView> listDocuments(String kbId, String tagId, String folderId) {
        KnowledgeBaseEntity kb = require(kbId);
        if (!canRead(kb, ActorContext.get())) {
            throw new BizException(403, "无权访问该知识库");
        }
        List<KnowledgeDocEntity> docs = docRepository.findByKbIdOrderByUploadedAtDesc(kbId);
        String tag = trimToNull(tagId);
        if (tag != null) {
            Set<String> tagged = governanceService.docIdsByTag(tag);
            docs = docs.stream().filter(doc -> tagged.contains(doc.getId())).toList();
        }
        String folder = trimToNull(folderId);
        if (folder != null) {
            if ("root".equalsIgnoreCase(folder)) {
                docs = docs.stream()
                        .filter(doc -> doc.getFolderId() == null || doc.getFolderId().isBlank())
                        .toList();
            } else {
                docs = docs.stream().filter(doc -> folder.equals(doc.getFolderId())).toList();
            }
        }
        // 标签一次批量查询，避免列表页逐条回表
        Map<String, List<KnowledgeDtos.TagView>> tagsByDoc = governanceService.tagsByDoc(
                docs.stream().map(KnowledgeDocEntity::getId).toList());
        return docs.stream()
                .map(doc -> toDocView(doc, tagsByDoc.getOrDefault(doc.getId(), List.of())))
                .toList();
    }

    /** 解析任务视图（T-M17-02）：文档状态机对外映射，失败可重试 */
    @Transactional(readOnly = true)
    public List<KnowledgeDtos.ParseJobView> listParseJobs(String kbId) {
        KnowledgeBaseEntity kb = require(kbId);
        if (!canRead(kb, ActorContext.get())) {
            throw new BizException(403, "无权访问该知识库");
        }
        return docRepository.findByKbIdOrderByUploadedAtDesc(kbId).stream()
                .filter(doc -> !"已完成".equals(doc.getStatus()))
                .map(this::toParseJob)
                .toList();
    }

    /**
     * 单文档解析详情（T-KB-15）：任意状态均返回阶段时间线与派生状态，
     * 供解析详情弹窗展示「受理 → 解析 → 切分 → 向量化 → 完成」各阶段耗时。
     */
    @Transactional(readOnly = true)
    public KnowledgeDtos.ParseJobView parseJob(String kbId, String docId) {
        KnowledgeBaseEntity kb = require(kbId);
        if (!canRead(kb, ActorContext.get())) {
            throw new BizException(403, "无权访问该知识库");
        }
        KnowledgeDocEntity doc = docRepository.findById(docId)
                .filter(entity -> kbId.equals(entity.getKbId()))
                .orElseThrow(() -> BizException.notFound("文档不存在：" + docId));
        return toParseJob(doc);
    }

    /** 文档 → 解析任务视图：补齐时间线、排队中、「疑似卡住」与尝试次数（T-KB-15） */
    private KnowledgeDtos.ParseJobView toParseJob(KnowledgeDocEntity doc) {
        KnowledgeTaskEntity task = latestTaskOf(doc.getId());
        int attempts = task == null ? 0 : task.getAttempts();
        int maxAttempts = task == null ? 0 : task.getMaxAttempts();
        return new KnowledgeDtos.ParseJobView(
                doc.getId(), doc.getKbId(), doc.getFileName(), doc.getStatus(),
                stageOf(doc), doc.getProgress(), doc.getParseCostMs(),
                doc.getErrorMessage(), "失败".equals(doc.getStatus()),
                fmt(doc.getParsedAt() == null ? doc.getUploadedAt() : doc.getParsedAt()),
                stageLog.entriesOf(doc), "待处理".equals(doc.getStatus()), isStalled(doc),
                attempts, maxAttempts);
    }

    /** 某文档最近一次解析任务：用于展示尝试次数 */
    private KnowledgeTaskEntity latestTaskOf(String docId) {
        KnowledgeTaskEntity latest = null;
        for (KnowledgeTaskEntity task : taskRepository.findByDocId(docId)) {
            if (latest == null || (task.getCreatedAt() != null
                    && (latest.getCreatedAt() == null || task.getCreatedAt().isAfter(latest.getCreatedAt())))) {
                latest = task;
            }
        }
        return latest;
    }

    /** 最近一次阶段活动时间：阶段打点优先，其次解析时间与上传时间 */
    private LocalDateTime lastActivityOf(KnowledgeDocEntity doc) {
        return doc.getLastStageAt() != null ? doc.getLastStageAt()
                : (doc.getParsedAt() != null ? doc.getParsedAt() : doc.getUploadedAt());
    }

    /** 疑似卡住：处理中且超过阈值分钟没有任何阶段进展 */
    private boolean isStalled(KnowledgeDocEntity doc) {
        LocalDateTime last = lastActivityOf(doc);
        return "处理中".equals(doc.getStatus()) && last != null
                && last.isBefore(LocalDateTime.now().minusMinutes(stalledMinutes));
    }

    /** 距最近一次阶段活动的分钟数：文档行提示「已 X 分钟无进展」 */
    private long stalledMinutesOf(KnowledgeDocEntity doc) {
        LocalDateTime last = lastActivityOf(doc);
        if (last == null) {
            return 0;
        }
        return Math.max(0, Duration.between(last, LocalDateTime.now()).toMinutes());
    }

    /** 当前停留阶段：优先进行中的阶段，其次最后一个已记录阶段，无时间线回退状态推导 */
    private String currentStageOf(KnowledgeDocEntity doc) {
        List<KnowledgeDtos.StageEntry> entries = stageLog.entriesOf(doc);
        if (entries != null && !entries.isEmpty()) {
            for (int i = entries.size() - 1; i >= 0; i--) {
                if (KnowledgeStageLog.STATUS_RUNNING.equals(entries.get(i).status())) {
                    return entries.get(i).stage();
                }
            }
            return entries.get(entries.size() - 1).stage();
        }
        return stageOf(doc);
    }

    /**
     * 停止解析（T-KB-15）。
     *
     * <p>终止未完成的解析任务并置文档为「失败」可重试；不删除既有切片，
     * 重建索引中途停止时旧切片仍然可检索。处理中的任务由 Worker 在阶段检查点收敛为「已取消」。</p>
     */
    @Transactional
    public KnowledgeDtos.ParseJobView stopParse(String kbId, String docId) {
        KnowledgeBaseEntity kb = require(kbId);
        if (!canWrite(kb, ActorContext.get())) {
            throw new BizException(403, "无权停止该知识库的解析任务");
        }
        KnowledgeDocEntity doc = docRepository.findById(docId)
                .filter(entity -> kbId.equals(entity.getKbId()))
                .orElseThrow(() -> BizException.notFound("文档不存在：" + docId));
        if (!"待处理".equals(doc.getStatus()) && !"处理中".equals(doc.getStatus())) {
            throw BizException.badRequest("当前状态无需停止解析：" + doc.getStatus());
        }
        taskStore.cancelForDoc(docId);
        doc.setStatus("失败");
        doc.setProgress(100);
        doc.setErrorMessage("已手动停止解析，可重试");
        doc.setParsedAt(LocalDateTime.now());
        docRepository.save(doc);
        stageLog.stop(docId, "用户手动停止解析");
        auditService.success("停止解析文档", kb.getName(), "知识库", doc.getFileName());
        return toParseJob(docRepository.findById(docId).orElse(doc));
    }

    /**
     * 上传任务列表（T-KB-16）：支持按知识库过滤；不传时返回当前用户可见库的最近任务（最多 100 条）。
     *
     * <p>上传任务面板据此恢复未完成任务，并按 docId 关联文档当前状态展示解析进展。</p>
     */
    @Transactional(readOnly = true)
    public List<KnowledgeDtos.TaskView> listTasks(String kbId) {
        String actor = ActorContext.get();
        List<KnowledgeTaskEntity> tasks;
        if (kbId != null && !kbId.isBlank()) {
            KnowledgeBaseEntity kb = require(kbId);
            if (!canRead(kb, actor)) {
                throw new BizException(403, "无权访问该知识库");
            }
            tasks = taskRepository.findByKbIdOrderByCreatedAtDesc(kbId);
        } else {
            List<String> kbIds = baseRepository.findAllByOrderByUpdatedAtDesc().stream()
                    .filter(kb -> tenantScope.canAccess(kb.getTenantId()))
                    .filter(kb -> canRead(kb, actor))
                    .map(KnowledgeBaseEntity::getId)
                    .toList();
            tasks = kbIds.isEmpty() ? List.of()
                    : taskRepository.findByKbIdInOrderByCreatedAtDesc(kbIds);
        }
        if (tasks.size() > 100) {
            tasks = tasks.subList(0, 100);
        }
        Map<String, String> kbNames = new LinkedHashMap<>();
        List<String> taskKbIds = tasks.stream().map(KnowledgeTaskEntity::getKbId)
                .filter(id -> id != null && !id.isBlank()).distinct().toList();
        if (!taskKbIds.isEmpty()) {
            for (KnowledgeBaseEntity kb : baseRepository.findAllById(taskKbIds)) {
                kbNames.put(kb.getId(), kb.getName());
            }
        }
        Map<String, KnowledgeDocEntity> docs = new LinkedHashMap<>();
        List<String> docIds = tasks.stream().map(KnowledgeTaskEntity::getDocId)
                .filter(id -> id != null && !id.isBlank()).distinct().toList();
        if (!docIds.isEmpty()) {
            for (KnowledgeDocEntity doc : docRepository.findAllById(docIds)) {
                docs.put(doc.getId(), doc);
            }
        }
        return tasks.stream().map(task -> toTaskView(task,
                kbNames.getOrDefault(task.getKbId(), "—"),
                task.getDocId() == null ? null : docs.get(task.getDocId()))).toList();
    }

    /**
     * 取消任务（T-KB-16）。
     *
     * <p>待执行任务直接置「已取消」并同步把文档置为失败可重试；
     * 处理中任务只置取消标记，由 Worker 在阶段检查点收敛为「已取消」。</p>
     */
    @Transactional
    public KnowledgeDtos.TaskView cancelTask(String taskId) {
        KnowledgeTaskEntity task = taskRepository.findById(taskId)
                .orElseThrow(() -> BizException.notFound("任务不存在：" + taskId));
        KnowledgeBaseEntity kb = require(task.getKbId());
        if (!canWrite(kb, ActorContext.get())) {
            throw new BizException(403, "无权取消该任务");
        }
        boolean changed = taskStore.requestCancel(taskId);
        KnowledgeTaskEntity latest = taskRepository.findById(taskId).orElse(task);
        KnowledgeDocEntity doc = latest.getDocId() == null ? null
                : docRepository.findById(latest.getDocId()).orElse(null);
        if (changed && KnowledgeTaskStore.STATUS_CANCELLED.equals(latest.getStatus())
                && doc != null && ("待处理".equals(doc.getStatus()) || "处理中".equals(doc.getStatus()))) {
            doc.setStatus("失败");
            doc.setProgress(100);
            doc.setErrorMessage("解析任务已取消，可重试");
            doc.setParsedAt(LocalDateTime.now());
            docRepository.save(doc);
            stageLog.stop(doc.getId(), "用户取消任务");
            doc = docRepository.findById(doc.getId()).orElse(doc);
        }
        return toTaskView(latest, kb.getName(), doc);
    }

    /** 任务实体 → 任务视图（T-KB-16）：补齐知识库名、文档名与文档当前状态 */
    private KnowledgeDtos.TaskView toTaskView(KnowledgeTaskEntity task, String kbName,
                                              KnowledgeDocEntity doc) {
        return new KnowledgeDtos.TaskView(
                task.getId(), task.getKbId(), kbName, task.getDocId(),
                doc == null ? "（文档已删除）" : doc.getFileName(),
                task.getType(), task.getStatus(), task.getAttempts(), task.getMaxAttempts(),
                fmt(task.getNextRunAt()), task.getLastError(),
                Boolean.TRUE.equals(task.getCancelRequested()), fmt(task.getCancelledAt()),
                fmt(task.getCreatedAt()), fmt(task.getUpdatedAt()),
                doc == null ? null : doc.getStatus(), doc == null ? 0 : doc.getProgress());
    }

    /**
     * 上传文本内容（兼容一期接口）。
     *
     * <p>content 支持 {@code base64:} 前缀传入二进制，由解析管线按扩展名路由。
     * 解析在接口内完成（保证同步报错），切分与向量化交后台线程执行。</p>
     */
    @Transactional
    public KnowledgeDtos.DocView uploadDocument(String kbId, KnowledgeDtos.DocUploadRequest request) {
        KnowledgeBaseEntity kb = require(kbId);
        String actor = ActorContext.get();
        if (!canWrite(kb, actor)) {
            throw new BizException(403, "无权向该知识库上传文档");
        }
        String fileName = defaultIfBlank(request.fileName(), "未命名文档.txt").trim();
        String fileType = parserRegistry.fileTypeOf(fileName, request.fileType());
        String raw = request.content();
        byte[] binary = raw.startsWith("base64:")
                ? java.util.Base64.getMimeDecoder().decode(raw.substring(7))
                : raw.getBytes(StandardCharsets.UTF_8);
        // T-KB-08：上传前校验存储/文档数量配额，超限直接拒绝
        quotaService.checkUpload(kb, binary.length);
        long parseStart = System.currentTimeMillis();
        KnowledgeDtos.ParsedContent parsed = parserRegistry.parse(fileName, fileType, binary);
        long parseCostMs = System.currentTimeMillis() - parseStart;
        // T-KB-13：抽取文档图片（PDF / DOCX / PPTX / 直接上传图片），失败不影响文本入库
        List<ImageExtractor.ExtractedImage> images =
                imageExtractor.extract(fileName, fileType, binary);
        return ingestParsed(kb, fileName, fileType, binary.length, parsed, "upload",
                fileName, null, request.chunkStrategy(), request.chunkSize(), request.chunkOverlap(),
                images, parseCostMs);
    }

    /**
     * 上传文件（T-M17-02 / T-M17-04 / T-M17-05）。
     *
     * <p>支持 PDF / DOC / DOCX / XLSX / PPTX / HTML 与各类文本格式，按扩展名路由解析器；
     * 解析失败（如加密 PDF、无文本层扫描件且未配 OCR）直接返回可读原因，
     * 不落「处理中」脏记录。</p>
     */
    @Transactional
    public KnowledgeDtos.DocView uploadFile(String kbId, KnowledgeDtos.DocFileUploadRequest request) {
        KnowledgeBaseEntity kb = require(kbId);
        if (!canWrite(kb, ActorContext.get())) {
            throw new BizException(403, "无权向该知识库上传文档");
        }
        if (request.content() == null || request.content().length == 0) {
            throw BizException.badRequest("文件内容不能为空");
        }
        String fileName = defaultIfBlank(request.fileName(), "未命名文档.txt").trim();
        String fileType = parserRegistry.fileTypeOf(fileName, request.fileType());
        if (!parserRegistry.supports(fileType)) {
            throw BizException.badRequest("暂不支持该文件类型：." + fileType
                    + "（支持 " + String.join(" / ", parserRegistry.supportedTypes()) + "）");
        }
        // T-KB-08：解析前先校验配额，超限直接拒绝，避免白做解析与落盘
        quotaService.checkUpload(kb, request.content().length);
        long parseStart = System.currentTimeMillis();
        KnowledgeDtos.ParsedContent parsed =
                parserRegistry.parse(fileName, fileType, request.content());
        long parseCostMs = System.currentTimeMillis() - parseStart;
        // T-KB-04：留存原始文件，使上传类文档失败后可重试
        String contentHash = fileStore.hashOf(request.content());
        String sourcePath = fileStore.save(kbId, fileName, request.content(), contentHash);
        // T-KB-13：含图文档同步抽图落盘，异步任务再逐张生成描述与 OCR
        List<ImageExtractor.ExtractedImage> images =
                imageExtractor.extract(fileName, fileType, request.content());
        KnowledgeDtos.DocView view = ingestParsed(kb, fileName, fileType, request.content().length, parsed,
                "upload", fileName, null, request.chunkStrategy(), request.chunkSize(),
                request.chunkOverlap(), images, parseCostMs);
        if (sourcePath != null) {
            docRepository.findById(view.id()).ifPresent(doc -> {
                doc.setSourcePath(sourcePath);
                doc.setContentHash(contentHash);
                docRepository.save(doc);
            });
        }
        return view;
    }

    /**
     * 网页抓取入库（T-M17-06）。
     *
     * <p>抓取与解析在接口内同步完成：网页可能不可达或返回登录页，
     * 立即反馈比异步「处理中→失败」体验更好。</p>
     */
    @Transactional
    public KnowledgeDtos.DocView uploadUrl(String kbId, KnowledgeDtos.UrlIngestRequest request) {
        KnowledgeBaseEntity kb = require(kbId);
        if (!canWrite(kb, ActorContext.get())) {
            throw new BizException(403, "无权向该知识库上传文档");
        }
        long parseStart = System.currentTimeMillis();
        KnowledgeDtos.ParsedContent parsed =
                urlFetcher.fetch(request.url(), request.title(), request.maxChars());
        long parseCostMs = System.currentTimeMillis() - parseStart;
        String title = defaultIfBlank(parsed.title(),
                defaultIfBlank(request.title(), request.url()));
        String fileName = truncateName(title) + ".html";
        return ingestParsed(kb, fileName, "html", parsed.text().length(), parsed, "url",
                request.url(), null, request.chunkStrategy(), null, null, parseCostMs);
    }

    /**
     * 工作空间文件接入（T-M17-07 / T-M17-25）。
     *
     * <p>与本地文件走同一条解析管线：从工作空间读取原始字节，
     * 再按扩展名路由解析器，因此 PDF / Office 同样支持。</p>
     */
    @Transactional
    public KnowledgeDtos.DocView uploadWorkspace(String kbId,
                                                 KnowledgeDtos.WorkspaceIngestRequest request) {
        KnowledgeBaseEntity kb = require(kbId);
        if (!canWrite(kb, ActorContext.get())) {
            throw new BizException(403, "无权向该知识库上传文档");
        }
        SourceAdapter adapter = sourceRegistry.require("workspace");
        long parseStart = System.currentTimeMillis();
        KnowledgeDtos.ParsedContent parsed = adapter.fetch(request.path(),
                Map.of("path", request.path()));
        long parseCostMs = System.currentTimeMillis() - parseStart;
        String fileName = parsed.title() == null || parsed.title().isBlank()
                ? fileNameOf(request.path()) : nameWithExt(parsed.title(), extOf(request.path()));
        String fileType = parserRegistry.fileTypeOf(fileName, null);
        return ingestParsed(kb, fileName, fileType, parsed.text().length(), parsed, "workspace",
                request.path(), "workspace", request.chunkStrategy(),
                request.chunkSize(), request.chunkOverlap(), parseCostMs);
    }

    /**
     * 知识库文档回写工作空间（T-M17-25 反向链路）。
     *
     * <p>补的是「工作空间 → 知识库」只有单向的问题：入库后的资料往往要在任务里再被
     * 引用、加工或交付，因此需要能一键复制回工作空间。</p>
     *
     * <p>原文来源：知识库只保留切片，不保留原始二进制，因此回写内容是
     * 「按 seq 拼接的切片正文」，并在文件头写明来源库与文档，便于阅读时判断出处。
     * 文件统一用 {@code .txt}，避免扩展名与内容不符导致下游解析器误判。</p>
     *
     * <p>逐条独立处理：单个文档失败不影响其余文档，结果按文档逐条回执。</p>
     */
    @Transactional
    public KnowledgeDtos.ExportToWorkspaceResponse exportToWorkspace(
            String kbId, KnowledgeDtos.ExportToWorkspaceRequest request) {
        KnowledgeBaseEntity kb = require(kbId);
        permissionService.requireRead(kb, ActorContext.get());
        String workspaceId = request.workspaceId() == null || request.workspaceId().isBlank()
                ? workspaceService.ensureDefaultWorkspace().id()
                : request.workspaceId();
        String dirPath = request.dirPath() == null || request.dirPath().isBlank()
                ? "/知识库回写" : request.dirPath().trim();
        boolean overwrite = Boolean.TRUE.equals(request.overwrite());

        List<KnowledgeDocEntity> docs = (request.docIds() == null || request.docIds().isEmpty())
                ? docRepository.findByKbIdOrderByUploadedAtDesc(kbId)
                : request.docIds().stream()
                .map(id -> docRepository.findById(id)
                        .filter(doc -> kbId.equals(doc.getKbId()))
                        .orElseThrow(() -> BizException.notFound("文档不属于该知识库：" + id)))
                .toList();

        workspaceService.ensureDir(workspaceId, dirPath, "KNOWLEDGE", kbId);

        List<KnowledgeDtos.ExportItem> items = new ArrayList<>();
        int exported = 0;
        int skipped = 0;
        int failed = 0;
        for (KnowledgeDocEntity doc : docs) {
            try {
                String body = renderDocumentText(kb, doc);
                if (body.isBlank()) {
                    items.add(new KnowledgeDtos.ExportItem(doc.getId(), doc.getFileName(), null,
                            "skipped", "文档没有可回写的切片内容"));
                    skipped++;
                    continue;
                }
                String fileName = exportFileName(doc);
                try {
                    workspacesUpload(workspaceId, dirPath, fileName, body, kbId, overwrite);
                    items.add(new KnowledgeDtos.ExportItem(doc.getId(), fileName, joinPath(dirPath, fileName),
                            "exported", null));
                    exported++;
                } catch (BizException e) {
                    // 同名冲突且未开启覆盖：按「跳过」处理，不算失败
                    boolean conflict = e.getCode() == 409;
                    items.add(new KnowledgeDtos.ExportItem(doc.getId(), fileName, joinPath(dirPath, fileName),
                            conflict ? "skipped" : "failed", e.getMessage()));
                    if (conflict) {
                        skipped++;
                    } else {
                        failed++;
                    }
                }
            } catch (Exception e) {
                log.warn("知识库文档回写失败：kb={} doc={} 原因={}", kbId, doc.getId(), e.getMessage());
                items.add(new KnowledgeDtos.ExportItem(doc.getId(), doc.getFileName(), null,
                        "failed", e.getMessage()));
                failed++;
            }
        }
        auditService.success("知识库回写", "回写工作空间", "知识库",
                kb.getName() + " · 成功 " + exported + " / 跳过 " + skipped + " / 失败 " + failed);
        return new KnowledgeDtos.ExportToWorkspaceResponse(workspaceId, dirPath, exported, skipped, failed, items);
    }

    /** 覆盖模式下先删同名文件再写入；非覆盖模式交给上传接口按 409 处理 */
    private void workspacesUpload(String workspaceId, String dirPath, String fileName,
                                  String body, String kbId, boolean overwrite) {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        if (overwrite) {
            String fullPath = joinPath(dirPath, fileName);
            try {
                workspaceService.stat(workspaceId, fullPath);
                workspaceService.delete(workspaceId, fullPath);
            } catch (BizException e) {
                // 不存在则直接写入，无需处理
            }
        }
        workspaceService.upload(workspaceId, dirPath, fileName, bytes, "KNOWLEDGE", kbId);
    }

    /**
     * 把切片按 seq 还原为整篇文本，并加一段来源说明头。
     * 切片是滑动窗口的产物，相邻切片可能重叠，这里按原样拼接——保真优先于去重，
     * 去重会破坏句子边界，反而让回写文件不可读。
     */
    private String renderDocumentText(KnowledgeBaseEntity kb, KnowledgeDocEntity doc) {
        List<KnowledgeChunkEntity> chunks = chunkRepository.findByDocIdOrderBySeqAsc(doc.getId());
        if (chunks.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(chunks.size() * 512);
        sb.append("【知识库回写】\n")
                .append("知识库：").append(kb.getName()).append('\n')
                .append("原文档：").append(doc.getFileName()).append('\n')
                .append("文档ID：").append(doc.getId()).append('\n')
                .append("切片数：").append(chunks.size()).append("\n\n");
        for (KnowledgeChunkEntity chunk : chunks) {
            String content = chunk.getContent();
            if (content == null || content.isBlank()) {
                continue;
            }
            sb.append(content.strip());
            if (!content.endsWith("\n")) {
                sb.append('\n');
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    /** 回写文件名：文件名去掉扩展名后补 .txt，并做路径非法字符替换 */
    private String exportFileName(KnowledgeDocEntity doc) {
        String name = doc.getFileName() == null || doc.getFileName().isBlank()
                ? "doc-" + doc.getId() : doc.getFileName();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        base = base.replaceAll("[\\\\/:*?\"<>|\\r\\n]", "_").trim();
        if (base.isEmpty()) {
            base = "doc-" + doc.getId();
        }
        return base + ".txt";
    }

    private static String joinPath(String dirPath, String fileName) {
        String dir = dirPath == null || dirPath.isBlank() ? "/" : dirPath.trim();
        if (!dir.startsWith("/")) {
            dir = "/" + dir;
        }
        while (dir.endsWith("/") && dir.length() > 1) {
            dir = dir.substring(0, dir.length() - 1);
        }
        return dir.equals("/") ? "/" + fileName : dir + "/" + fileName;
    }

    /**
     * 第三方数据源接入（T-M17-08）。
     *
     * <p>适配器一次性拉取单条目正文；批量同步由定时任务或前端逐条调用，
     * 避免单次请求耗时过长。</p>
     */
    @Transactional
    public KnowledgeDtos.DocView uploadDatasource(String kbId,
                                                  KnowledgeDtos.DatasourceIngestRequest request) {
        // 支持在请求体中携带 kbId（前端统一入口），两者都为空时报错
        String targetKbId = defaultIfBlank(kbId, request.kbId());
        if (targetKbId == null || targetKbId.isBlank()) {
            throw BizException.badRequest("请指定目标知识库");
        }
        KnowledgeBaseEntity kb = require(targetKbId);
        if (!canWrite(kb, ActorContext.get())) {
            throw new BizException(403, "无权向该知识库上传文档");
        }
        SourceAdapter adapter = sourceRegistry.require(request.sourceCode());
        if (!adapter.available()) {
            throw BizException.badRequest("数据源 " + adapter.name() + " 尚未配置凭证，请联系管理员");
        }
        Map<String, String> params = request.params() == null ? Map.of() : request.params();
        String itemId = defaultIfBlank(params.get("itemId"), params.get("path"));
        if (itemId == null || itemId.isBlank()) {
            throw BizException.badRequest("请指定要接入的数据源条目");
        }
        long parseStart = System.currentTimeMillis();
        KnowledgeDtos.ParsedContent parsed = adapter.fetch(itemId, params);
        long parseCostMs = System.currentTimeMillis() - parseStart;
        String title = defaultIfBlank(parsed.title(),
                defaultIfBlank(params.get("title"), fileNameOf(itemId)));
        String fileName = nameWithExt(title, defaultIfBlank(params.get("ext"), extOf(itemId)));
        return ingestParsed(kb, fileName, parserRegistry.fileTypeOf(fileName, null),
                parsed.text().length(), parsed, "datasource", itemId,
                request.sourceCode(), request.chunkStrategy(), null, null, parseCostMs);
    }

    /**
     * 入库公共管线：落文档记录 → 提交后台任务。
     *
     * <p>四种来源共用本方法，保证「解析口径、状态机、统计回写」完全一致。
     * 任务是异步的，接口立即返回「待处理」视图，前端轮询进度即可。</p>
     */
    private KnowledgeDtos.DocView ingestParsed(KnowledgeBaseEntity kb, String fileName, String fileType,
                                              long sizeBytes, KnowledgeDtos.ParsedContent parsed,
                                              String sourceType, String sourceUri, String sourceCode,
                                              String strategy, Integer chunkSize, Integer chunkOverlap,
                                              long parseCostMs) {
        return ingestParsed(kb, fileName, fileType, sizeBytes, parsed, sourceType, sourceUri,
                sourceCode, strategy, chunkSize, chunkOverlap, List.of(), parseCostMs);
    }

    /**
     * 入库落记录（T-KB-13 支持含图文档）。
     *
     * <p>纯图片或扫描件可能没有文本层：只要抽到了图片，也允许入库，
     * 正文交由图片描述与 OCR 文本承担；两者都没有时才按「解析失败」返回。</p>
     */
    private KnowledgeDtos.DocView ingestParsed(KnowledgeBaseEntity kb, String fileName, String fileType,
                                              long sizeBytes, KnowledgeDtos.ParsedContent parsed,
                                              String sourceType, String sourceUri, String sourceCode,
                                              String strategy, Integer chunkSize, Integer chunkOverlap,
                                              List<ImageExtractor.ExtractedImage> images,
                                              long parseCostMs) {
        boolean hasImages = images != null && !images.isEmpty();
        if (!hasImages && (parsed == null || parsed.text() == null || parsed.text().isBlank())) {
            throw new BizException(422, "未能解析出有效正文，请确认文件不是空白或加密文档");
        }
        // T-KB-08：所有来源统一在此兜底校验配额（网页/工作空间/数据源等）
        quotaService.checkUpload(kb, sizeBytes);
        String content = parsed == null || parsed.text() == null
                ? "" : textProcessor.normalize(parsed.text());
        if (content.isBlank() && !hasImages) {
            throw new BizException(422, "未能解析出有效正文，请确认文件不是空白或加密文档");
        }
        KnowledgeDocEntity doc = new KnowledgeDocEntity();
        doc.setId(Ids.next("doc"));
        doc.setKbId(kb.getId());
        doc.setFileName(fileName);
        doc.setFileType(fileType);
        doc.setSizeBytes(sizeBytes);
        // 切分与向量化在后台完成，接口先返回「待处理」（T-M17-02 状态机起点）
        doc.setStatus("待处理");
        doc.setProgress(0);
        doc.setChunks(0);
        doc.setVersionNo(1);
        doc.setSourceType(sourceType);
        doc.setSourceUri(truncate(sourceUri, 480));
        doc.setSourceCode(sourceCode);
        doc.setChunkStrategy(strategy == null || strategy.isBlank()
                ? null : chunkStrategies.normalize(strategy));
        doc.setChunkSize(chunkSize == null || chunkSize <= 0 ? 0 : chunkSize);
        doc.setChunkOverlap(chunkOverlap == null || chunkOverlap < 0 ? 0 : chunkOverlap);
        // 表格块随文档留存（T-KB-05）：异步切分时表格策略据此生效
        doc.setTablesJson(tablesJsonOf(parsed == null ? null : parsed.tables()));
        // 抽图清单（T-KB-13）：图片按内容哈希落盘，异步入库时逐张生成描述与 OCR
        doc.setImagesJson(imagesJsonOf(kb.getId(), images));
        doc.setUploadedAt(LocalDateTime.now());
        docRepository.save(doc);
        // T-KB-15：记录受理与解析阶段，后续切分 / 向量化 / 完成由 Worker 打点
        stageLog.reset(doc.getId(), List.of());
        stageLog.append(doc.getId(), KnowledgeStageLog.STAGE_ACCEPT, 0, "文档已受理");
        stageLog.append(doc.getId(), KnowledgeStageLog.STAGE_PARSE, parseCostMs,
                "解析完成，正文 " + content.length() + " 字"
                        + (hasImages ? "，抽图 " + images.size() + " 张" : ""));

        // 文档数即时 +1，切片数由后台任务完成后重算回写
        kb.setDocs(kb.getDocs() + 1);
        kb.setUpdatedAt(LocalDateTime.now());
        baseRepository.save(kb);

        scheduleIngest(doc.getId(), kb.getId(), content, parsed.pageSpans());

        auditService.success("上传知识文档", kb.getName(), "知识库",
                fileName + " · 来源=" + sourceType + " · 已提交异步入库");
        return toDocView(doc);
    }

    /**
     * 表格块序列化为 JSON（T-KB-05）。
     *
     * <p>无表格时返回 null，避免写入无意义的 "[]"。</p>
     */
    private String tablesJsonOf(List<String> tables) {
        if (tables == null || tables.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(tables);
        } catch (Exception e) {
            log.warn("表格块序列化失败，按无表格处理：{}", e.getMessage());
            return null;
        }
    }

    /**
     * 抽图清单序列化（T-KB-13）。
     *
     * <p>图片在解析阶段落盘，清单只记录相对路径、名称、MIME 与页码；
     * 单张图片落盘失败时跳过该张，不影响其余图片与正文入库。</p>
     */
    private String imagesJsonOf(String kbId, List<ImageExtractor.ExtractedImage> images) {
        if (images == null || images.isEmpty()) {
            return null;
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (ImageExtractor.ExtractedImage image : images) {
            String path = imageStore.save(kbId, image.bytes(), image.ext());
            if (path == null) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("path", path);
            item.put("name", image.name());
            item.put("mime", KnowledgeImageStore.contentTypeOf(image.ext()));
            item.put("page", image.page());
            items.add(item);
        }
        if (items.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(items);
        } catch (Exception e) {
            log.warn("抽图清单序列化失败，按无图处理：{}", e.getMessage());
            return null;
        }
    }

    /**
     * 提交异步入库任务（T-KB-09）。
     *
     * <p>任务与文档同事务落库（任务表为事实源），事务提交后推 Redis 唤醒派发器；
     * 服务重启或队列溢出时由启动补偿与数据库轮询续跑，文档不再永久卡「处理中」。</p>
     */
    private void scheduleIngest(String docId, String kbId, String content,
                                List<KnowledgeDtos.PageSpan> spans) {
        taskStore.submit(docId, kbId, "ingest", content, spans);
    }

    /**
     * 删除文档（T-M17-13）：MySQL 与向量库同步删除。
     *
     * <p>顺序为先删向量再删切片：反过来的话向量主键失去 MySQL 侧依据，
     * 失败后无法补偿。</p>
     */
    @Transactional
    public void deleteDocument(String kbId, String docId) {
        KnowledgeBaseEntity kb = require(kbId);
        if (!canWrite(kb, ActorContext.get())) {
            throw new BizException(403, "无权删除该知识库的文档");
        }
        KnowledgeDocEntity doc = docRepository.findById(docId)
                .filter(entity -> kbId.equals(entity.getKbId()))
                .orElseThrow(() -> BizException.notFound("文档不存在：" + docId));
        List<String> vectorIds = chunkRepository.findByDocIdOrderBySeqAsc(docId).stream()
                .map(KnowledgeChunkEntity::getId).toList();
        try {
            vectorStoreRouter.remove(kb, vectorIds);
        } catch (Exception e) {
            log.warn("删除向量失败，留待迁移任务清理：doc={} 原因={}", docId, e.getMessage());
        }
        // T-KB-07：先清切片版本历史（依赖切片 ID，必须在删切片之前）
        chunkEditService.deleteVersions(vectorIds);
        chunkRepository.deleteByDocId(docId);
        taskStore.deleteForDoc(docId);
        governanceService.removeDocLinks(docId);
        docRepository.delete(doc);
        // 统计按实际数量重算，避免累减漂移
        kb.setDocs((int) docRepository.countByKbId(kbId));
        kb.setChunks((int) chunkRepository.countEffectiveByKbId(kbId));
        kb.setUpdatedAt(LocalDateTime.now());
        baseRepository.save(kb);
        auditService.success("删除知识文档", kb.getName(), "知识库",
                doc.getFileName() + " · 同步清理 " + vectorIds.size() + " 条向量");
    }

    /**
     * 重新解析失败文档（T-M17-02 重试）。
     *
     * <p>按来源重新取数：本地上传无法回溯原始文件，只能要求重新上传；
     * 网页 / 工作空间 / 数据源可以回到原位置重抓，保证重试真有意义。</p>
     */
    @Transactional
    public KnowledgeDtos.DocView retryParse(String kbId, String docId) {
        KnowledgeBaseEntity kb = require(kbId);
        if (!canWrite(kb, ActorContext.get())) {
            throw new BizException(403, "无权操作该知识库的文档");
        }
        KnowledgeDocEntity doc = docRepository.findById(docId)
                .filter(entity -> kbId.equals(entity.getKbId()))
                .orElseThrow(() -> BizException.notFound("文档不存在：" + docId));
        if (!"失败".equals(doc.getStatus())) {
            throw BizException.badRequest("只有解析失败的文档可以重试，当前状态：" + doc.getStatus());
        }
        KnowledgeDtos.ParsedContent parsed = refetch(doc);
        String content = textProcessor.normalize(parsed.text());
        if (content.isBlank()) {
            throw new BizException(422, "重新取数后正文为空，无法重试");
        }
        doc.setStatus("待处理");
        doc.setProgress(0);
        doc.setErrorMessage(null);
        doc.setVersionNo(doc.getVersionNo() + 1);
        doc.setUploadedAt(LocalDateTime.now());
        docRepository.save(doc);
        // T-KB-15：重试开启新时间线
        stageLog.reset(doc.getId(), List.of());
        stageLog.append(doc.getId(), KnowledgeStageLog.STAGE_ACCEPT, 0, "重试任务受理");
        stageLog.append(doc.getId(), KnowledgeStageLog.STAGE_PARSE, 0,
                "重新取数解析完成，正文 " + content.length() + " 字");
        scheduleIngest(doc.getId(), kbId, content, parsed.pageSpans());
        auditService.success("重试解析文档", kb.getName(), "知识库", doc.getFileName());
        return toDocView(doc);
    }

    /**
     * 按来源重新取数。
     *
     * <p>上传类此前无法回溯（原始字节随请求丢弃），T-KB-04 起上传时
     * 已按内容哈希留存原始文件，这里读回后重新走一遍解析器即可。
     * 仅当留存文件缺失（如历史数据或落盘失败）时才提示重新上传。</p>
     */
    private KnowledgeDtos.ParsedContent refetch(KnowledgeDocEntity doc) {
        String sourceType = doc.getSourceType() == null ? "upload" : doc.getSourceType();
        return switch (sourceType) {
            case "url" -> urlFetcher.fetch(doc.getSourceUri(), doc.getFileName(), null);
            case "workspace" -> sourceRegistry.require("workspace")
                    .fetch(doc.getSourceUri(), Map.of("path", doc.getSourceUri()));
            case "datasource" -> sourceRegistry.require(doc.getSourceCode() == null ? "local" : doc.getSourceCode())
                    .fetch(doc.getSourceUri(), Map.of("itemId", doc.getSourceUri()));
            default -> reparseFromStore(doc);
        };
    }

    /** 从留存文件重新解析（T-KB-04 上传类重试路径） */
    private KnowledgeDtos.ParsedContent reparseFromStore(KnowledgeDocEntity doc) {
        byte[] content = fileStore.read(doc.getSourcePath());
        if (content == null || content.length == 0) {
            throw BizException.badRequest(
                    "原始文件未留存，无法重试。请重新上传：" + doc.getFileName()
                            + "（该文档在此功能上线前上传）");
        }
        String fileType = doc.getFileType() == null
                ? parserRegistry.fileTypeOf(doc.getFileName(), null) : doc.getFileType();
        return parserRegistry.parse(doc.getFileName(), fileType, content);
    }

    /**
     * 批量重新解析（第四批追加）。
     *
     * <p>逐条独立处理：正在解析中的文档跳过；能从原始来源重新取数的按原始来源重解析
     * （上传类回读留存文件并刷新表格 / 图片清单）；来源不可回溯的退化为「按现有切片重建索引」；
     * 两者都没有则记为失败并提示重新上传。单条失败不影响其余文档。</p>
     */
    @Transactional
    public KnowledgeDtos.BatchReparseResponse batchReparse(String kbId,
                                                          KnowledgeDtos.BatchReparseRequest request) {
        KnowledgeBaseEntity kb = require(kbId);
        if (!canWrite(kb, ActorContext.get())) {
            throw new BizException(403, "无权操作该知识库的文档");
        }
        List<KnowledgeDocEntity> docs = selectDocs(kbId, request == null ? null : request.docIds());
        if (docs.isEmpty()) {
            return new KnowledgeDtos.BatchReparseResponse(0, 0, 0, 0, List.of());
        }
        List<KnowledgeDtos.BatchReparseItem> items = new ArrayList<>();
        int queued = 0;
        int skipped = 0;
        int failed = 0;
        for (KnowledgeDocEntity doc : docs) {
            String fileName = doc.getFileName();
            if ("待处理".equals(doc.getStatus()) || "处理中".equals(doc.getStatus())) {
                items.add(new KnowledgeDtos.BatchReparseItem(doc.getId(), fileName,
                        "skipped", "文档正在解析中，已跳过"));
                skipped++;
                continue;
            }
            try {
                KnowledgeDtos.ParsedContent parsed = null;
                try {
                    parsed = refetch(doc);
                } catch (Exception e) {
                    log.info("批量重新解析：原始来源不可回溯，退化重建索引 doc={} 原因={}",
                            doc.getId(), e.getMessage());
                }
                String content = parsed == null || parsed.text() == null
                        ? "" : textProcessor.normalize(parsed.text());
                boolean fromSource = !content.isBlank();
                if (fromSource) {
                    // 上传类同步刷新表格 / 抽图清单，使批量重解析与首次上传口径一致
                    doc.setTablesJson(tablesJsonOf(parsed.tables()));
                    String sourceType = defaultIfBlank(doc.getSourceType(), "upload");
                    if ("upload".equalsIgnoreCase(sourceType)) {
                        byte[] binary = fileStore.read(doc.getSourcePath());
                        if (binary != null && binary.length > 0) {
                            String fileType = doc.getFileType() == null
                                    ? parserRegistry.fileTypeOf(doc.getFileName(), null) : doc.getFileType();
                            List<ImageExtractor.ExtractedImage> images =
                                    imageExtractor.extract(doc.getFileName(), fileType, binary);
                            doc.setImagesJson(imagesJsonOf(kbId, images));
                        }
                    }
                } else {
                    // 原始来源不可回溯：用现有切片正文兜底重建
                    // 排除父块：父子块模式下父块是子块聚合结果，混入会重复切分
                    content = chunkRepository.findByDocIdOrderBySeqAsc(doc.getId()).stream()
                            .filter(chunk -> !"parent".equalsIgnoreCase(chunk.getChunkType()))
                            .map(chunk -> chunk.getContent() == null ? "" : chunk.getContent())
                            .collect(Collectors.joining("\n"));
                    if (content.isBlank()) {
                        items.add(new KnowledgeDtos.BatchReparseItem(doc.getId(), fileName,
                                "failed", "原始文件不可回溯且没有存量切片，请重新上传"));
                        failed++;
                        continue;
                    }
                }
                doc.setStatus("待处理");
                doc.setProgress(0);
                doc.setErrorMessage(null);
                if (fromSource) {
                    // 重建索引分支由 Worker 的 prepareReindex 递增版本号，避免重复 +2
                    doc.setVersionNo(doc.getVersionNo() + 1);
                }
                doc.setUploadedAt(LocalDateTime.now());
                docRepository.save(doc);
                stageLog.reset(doc.getId(), List.of());
                stageLog.append(doc.getId(), KnowledgeStageLog.STAGE_ACCEPT, 0, "批量重新解析任务受理");
                if (fromSource) {
                    stageLog.append(doc.getId(), KnowledgeStageLog.STAGE_PARSE, 0,
                            "重新解析完成，正文 " + content.length() + " 字");
                    taskStore.submit(doc.getId(), kbId, "ingest", content, parsed.pageSpans());
                } else {
                    taskStore.submit(doc.getId(), kbId, "reindex", content, List.of());
                }
                queued++;
                items.add(new KnowledgeDtos.BatchReparseItem(doc.getId(), fileName, "queued",
                        fromSource ? "已按原始来源重新提交解析" : "原始来源不可回溯，已按现有切片提交重建索引"));
            } catch (Exception e) {
                log.warn("批量重新解析失败：kb={} doc={} 原因={}", kbId, doc.getId(), e.getMessage());
                items.add(new KnowledgeDtos.BatchReparseItem(doc.getId(), fileName, "failed",
                        e.getMessage() == null ? "重新解析提交失败" : e.getMessage()));
                failed++;
            }
        }
        auditService.success("批量重新解析", kb.getName(), "知识库",
                "提交 " + queued + " 篇 · 跳过 " + skipped + " 篇 · 失败 " + failed + " 篇");
        return new KnowledgeDtos.BatchReparseResponse(docs.size(), queued, skipped, failed, items);
    }

    /**
     * 批量下载原始文件（第四批追加）。
     *
     * <p>打包规则：优先打包上传时留存的原始文件（{@code KnowledgeFileStore}）；
     * 网页 / 工作空间 / 数据源或历史文档没有留存原文件时，按切片还原为 {@code .txt} 文本；
     * 两者都没有的文档在清单中标注跳过。压缩包根目录附带 {@code _manifest.txt} 说明每个条目的来源。</p>
     */
    @Transactional(readOnly = true)
    public DocZip batchDownloadZip(String kbId, KnowledgeDtos.DocBatchRequest request) {
        KnowledgeBaseEntity kb = require(kbId);
        if (!canRead(kb, ActorContext.get())) {
            throw new BizException(403, "无权访问该知识库");
        }
        List<KnowledgeDocEntity> docs = selectDocs(kbId, request == null ? null : request.docIds());
        if (docs.isEmpty()) {
            throw BizException.badRequest("没有可下载的文档");
        }
        try (java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
             java.util.zip.ZipOutputStream zos =
                     new java.util.zip.ZipOutputStream(bos, StandardCharsets.UTF_8)) {
            Set<String> usedNames = new java.util.HashSet<>();
            StringBuilder manifest = new StringBuilder();
            manifest.append("知识库：").append(kb.getName()).append('\n')
                    .append("导出时间：").append(LocalDateTime.now().format(
                            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))).append('\n')
                    .append("文档数：").append(docs.size()).append("\n\n");
            int index = 1;
            for (KnowledgeDocEntity doc : docs) {
                String no = String.format("%03d", index++);
                String originalName = doc.getFileName() == null || doc.getFileName().isBlank()
                        ? "doc-" + doc.getId() : doc.getFileName();
                byte[] original = fileStore.read(doc.getSourcePath());
                if (original != null && original.length > 0) {
                    String entryName = uniqueEntryName(usedNames, no + "_" + safeFileName(originalName));
                    putZipEntry(zos, entryName, original);
                    manifest.append(no).append(" ").append(originalName)
                            .append(" -> ").append(entryName).append("（原始文件）\n");
                } else {
                    String text = renderDocumentText(kb, doc);
                    if (!text.isBlank()) {
                        String base = safeFileName(originalName);
                        int dot = base.lastIndexOf('.');
                        if (dot > 0) {
                            base = base.substring(0, dot);
                        }
                        String entryName = uniqueEntryName(usedNames, no + "_" + base + ".txt");
                        putZipEntry(zos, entryName, text.getBytes(StandardCharsets.UTF_8));
                        manifest.append(no).append(" ").append(originalName)
                                .append(" -> ").append(entryName).append("（无原始文件，按切片还原文本）\n");
                    } else {
                        manifest.append(no).append(" ").append(originalName)
                                .append("（无原始文件且无切片内容，已跳过）\n");
                    }
                }
            }
            putZipEntry(zos, "_manifest.txt", manifest.toString().getBytes(StandardCharsets.UTF_8));
            zos.finish();
            String zipName = safeFileName(defaultIfBlank(kb.getName(), "knowledge-base")) + "-文档导出.zip";
            return new DocZip(zipName, bos.toByteArray(), docs.size());
        } catch (java.io.IOException e) {
            throw new BizException(500, "打包下载失败：" + e.getMessage());
        }
    }

    /** 批量下载压缩包载体 */
    public record DocZip(String fileName, byte[] bytes, int count) {
    }

    /** 按 docIds 选择文档；为空表示整库，非法 / 不属于该库的 ID 忽略 */
    private List<KnowledgeDocEntity> selectDocs(String kbId, List<String> docIds) {
        if (docIds == null || docIds.isEmpty()) {
            return docRepository.findByKbIdOrderByUploadedAtDesc(kbId);
        }
        List<KnowledgeDocEntity> result = new ArrayList<>();
        for (String docId : docIds) {
            if (docId == null || docId.isBlank()) {
                continue;
            }
            docRepository.findById(docId)
                    .filter(doc -> kbId.equals(doc.getKbId()))
                    .ifPresent(result::add);
        }
        return result;
    }

    /** 压缩包条目名清洗：去掉路径分隔符与非法字符 */
    private static String safeFileName(String name) {
        String value = name == null ? "" : name.replaceAll("[\\\\/:*?\"<>|\\r\\n]", "_").trim();
        return value.isEmpty() ? "unnamed" : value;
    }

    private static String uniqueEntryName(Set<String> used, String name) {
        String candidate = name;
        int seq = 1;
        while (!used.add(candidate)) {
            int dot = name.lastIndexOf('.');
            candidate = dot > 0
                    ? name.substring(0, dot) + "(" + seq + ")" + name.substring(dot)
                    : name + "(" + seq + ")";
            seq++;
        }
        return candidate;
    }

    private static void putZipEntry(java.util.zip.ZipOutputStream zos, String name, byte[] bytes)
            throws java.io.IOException {
        zos.putNextEntry(new java.util.zip.ZipEntry(name));
        zos.write(bytes);
        zos.closeEntry();
    }

    /**
     * 切分预览（T-M17-09）：上传前先看切片效果。
     *
     * <p>纯计算不发网络请求，可在前端实时调节参数，避免切坏了
     * 才发现要整库重建。</p>
     */
    @Transactional(readOnly = true)
    public KnowledgeDtos.ChunkPreviewResponse previewChunks(KnowledgeDtos.ChunkPreviewRequest request) {
        String content = textProcessor.normalize(request.content());
        if (content.isBlank()) {
            throw BizException.badRequest("预览内容不能为空");
        }
        String strategy = chunkStrategies.normalize(request.strategy() == null
                ? properties.getKnowledge().getChunkStrategy() : request.strategy());
        int size = request.chunkSize() != null && request.chunkSize() > 0
                ? request.chunkSize() : textProcessor.defaultChunkSize();
        int overlap = request.chunkOverlap() != null && request.chunkOverlap() >= 0
                ? request.chunkOverlap() : textProcessor.defaultChunkOverlap();
        // 预览的页码按「每 3000 字一页」估算，与实际解析器的分页口径一致
        int pages = Math.max(1, (content.length() + 2999) / 3000);
        List<KnowledgeDtos.PageSpan> spans =
                com.omnisynth.knowledge.parse.LinePageSpans.of(content, pages);
        KnowledgeDtos.ParsedContent parsed = new KnowledgeDtos.ParsedContent(
                content, pages, spans, List.of(), List.of(), "预览");
        List<KnowledgeDtos.ChunkPreviewItem> all = chunkStrategies.split(parsed, strategy, size, overlap);
        int limit = request.limit() == null || request.limit() <= 0 ? 20 : Math.min(200, request.limit());
        List<KnowledgeDtos.ChunkPreviewItem> items = all.size() <= limit ? all : all.subList(0, limit);
        return new KnowledgeDtos.ChunkPreviewResponse(strategy, size, overlap, all.size(), items);
    }

    /* ============================================================
     * 检索
     * ============================================================ */

    /**
     * 页面检索测试：校验权限、执行多引擎检索并回写命中率。
     */
    @Transactional
    public KnowledgeDtos.RetrieveResponse retrieve(KnowledgeDtos.RetrieveRequest request) {
        long start = System.currentTimeMillis();
        String query = request.query() == null ? "" : request.query().trim();
        int topK = normalizeTopK(request.topK());

        String actor = ActorContext.get();
        List<KnowledgeBaseEntity> targets = resolveTargets(request.kbIds(), actor, true);
        // T-KB-08：检索按租户日限流，超限返回 429 明确提示而非静默失败
        quotaService.consumeRetrieve();
        // 检索测试台参数（T-M17-22）：权重、重排、对比、是否启用向量
        double weight = request.keywordWeight() == null
                ? properties.getKnowledge().getKeywordWeight()
                : Math.max(0, Math.min(1, request.keywordWeight()));
        boolean rerankEnabled = request.rerankEnabled() == null
                ? properties.getKnowledge().isRerankEnabled() : request.rerankEnabled();
        boolean includeVector = request.includeVector() == null || request.includeVector();
        SearchOutcome outcome = doSearch(targets, query, topK, weight, rerankEnabled, includeVector);
        // 命中率按 EWMA 平滑更新：有命中记 100，无命中记 0，避免单次噪声导致抖动
        for (KnowledgeBaseEntity kb : targets) {
            boolean hit = outcome.hits().stream().anyMatch(h -> h.kbId().equals(kb.getId()));
            kb.setHitRate(Math.round((kb.getHitRate() * 0.9 + (hit ? 100 : 0) * 0.1) * 10) / 10.0);
            // 检索次数与命中次数（T-M17-24 统计看板数据源）
            kb.setRetrieveCount(kb.getRetrieveCount() + 1);
            if (hit) {
                kb.setHitCount(kb.getHitCount() + 1);
            }
            kb.setLastRetrievedAt(LocalDateTime.now());
            baseRepository.save(kb);
        }
        // T-KB-10：按配置口径决定是否留痕（默认仅机密库），资源名记录命中的知识库名便于活动流聚合
        if (shouldAuditRetrieve(targets)) {
            String kbNames = targets.stream().map(KnowledgeBaseEntity::getName)
                    .collect(Collectors.joining("、"));
            auditService.success("知识库检索", kbNames, "知识库",
                    "问题：" + query + " · 命中 " + outcome.hits().size() + " 条");
        }
        List<KnowledgeDtos.HitView> before = request.compareRerank() != null && request.compareRerank()
                ? outcome.beforeRerank() : List.of();
        return new KnowledgeDtos.RetrieveResponse(query, ids(targets), outcome.hits(),
                (int) (System.currentTimeMillis() - start), outcome.scanned(), outcome.scanned(),
                outcome.backend(), "bm25", weight, rerankEnabled, before, outcome.engines());
    }
    /**
     * 检索审计口径判断（T-KB-10）。
     *
     * <ul>
     *   <li>{@code off}：不留痕；</li>
     *   <li>{@code all}：全量留痕（兼容旧行为）；</li>
     *   <li>{@code sample}：按 {@code retrieveAuditSampleRate} 采样留痕；</li>
     *   <li>默认 {@code secret-only}：仅当本次检索涉及机密等级非「普通」的知识库时留痕。</li>
     * </ul>
     */
    private boolean shouldAuditRetrieve(List<KnowledgeBaseEntity> targets) {
        String mode = properties.getKnowledge().getRetrieveAuditMode();
        if (mode == null || "off".equalsIgnoreCase(mode.trim())) {
            return false;
        }
        if ("all".equalsIgnoreCase(mode.trim())) {
            return true;
        }
        if ("sample".equalsIgnoreCase(mode.trim())) {
            double rate = properties.getKnowledge().getRetrieveAuditSampleRate();
            if (rate <= 0) {
                return false;
            }
            return rate >= 1 || java.util.concurrent.ThreadLocalRandom.current().nextDouble() < rate;
        }
        return targets.stream().anyMatch(kb -> kb.getSecretLevel() != null
                && !kb.getSecretLevel().isBlank() && !"普通".equals(kb.getSecretLevel()));
    }

    /**
     * 知识库活动流（T-KB-10）：聚合该库的建库、改配置、上传、删除、重建索引、检索等事件，
     * 按时间倒序返回，含操作人。
     */
    @Transactional(readOnly = true)
    public List<KnowledgeDtos.ActivityView> activities(String kbId, int limit) {
        KnowledgeBaseEntity kb = require(kbId);
        if (!canRead(kb, ActorContext.get())) {
            throw new BizException(403, "无权访问该知识库");
        }
        int size = Math.max(1, Math.min(limit <= 0 ? 50 : limit, 200));
        List<KnowledgeDtos.ActivityView> result = new ArrayList<>();
        for (com.omnisynth.audit.AuditEntity log : auditService.latest(1000)) {
            if (!"知识库".equals(log.getResourceType())) {
                continue;
            }
            if (kb.getTenantId() != null && log.getTenantId() != null
                    && !kb.getTenantId().equals(log.getTenantId())) {
                continue;
            }
            if (!matchesKb(log, kb)) {
                continue;
            }
            result.add(new KnowledgeDtos.ActivityView(log.getId(),
                    log.getTime() == null ? "" : log.getTime().format(TIME_FMT),
                    log.getActor(), log.getAction(), log.getResult(),
                    log.getResource(), log.getDetail()));
            if (result.size() >= size) {
                break;
            }
        }
        return result;
    }

    /** 审计资源名与知识库匹配：知识库级事件直接是库名，多库检索为「库A、库B」 */
    private boolean matchesKb(com.omnisynth.audit.AuditEntity log, KnowledgeBaseEntity kb) {
        String resource = log.getResource();
        if (resource == null || kb.getName() == null) {
            return false;
        }
        if (resource.equals(kb.getName())) {
            return true;
        }
        if (resource.contains("、")) {
            for (String part : resource.split("、")) {
                if (part.trim().equals(kb.getName())) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 运行引擎检索入口。
     *
     * <p>后台线程没有请求上下文，按「系统」身份执行，不做页面级可见性过滤；
     * 节点配置的知识库 ID 即为授权范围，符合「流程编排即授权」的治理口径。</p>
     *
     * @return 命中片段；知识库为空或查询为空时返回空列表
     */
    @Transactional(readOnly = true)
    public List<KnowledgeDtos.HitView> retrieveForRuntime(List<String> kbIds, String query, int topK) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        List<KnowledgeBaseEntity> targets = new ArrayList<>();
        if (kbIds == null || kbIds.isEmpty()) {
            baseRepository.findAllByOrderByUpdatedAtDesc().stream()
                    .filter(kb -> "启用".equals(kb.getStatus()))
                    .filter(this::runnableWithoutExplicitAuth)
                    .forEach(targets::add);
        } else {
            for (String kbId : kbIds) {
                baseRepository.findById(kbId)
                        .filter(kb -> "启用".equals(kb.getStatus()))
                        .ifPresent(targets::add);
            }
        }
        if (targets.isEmpty()) {
            return List.of();
        }
        return doSearch(targets, query.trim(), normalizeTopK(topK),
                properties.getKnowledge().getKeywordWeight(),
                properties.getKnowledge().isRerankEnabled(), true).hits();
    }

    /**
     * 运行态「未显式配置知识库」时的兜底范围（T-M17-20）。
     *
     * <p>显式配置了 kbIds 视为流程编排授权，不再二次校验；但「不配置就全库检索」
     * 这条兜底路径必须排除绝密库，否则低密级流程会无意间读到绝密资料。</p>
     */
    private boolean runnableWithoutExplicitAuth(KnowledgeBaseEntity kb) {
        return !"绝密".equals(kb.getSecretLevel() == null ? "普通" : kb.getSecretLevel().trim());
    }

    /**
     * 检索核心：逐个知识库调用可用引擎，按切片去重合并，再按混合权重融合。
     *
     * <p>混合打分（T-M17-20）：同一片段若被关键词与向量同时命中，
     * 按 {@code keywordWeight} 加权（关键词 × w + 向量 × (1-w)），
     * 权重为 0 或 1 时退化为单路检索，便于测试台直观对比。</p>
     */
    private SearchOutcome doSearch(List<KnowledgeBaseEntity> targets, String query, int topK,
                                   double keywordWeight, boolean rerankEnabled,
                                   boolean includeVector) {
        if (query.isBlank() || targets.isEmpty()) {
            return new SearchOutcome(List.of(), List.of(), 0, backendOf(), List.of());
        }
        // 按「切片 ID」去重，混合检索时关键词与向量命中同一片段做加权融合
        Map<String, Mixed> merged = new LinkedHashMap<>();
        int scanned = 0;
        Set<String> usedEngines = new java.util.LinkedHashSet<>();
        for (KnowledgeBaseEntity kb : targets) {
            List<KnowledgeChunkEntity> chunks = chunkRepository.findByKbId(kb.getId()).stream()
                    // 父块（T-KB-14）只提供上下文，不参与召回与打分
                    .filter(chunk -> !"parent".equals(chunk.getChunkType()))
                    .toList();
            scanned += chunks.size();
            if (chunks.isEmpty()) {
                continue;
            }
            // 向量引擎是否可用：用于「向量检索」知识库的降级判断
            boolean vectorAvailable = includeVector && engines.stream()
                    .anyMatch(engine -> "vector".equals(engine.mode()) && engine.available());
            for (RetrievalEngine engine : engines) {
                if (!engine.available() || !engineWanted(kb, engine, vectorAvailable, includeVector)) {
                    continue;
                }
                List<KnowledgeDtos.HitView> engineHits = engine.search(kb, chunks, query, topK * 2);
                if (!engineHits.isEmpty()) {
                    usedEngines.add(engine.mode());
                }
                boolean vector = "vector".equals(engine.mode());
                for (KnowledgeDtos.HitView hit : engineHits) {
                    String key = hit.kbId() + "|" + hit.docId() + "|" + hit.chunkNo();
                    Mixed mixed = merged.computeIfAbsent(key, k -> new Mixed(hit));
                    if (vector) {
                        mixed.vectorScore = Math.max(mixed.vectorScore, hit.similarity());
                    } else {
                        mixed.keywordScore = Math.max(mixed.keywordScore, hit.similarity());
                    }
                    // 保留分数更高的一路作为基准视图（正文、页码等元数据完全相同）
                    if (hit.similarity() > mixed.base.similarity()) {
                        mixed.base = hit;
                    }
                }
            }
        }
        List<KnowledgeDtos.HitView> hits = new ArrayList<>(merged.values().stream()
                .map(mixed -> mixed.fuse(keywordWeight))
                .toList());
        hits.sort(Comparator.comparingDouble(KnowledgeDtos.HitView::similarity).reversed());
        // 重排前快照：测试台对比用，必须保留原始召回顺序
        List<KnowledgeDtos.HitView> beforeRerank = List.copyOf(
                hits.size() <= topK ? hits : hits.subList(0, topK));
        List<KnowledgeDtos.HitView> reranked = reranker.rerank(query, hits, topK, rerankEnabled);
        // T-KB-06：命中结果补文档自定义元数据（部门/密级/版本号等），供检索结果展示
        List<KnowledgeDtos.HitView> enriched = enrichParents(enrichMetadata(targets, reranked));
        List<KnowledgeDtos.HitView> enrichedBefore = enrichParents(
                enrichMetadata(targets, beforeRerank));
        return new SearchOutcome(enriched, enrichedBefore, scanned, backendOf(),
                new ArrayList<>(usedEngines));
    }

    /**
     * 命中子块回填父块正文（T-KB-14）。
     *
     * <p>子块负责精准召回，父块负责完整上下文：命中后按 {@code parent_id}
     * 批量回查父块正文，前端以「展开上下文」呈现，模型侧可直接使用。</p>
     */
    private List<KnowledgeDtos.HitView> enrichParents(List<KnowledgeDtos.HitView> hits) {
        if (hits == null || hits.isEmpty()) {
            return hits;
        }
        List<String> chunkIds = hits.stream().map(KnowledgeDtos.HitView::chunkId)
                .filter(java.util.Objects::nonNull).toList();
        if (chunkIds.isEmpty()) {
            return hits;
        }
        Map<String, KnowledgeChunkEntity> byId = chunkRepository.findAllById(chunkIds).stream()
                .collect(Collectors.toMap(KnowledgeChunkEntity::getId, chunk -> chunk,
                        (left, right) -> left));
        Set<String> parentIds = byId.values().stream().map(KnowledgeChunkEntity::getParentId)
                .filter(java.util.Objects::nonNull).collect(Collectors.toSet());
        if (parentIds.isEmpty()) {
            return hits;
        }
        Map<String, String> parentText = chunkRepository.findAllById(parentIds).stream()
                .collect(Collectors.toMap(KnowledgeChunkEntity::getId,
                        chunk -> chunk.getContent() == null ? "" : chunk.getContent(),
                        (left, right) -> left));
        List<KnowledgeDtos.HitView> enriched = new ArrayList<>(hits.size());
        for (KnowledgeDtos.HitView hit : hits) {
            KnowledgeChunkEntity chunk = hit.chunkId() == null ? null : byId.get(hit.chunkId());
            String parentContent = chunk == null || chunk.getParentId() == null
                    ? null : parentText.get(chunk.getParentId());
            enriched.add(parentContent == null ? hit : new KnowledgeDtos.HitView(
                    hit.kbId(), hit.kbName(), hit.docId(), hit.docName(), hit.chunkNo(),
                    hit.similarity(), hit.text(), hit.chunkId(), hit.pageFrom(), hit.pageTo(),
                    hit.headingPath(), hit.charStart(), hit.charEnd(), hit.sourceUri(),
                    hit.sourceType(), hit.metadata(), hit.mediaUrl(), parentContent));
        }
        return enriched;
    }

    /** 检索结果补文档元数据（T-KB-06）：只补有元数据的文档，无元数据原样返回 */
    private List<KnowledgeDtos.HitView> enrichMetadata(List<KnowledgeBaseEntity> targets,
                                                       List<KnowledgeDtos.HitView> hits) {
        if (hits == null || hits.isEmpty()) {
            return hits;
        }
        Map<String, Map<String, String>> metaByDoc = new java.util.HashMap<>();
        for (KnowledgeBaseEntity kb : targets) {
            for (KnowledgeDocEntity doc : docRepository.findByKbIdOrderByUploadedAtDesc(kb.getId())) {
                if (doc.getMetadataJson() != null && !doc.getMetadataJson().isBlank()) {
                    metaByDoc.put(doc.getId(), governanceService.metadataOf(doc));
                }
            }
        }
        if (metaByDoc.isEmpty()) {
            return hits;
        }
        List<KnowledgeDtos.HitView> enriched = new ArrayList<>(hits.size());
        for (KnowledgeDtos.HitView hit : hits) {
            Map<String, String> metadata = metaByDoc.get(hit.docId());
            enriched.add(metadata == null ? hit : new KnowledgeDtos.HitView(
                    hit.kbId(), hit.kbName(), hit.docId(), hit.docName(), hit.chunkNo(),
                    hit.similarity(), hit.text(), hit.chunkId(), hit.pageFrom(), hit.pageTo(),
                    hit.headingPath(), hit.charStart(), hit.charEnd(), hit.sourceUri(),
                    hit.sourceType(), metadata, hit.mediaUrl(), hit.parentContent()));
        }
        return enriched;
    }

    /** 当前生效的向量后端标识，前端测试台展示用 */
    private String backendOf() {
        return engines.stream()
                .filter(engine -> "vector".equals(engine.mode()))
                .findFirst()
                .map(engine -> vectorStoreRouter.status().backend())
                .orElse("memory");
    }

    /**
     * 判断某个引擎是否参与该知识库的检索。
     *
     * <p>「关键词检索」只走关键词引擎；「向量检索」优先向量引擎，
     * 向量不可用（未开启或尚未向量化）时自动降级关键词，保证可演示；
     * 「混合检索」两路都参与并合并去重。</p>
     */
    private boolean engineWanted(KnowledgeBaseEntity kb, RetrievalEngine engine,
                                 boolean vectorAvailable, boolean includeVector) {
        boolean vector = "vector".equals(engine.mode());
        if (vector && !includeVector) {
            return false;
        }
        String retrieval = kb.getRetrieval() == null ? "混合检索" : kb.getRetrieval();
        if ("关键词检索".equals(retrieval)) {
            return !vector;
        }
        if ("向量检索".equals(retrieval)) {
            return vector || (!vectorAvailable && !vector);
        }
        return true;
    }

    /**
     * 解析检索目标知识库。
     *
     * @param explicit true 表示用户显式指定了 kbIds，机密库无权限时直接报错；
     *                 false 表示按全部可见库检索，跳过无权限的库
     */
    private List<KnowledgeBaseEntity> resolveTargets(List<String> kbIds, String actor, boolean explicit) {
        List<KnowledgeBaseEntity> targets = new ArrayList<>();
        if (kbIds == null || kbIds.isEmpty()) {
            for (KnowledgeBaseEntity kb : baseRepository.findAllByOrderByUpdatedAtDesc()) {
                if ("启用".equals(kb.getStatus()) && canRead(kb, actor)) {
                    targets.add(kb);
                }
            }
            return targets;
        }
        for (String kbId : kbIds) {
            KnowledgeBaseEntity kb = baseRepository.findById(kbId)
                    .orElseThrow(() -> BizException.notFound("知识库不存在：" + kbId));
            if (!"启用".equals(kb.getStatus())) {
                continue;
            }
            if (!canRead(kb, actor)) {
                if (explicit) {
                    throw new BizException(403, "无权检索机密知识库：" + kb.getName());
                }
                continue;
            }
            targets.add(kb);
        }
        return targets;
    }

    /* ============================================================
     * 运维能力：重建索引 / 存量迁移 / 统计
     * ============================================================ */

    /**
     * 重建索引（T-M17-14）。
     *
     * <p>按知识库当前的切分与向量化配置重新处理：删除旧切片 → 重新切分 →
     * 重新向量化 → 重写向量库，文档版本号递增。原始正文无法回溯时，
     * 退化为「用现有切片正文重新向量化」，保证更换 Embedding 模型后可用。</p>
     */
    @Transactional
    public KnowledgeDtos.MigrateResponse reindex(String kbId, KnowledgeDtos.ReindexRequest request) {
        long start = System.currentTimeMillis();
        KnowledgeBaseEntity kb = require(kbId);
        if (!canWrite(kb, ActorContext.get())) {
            throw new BizException(403, "无权重建该知识库的索引");
        }
        boolean dryRun = request != null && Boolean.TRUE.equals(request.dryRun());
        List<KnowledgeDocEntity> docs = request != null && request.docId() != null
                && !request.docId().isBlank()
                ? docRepository.findById(request.docId()).stream().toList()
                : docRepository.findByKbIdOrderByUploadedAtDesc(kbId);
        if (docs.isEmpty()) {
            return new KnowledgeDtos.MigrateResponse(kbId, 0, 0, 0, 0, 0, dryRun,
                    System.currentTimeMillis() - start, "没有可重建的文档");
        }
        if (dryRun) {
            return new KnowledgeDtos.MigrateResponse(kbId, docs.size(), 0, docs.size(), 0, 0,
                    true, System.currentTimeMillis() - start,
                    "试运行：将重建 " + docs.size() + " 篇文档的索引");
        }
        int queued = 0;
        int skipped = 0;
        for (KnowledgeDocEntity doc : docs) {
            // 用现有切片正文兜底重组原文，避免「原始文件已不在」导致无法重建
            List<KnowledgeChunkEntity> chunks = chunkRepository.findByDocIdOrderBySeqAsc(doc.getId());
            String content = chunks.stream()
                    .map(chunk -> chunk.getContent() == null ? "" : chunk.getContent())
                    .collect(Collectors.joining("\n"));
            if (content.isBlank()) {
                // 无正文可重建（如首次解析就失败），需要重新上传或重试
                skipped++;
                continue;
            }
            taskStore.submit(doc.getId(), doc.getKbId(), "reindex", content, List.of());
            queued++;
        }
        auditService.success("重建知识库索引", kb.getName(), "知识库",
                "提交 " + queued + " 篇 · 跳过 " + skipped + " 篇");
        return new KnowledgeDtos.MigrateResponse(kbId, docs.size(), queued, skipped, 0, 0,
                false, System.currentTimeMillis() - start,
                "已提交 " + queued + " 篇文档重建索引，进度可在文档列表查看");
    }

    /**
     * 存量向量迁移（T-M17-15）。
     *
     * <p>把 MySQL 中已有 embedding 但尚未同步到向量库的切片批量灌入，
     * 以及为缺少 embedding 的切片补齐向量。这是切换 Milvus 后的
     * 一次性动作，可重复执行（幂等）。</p>
     */
    @Transactional
    public KnowledgeDtos.MigrateResponse migrate(KnowledgeDtos.MigrateRequest request) {
        long start = System.currentTimeMillis();
        boolean dryRun = request != null && Boolean.TRUE.equals(request.dryRun());
        String kbId = request == null ? null : request.kbId();
        int batchSize = request == null || request.batchSize() == null || request.batchSize() <= 0
                ? 200 : Math.min(1000, request.batchSize());

        List<KnowledgeBaseEntity> bases = kbId == null || kbId.isBlank()
                ? baseRepository.findAllByOrderByUpdatedAtDesc()
                : List.of(require(kbId));
        int total = 0;
        int migrated = 0;
        int failed = 0;
        int embedded = 0;
        for (KnowledgeBaseEntity kb : bases) {
            List<KnowledgeChunkEntity> pending = chunkRepository.findByKbIdAndEmbeddingIsNotNull(kb.getId());
            total += pending.size();
            if (pending.isEmpty()) {
                continue;
            }
            if (dryRun) {
                continue;
            }
            // 分片处理：向量库单次写入过大容易超时
            for (int from = 0; from < pending.size(); from += batchSize) {
                List<KnowledgeChunkEntity> slice =
                        pending.subList(from, Math.min(pending.size(), from + batchSize));
                // 缺向量的切片先补齐，再统一写入向量库
                List<KnowledgeChunkEntity> missing = slice.stream()
                        .filter(chunk -> chunk.getEmbedding() == null || chunk.getEmbedding().isBlank())
                        .toList();
                if (!missing.isEmpty()) {
                    List<double[]> vectors = embeddingClient.embedAll(missing.stream()
                            .map(chunk -> chunk.getContent() == null ? "" : chunk.getContent()).toList());
                    List<KnowledgeChunkEntity> filled = new ArrayList<>(missing.size());
                    for (int i = 0; i < missing.size(); i++) {
                        if (i >= vectors.size()) {
                            break;
                        }
                        KnowledgeChunkEntity chunk = missing.get(i);
                        chunk.setEmbedding(embeddingClient.toJson(vectors.get(i)));
                        chunk.setEmbeddingDim(vectors.get(i).length);
                        chunk.setEmbeddingModel(kb.getEmbeddingModel());
                        filled.add(chunk);
                    }
                    chunkRepository.saveAll(filled);
                    embedded += filled.size();
                }
                try {
                    int written = vectorStoreRouter.write(kb, toEntries(slice));
                    // 同步状态仅内存标记，不落库（vectorSynced 为 @Transient）
                    for (KnowledgeChunkEntity chunk : slice) {
                        chunk.setVectorSynced(true);
                        chunk.setVectorCollection(vectorStoreRouter.collectionOf(kb));
                        chunk.setVectorId(chunk.getId());
                    }
                    baseRepository.save(kb);
                    migrated += written;
                } catch (Exception e) {
                    failed += slice.size();
                    log.warn("向量迁移失败：kb={} 数量={} 原因={}", kb.getId(), slice.size(), e.getMessage());
                }
            }
        }
        String message = dryRun
                ? "试运行：待迁移 " + total + " 条切片"
                : "迁移完成：成功 " + migrated + " 条 / 补齐向量 " + embedded + " 条 / 失败 " + failed + " 条";
        if (!dryRun) {
            auditService.success("迁移知识向量", kbId == null ? "全部知识库" : kbId, "知识库", message);
        }
        return new KnowledgeDtos.MigrateResponse(kbId, total, migrated, 0, failed, embedded,
                dryRun, System.currentTimeMillis() - start, message);
    }

    /** 切片转向量条目：主键与切片 ID 对齐（T-M17-12） */
    private List<com.omnisynth.knowledge.vector.VectorStore.VectorEntry> toEntries(
            List<KnowledgeChunkEntity> chunks) {
        List<com.omnisynth.knowledge.vector.VectorStore.VectorEntry> entries = new ArrayList<>();
        for (KnowledgeChunkEntity chunk : chunks) {
            double[] vector = embeddingClient.fromJson(chunk.getEmbedding());
            if (vector == null || vector.length == 0) {
                continue;
            }
            float[] values = new float[vector.length];
            for (int i = 0; i < vector.length; i++) {
                values[i] = (float) vector[i];
            }
            entries.add(new com.omnisynth.knowledge.vector.VectorStore.VectorEntry(
                    chunk.getId(), values, chunk.getContent(), chunk.getKbId(),
                    chunk.getDocId(), chunk.getDocName(), chunk.getSeq()));
        }
        return entries;
    }

    /** 向量后端状态（T-M17-16）：后端、健康度、待补偿量 */
    @Transactional(readOnly = true)
    public KnowledgeDtos.VectorBackendView vectorStatus() {
        return vectorStoreRouter.status();
    }

    /** 数据源清单（T-M17-08）：前端「接入数据源」下拉 */
    public List<KnowledgeDtos.SourceView> listSources() {
        return sourceRegistry.list();
    }

    /** 数据源条目列表（T-M17-08）：用于选择具体接入对象 */
    public List<KnowledgeDtos.SourceItem> listSourceItems(String code, Map<String, String> params) {
        SourceAdapter adapter = sourceRegistry.require(code);
        if (!adapter.available()) {
            throw BizException.badRequest("数据源 " + adapter.name() + " 尚未配置凭证");
        }
        return adapter.list(params == null ? Map.of() : params);
    }

    /** 支持的文件类型（前端上传控件 accept 与提示文案） */
    public List<String> supportedFileTypes() {
        return parserRegistry.supportedTypes();
    }

    /**
     * 统计看板（T-M17-24）。
     *
     * <p>全部指标按实际数据重算，不使用存放于实体的累计值，
     * 避免历史脏数据导致看板与实际不一致；检索次数与命中次数属于
     * 只增不减的计数器，直接取实体值。</p>
     */
    @Transactional(readOnly = true)
    public KnowledgeDtos.StatsView stats() {
        List<KnowledgeBaseEntity> bases = baseRepository.findAllByOrderByUpdatedAtDesc().stream()
                .filter(kb -> tenantScope.canAccess(kb.getTenantId()))
                .toList();
        long chunkCount = chunkRepository.countEffectiveAll();
        long processing = chunkCount == 0 ? 0 : docRepository.countByStatus("处理中")
                + docRepository.countByStatus("待处理");
        long failed = docRepository.countByStatus("失败");
        long retrieveCount = bases.stream().mapToLong(KnowledgeBaseEntity::getRetrieveCount).sum();
        long hitCount = bases.stream().mapToLong(KnowledgeBaseEntity::getHitCount).sum();
        int urlDocs = (int) docRepository.findByStatus("已完成").stream()
                .filter(doc -> "url".equals(doc.getSourceType())).count();
        int workspaceDocs = (int) docRepository.findByStatus("已完成").stream()
                .filter(doc -> "workspace".equals(doc.getSourceType())).count();
        // 概览数：文档量取知识库累计值（含未完成），与前端列表口径一致
        long docCount = bases.stream().mapToLong(kb -> kb.getDocs()).sum();
        List<KnowledgeDtos.StatItem> topKbs = bases.stream()
                .sorted(Comparator.comparingLong(KnowledgeBaseEntity::getRetrieveCount).reversed())
                .limit(5)
                .map(kb -> new KnowledgeDtos.StatItem(kb.getId(), kb.getName(), kb.getDocs(),
                        kb.getChunks(), kb.getRetrieveCount(), kb.getHitRate()))
                .toList();
        return new KnowledgeDtos.StatsView(
                bases.size(),
                (int) bases.stream().filter(kb -> "启用".equals(kb.getStatus())).count(),
                docCount, chunkCount, processing, failed, retrieveCount, hitCount,
                retrieveCount == 0 ? 0 : Math.round(hitCount * 1000.0 / retrieveCount) / 10.0,
                chunkRepository.countByEmbeddingIsNotNull(),
                (int) chunkRepository.countByEmbeddingIsNull(),
                urlDocs, workspaceDocs, topKbs);
    }

    /* ============================================================
     * 种子数据（一期兼容签名，供 DataInitializer 调用）
     * ============================================================ */

    /**
     * 播种知识库（指定 ID 版本）。
     *
     * <p>保留一期签名，便于演示数据固定 ID（kb-1 ~ kb-5），
     * 让智能体与工作流的绑定配置可以稳定引用。</p>
     */
    @Transactional
    public KnowledgeBaseEntity seedBase(String id, String name, String description, String owner,
                                        String department, String visibility, String retrieval,
                                        String embeddingModel, int boundAgents) {
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setId(id);
        kb.setName(name);
        kb.setDescription(description);
        kb.setOwner(owner);
        kb.setDepartment(department);
        kb.setVisibility(visibility);
        kb.setRetrieval(retrieval);
        kb.setEmbeddingModel(embeddingModel);
        kb.setChunkStrategy(properties.getKnowledge().getChunkStrategy());
        kb.setChunkSize(textProcessor.defaultChunkSize());
        kb.setChunkOverlap(textProcessor.defaultChunkOverlap());
        kb.setVectorBackend(properties.getKnowledge().getVectorBackend());
        kb.setVectorCollection(vectorStoreRouter.collectionOf(kb));
        kb.setSecretLevel("普通");
        kb.setDocs(0);
        kb.setChunks(0);
        kb.setVectorized(false);
        kb.setBoundAgents(boundAgents);
        kb.setHitRate(0);
        kb.setStatus("启用");
        kb.setTenantId(tenantScope.currentTenantId());
        kb.setCreatedAt(LocalDateTime.now());
        kb.setUpdatedAt(LocalDateTime.now());
        baseRepository.save(kb);
        return kb;
    }

    /**
     * 播种文档（指定文件类型版本）：走与真实上传一致的解析入库管线。
     */
    @Transactional
    public KnowledgeDtos.DocView seedDocument(String kbId, String fileName, String fileType, String content) {
        KnowledgeBaseEntity kb = require(kbId);
        byte[] bytes = content == null ? new byte[0] : content.getBytes(StandardCharsets.UTF_8);
        long parseStart = System.currentTimeMillis();
        KnowledgeDtos.ParsedContent parsed = parserRegistry.parse(fileName, fileType, bytes);
        long parseCostMs = System.currentTimeMillis() - parseStart;
        return ingestParsed(kb, fileName, parserRegistry.fileTypeOf(fileName, fileType),
                bytes.length, parsed, "seed", fileName, null, null, null, null, parseCostMs);
    }

    /**
     * 补齐缺失的向量（一期兼容方法）。
     *
     * <p>扫描全部 embedding 为空的切片，批量向量化后落库，
     * 并顺带同步到当前向量后端，保证历史数据也能被双路检索命中。</p>
     *
     * @return 补齐的切片数量
     */
    @Transactional
    public int backfillEmbeddings() {
        // 父块不参与向量化（T-KB-14），补齐时排除，避免把上下文块塞进向量库
        List<KnowledgeChunkEntity> pending = chunkRepository.findByEmbeddingIsNull().stream()
                .filter(chunk -> !"parent".equals(chunk.getChunkType()))
                .toList();
        if (pending.isEmpty()) {
            return 0;
        }
        List<String> texts = pending.stream()
                .map(chunk -> chunk.getContent() == null ? "" : chunk.getContent()).toList();
        List<double[]> vectors = embeddingClient.embedAll(texts);
        List<KnowledgeChunkEntity> saved = new ArrayList<>(pending.size());
        for (int i = 0; i < pending.size(); i++) {
            KnowledgeChunkEntity chunk = pending.get(i);
            if (i >= vectors.size()) {
                break;
            }
            chunk.setEmbedding(embeddingClient.toJson(vectors.get(i)));
            chunk.setEmbeddingDim(vectors.get(i).length);
            chunk.setVectorId(chunk.getId());
            chunk.setVectorSynced(false);
            saved.add(chunk);
        }
        chunkRepository.saveAll(saved);
        // 按知识库分组写入向量库，避免跨库混写
        Map<String, List<KnowledgeChunkEntity>> grouped = saved.stream()
                .collect(Collectors.groupingBy(KnowledgeChunkEntity::getKbId));
        for (Map.Entry<String, List<KnowledgeChunkEntity>> entry : grouped.entrySet()) {
            baseRepository.findById(entry.getKey()).ifPresent(kb -> {
                try {
                    vectorStoreRouter.write(kb, toEntries(entry.getValue()));
                    // 同步状态仅内存标记，不落库（vectorSynced 为 @Transient）
                    entry.getValue().forEach(chunk -> chunk.setVectorSynced(true));
                } catch (Exception e) {
                    log.warn("补齐向量后同步失败：kb={} 原因={}", kb.getId(), e.getMessage());
                }
            });
        }
        log.info("向量补齐完成：{} 条", saved.size());
        return saved.size();
    }

    /* ============================================================
     * 种子数据（一期保留）
     * ============================================================ */

    /**
     * 演示数据：健康检查时若知识库为空则播种两个示例库。
     *
     * <p>走与真实上传完全一致的分片与向量化口径，保证演示数据
     * 同样可被混合检索命中。</p>
     */
    @Transactional
    public void seed() {
        if (baseRepository.count() > 0) {
            return;
        }
        String actor = ActorContext.get();
        String owner = actor == null || actor.isBlank() ? "u-1" : actor;
        seedBase("kb-1", "人力制度库", "员工手册、考勤、假期与报销制度", owner, "人力资源部",
                "内部", "混合检索", "text-embedding-v3", 2);
        seedDocument("kb-1", "员工考勤制度.txt", "txt", """
                员工考勤制度

                一、工作时间
                公司实行标准工时制，工作日 9:00 至 18:00，午休 12:00 至 13:30。
                弹性上下班：到岗时间可在 8:30 至 9:30 之间浮动，不影响当日考勤。

                二、迟到早退
                每月累计迟到 3 次以内不扣绩效；超过 3 次每次扣减当月绩效 2%。
                迟到超过 60 分钟按半天事假计。

                三、请假
                事假需提前 1 个工作日申请；病假需提供二级以上医院证明。
                年假按司龄计算，满 1 年 5 天，满 5 年 10 天。

                四、出差与报销
                出差前需提交行程审批；差旅费按职级标准报销，超标部分自理。
                交通费凭票报销，住宿标准：一线城市 500 元/晚，其他城市 350 元/晚。
                """);
        seedBase("kb-2", "IT 运维手册", "系统部署、账号权限与故障处置规范", owner, "信息技术部",
                "公开", "关键词检索", "text-embedding-v3", 1);
        seedDocument("kb-2", "账号权限规范.txt", "txt", """
                账号权限规范

                一、账号开通
                新员工入职由所在部门在 IT 服务台提交申请，注明岗位与所需系统。
                IT 管理员在 1 个工作日内完成开通并邮件通知本人。

                二、权限最小化
                所有系统权限遵循最小必要原则，离职当日全部回收。
                特权账号（运维、数据库管理员）需双人复核，操作全程留痕。

                三、故障处置
                一级故障（核心系统不可用）15 分钟内响应，2 小时内恢复。
                二级故障（部分功能不可用）1 小时内响应，8 小时内恢复。
                所有故障均需在 3 个工作日内提交复盘报告。
                """);
        auditService.success("初始化知识库演示数据", "人力制度库 / IT 运维手册", "知识库", "系统初始化");
    }

    /* ============================================================
     * 视图转换与工具方法
     * ============================================================ */

    private KnowledgeBaseEntity require(String id) {
        return baseRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("知识库不存在：" + id));
    }

    /* ============================================================
     * 图片画廊（T-KB-13）
     * ============================================================ */

    /**
     * 图片列表：按知识库取图片切片，支持按描述 / OCR / 文档名关键词过滤。
     *
     * <p>过滤在内存完成：单库图片数量受入库上限约束（每文档最多十余张），
     * 无需为画廊单独建全文索引。</p>
     */
    @Transactional(readOnly = true)
    public List<KnowledgeDtos.ImageItem> listImages(String kbId, String keyword) {
        return listImages(kbId, keyword, null);
    }

    /**
     * 图片列表（T-KB-17）：支持关键词（描述 / OCR / 文档名）与来源文档过滤。
     *
     * <p>保留无分页列表形态以兼容既有调用；画廊分页与来源文档聚合走 {@link #listImagesPage}。</p>
     */
    @Transactional(readOnly = true)
    public List<KnowledgeDtos.ImageItem> listImages(String kbId, String keyword, String docId) {
        KnowledgeBaseEntity kb = require(kbId);
        if (!canRead(kb, ActorContext.get())) {
            throw new BizException(403, "无权访问该知识库");
        }
        String q = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        String doc = docId == null ? "" : docId.trim();
        return chunkRepository.findByKbIdAndChunkTypeOrderByDocIdAscSeqAsc(kbId, "image").stream()
                .filter(chunk -> doc.isEmpty() || doc.equals(chunk.getDocId()))
                .filter(chunk -> q.isEmpty() || contains(chunk.getImageDesc(), q)
                        || contains(chunk.getOcrText(), q) || contains(chunk.getDocName(), q))
                .map(this::toImageItem)
                .toList();
    }

    /**
     * 图片画廊分页（T-KB-17）：返回 items + total + 来源文档聚合。
     *
     * <p>来源文档聚合基于关键词过滤后的结果计算，便于在搜索条件内继续按文档收窄；
     * 分页在内存完成（单库图片数量受入库上限约束）。</p>
     */
    @Transactional(readOnly = true)
    public KnowledgeDtos.ImagePageView listImagesPage(String kbId, String keyword,
                                                      List<String> docIds, int page, int size) {
        KnowledgeBaseEntity kb = require(kbId);
        if (!canRead(kb, ActorContext.get())) {
            throw new BizException(403, "无权访问该知识库");
        }
        String q = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        List<KnowledgeChunkEntity> matched = chunkRepository
                .findByKbIdAndChunkTypeOrderByDocIdAscSeqAsc(kbId, "image").stream()
                .filter(chunk -> q.isEmpty() || contains(chunk.getImageDesc(), q)
                        || contains(chunk.getOcrText(), q) || contains(chunk.getDocName(), q))
                .toList();
        // 来源文档聚合：docId → 文档名 + 数量（按文档名排序）
        Map<String, long[]> counts = new LinkedHashMap<>();
        Map<String, String> names = new LinkedHashMap<>();
        for (KnowledgeChunkEntity chunk : matched) {
            String docId = chunk.getDocId();
            names.putIfAbsent(docId, chunk.getDocName() == null ? "—" : chunk.getDocName());
            counts.computeIfAbsent(docId, key -> new long[1])[0]++;
        }
        List<KnowledgeDtos.ImageDocFacet> facets = counts.entrySet().stream()
                .map(entry -> new KnowledgeDtos.ImageDocFacet(entry.getKey(),
                        names.get(entry.getKey()), entry.getValue()[0]))
                .sorted(Comparator.comparing(KnowledgeDtos.ImageDocFacet::docName,
                        Comparator.nullsLast(String::compareTo)))
                .toList();
        Set<String> selectedDocs = docIds == null ? Set.of()
                : docIds.stream().filter(id -> id != null && !id.isBlank())
                .collect(Collectors.toSet());
        List<KnowledgeChunkEntity> filtered = selectedDocs.isEmpty() ? matched
                : matched.stream().filter(chunk -> selectedDocs.contains(chunk.getDocId())).toList();
        int p = Math.max(1, page);
        int s = size <= 0 ? 12 : Math.min(100, size);
        int from = Math.min((p - 1) * s, filtered.size());
        int to = Math.min(from + s, filtered.size());
        List<KnowledgeDtos.ImageItem> items = filtered.subList(from, to).stream()
                .map(this::toImageItem).toList();
        return new KnowledgeDtos.ImagePageView(items, filtered.size(), p, s, facets);
    }

    private KnowledgeDtos.ImageItem toImageItem(KnowledgeChunkEntity chunk) {
        return new KnowledgeDtos.ImageItem(
                chunk.getId(), chunk.getDocId(), chunk.getDocName(), chunk.getSeq(),
                chunk.getPageFrom(), chunk.getImageDesc(), chunk.getOcrText(),
                chunk.getMediaUrl(), chunk.getMediaType(), chunk.getVersionNo());
    }

    /** 图片二进制（画廊与检索缩略图共用）：校验读权限与切片归属后再回读磁盘 */
    @Transactional(readOnly = true)
    public ImageBinary imageBinary(String kbId, String chunkId) {
        KnowledgeBaseEntity kb = require(kbId);
        if (!canRead(kb, ActorContext.get())) {
            throw new BizException(403, "无权访问该知识库");
        }
        KnowledgeChunkEntity chunk = chunkRepository.findById(chunkId)
                .filter(item -> kbId.equals(item.getKbId()))
                .filter(item -> item.getMediaUrl() != null && !item.getMediaUrl().isBlank())
                .orElseThrow(() -> BizException.notFound("图片不存在或已清理"));
        byte[] bytes = imageStore.read(chunk.getMediaUrl());
        if (bytes == null) {
            throw BizException.notFound("图片文件已不存在");
        }
        String mime = chunk.getMediaType() == null || chunk.getMediaType().isBlank()
                ? KnowledgeImageStore.contentTypeOf(KnowledgeImageStore.extOfPath(chunk.getMediaUrl()))
                : chunk.getMediaType();
        return new ImageBinary(bytes, mime);
    }

    /** 图片二进制载体 */
    public record ImageBinary(byte[] bytes, String mimeType) {
    }

    private boolean contains(String text, String lowerKeyword) {
        return text != null && text.toLowerCase(Locale.ROOT).contains(lowerKeyword);
    }

    private KnowledgeDtos.KbView toView(KnowledgeBaseEntity kb) {
        return toView(kb, false, null);
    }

    private KnowledgeDtos.KbView toView(KnowledgeBaseEntity kb, boolean favorite, String visitedAt) {
        return new KnowledgeDtos.KbView(
                kb.getId(), kb.getName(), kb.getDescription(), kb.getOwner(), kb.getDepartment(),
                kb.getVisibility(), kb.getRetrieval(), kb.getEmbeddingModel(),
                kb.getDocs(), kb.getChunks(), kb.isVectorized(), kb.getBoundAgents(),
                kb.getHitRate(), kb.getStatus(), fmt(kb.getUpdatedAt()),
                kb.getChunkStrategy(), kb.getChunkSize(), kb.getChunkOverlap(),
                // 三组扩展字段顺序与 DTO 定义严格对齐：后端、集合、密级、部门、角色、次数、时间
                kb.getVectorBackend(), kb.getVectorCollection(), kb.getSecretLevel(),
                kb.getAllowedDepartments(), kb.getAllowedRoles(),
                kb.getRetrieveCount(), kb.getHitCount(), fmt(kb.getLastRetrievedAt()),
                kb.isParentChild(),
                // T-KB-18：当前用户收藏与最近访问时间
                favorite, visitedAt);
    }

    private KnowledgeDtos.DocView toDocView(KnowledgeDocEntity doc) {
        return toDocView(doc, governanceService.tagsOfDoc(doc.getId()));
    }

    private KnowledgeDtos.DocView toDocView(KnowledgeDocEntity doc, List<KnowledgeDtos.TagView> tags) {
        return new KnowledgeDtos.DocView(
                doc.getId(), doc.getKbId(), doc.getFileName(), doc.getFileType(),
                doc.getSizeBytes(), doc.getStatus(), doc.getChunks(), fmt(doc.getUploadedAt()),
                doc.getErrorMessage(), doc.getSourceType(), doc.getSourceUri(),
                doc.getProgress(), doc.getParseCostMs(), doc.getVersionNo(),
                doc.getChunkStrategy(), doc.getEmbeddingModel(), fmt(doc.getParsedAt()),
                doc.getFolderId(), governanceService.metadataOf(doc), tags,
                isStalled(doc), currentStageOf(doc), stalledMinutesOf(doc));
    }

    /** 解析任务阶段文案：由状态与进度推导，供前端进度条展示 */
    private String stageOf(KnowledgeDocEntity doc) {
        if ("失败".equals(doc.getStatus())) {
            return "解析失败";
        }
        if ("待处理".equals(doc.getStatus())) {
            return "排队中";
        }
        if (doc.getProgress() >= 100) {
            return "写入完成";
        }
        if (doc.getProgress() >= 70) {
            return "向量化中";
        }
        if (doc.getProgress() > 0) {
            return "解析切分中";
        }
        return "处理中";
    }

    /**
     * 读权限判定：统一委托给 {@link KnowledgePermissionService}（T-M17-20）。
     * 返回 false 时列表隐藏、详情与检索拒绝。
     */
    private boolean canRead(KnowledgeBaseEntity kb, String actor) {
        return permissionService.canRead(kb, actor);
    }

    /** 写权限：负责人与管理员 */
    private boolean canWrite(KnowledgeBaseEntity kb, String actor) {
        return permissionService.canManage(kb, actor);
    }

    /** 操作人在 JWT 链路里是姓名、在开发态可能是 ID，按姓名与 ID 双路解析用户 */
    private java.util.Optional<UserEntity> resolveUser(String actor) {        return userRepository.findFirstByName(actor).or(() -> userRepository.findById(actor));
    }

    private String roleOf(String actor) {
        if (actor == null || actor.isBlank()) {
            return "";
        }
        return resolveUser(actor).map(UserEntity::getRole).orElse("");
    }

    private String departmentOf(String actor) {
        if (actor == null || actor.isBlank()) {
            return "";
        }
        return resolveUser(actor)
                .map(UserEntity::getDepartment)
                .orElse("");
    }

    private int normalizeTopK(int topK) {
        return topK <= 0 ? 5 : Math.min(20, topK);
    }

    private static List<String> ids(List<KnowledgeBaseEntity> bases) {
        return bases.stream().map(KnowledgeBaseEntity::getId).toList();
    }

    private static String fmt(LocalDateTime time) {
        return time == null ? "" : time.format(TIME_FMT);
    }

    private static String defaultIfBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String truncateName(String name) {
        String safe = name == null || name.isBlank() ? "未命名文档" : name.trim();
        return safe.length() <= 80 ? safe : safe.substring(0, 80);
    }

    /** 文件名补扩展名：名称已带该扩展名时不重复追加，避免出现 xxx.md.md */
    private static String nameWithExt(String base, String ext) {
        String name = truncateName(base);
        if (ext == null || ext.isBlank() || name.toLowerCase().endsWith("." + ext.toLowerCase())) {
            return name;
        }
        return name + "." + ext;
    }

    /** 从路径中取文件名：兼容 / 与 \ 两种分隔符 */
    private static String fileNameOf(String path) {
        if (path == null || path.isBlank()) {
            return "未命名文档.txt";
        }
        String normalized = path.replace('\\', '/');
        int index = normalized.lastIndexOf('/');
        String name = index >= 0 ? normalized.substring(index + 1) : normalized;
        return name.isBlank() ? "未命名文档.txt" : name;
    }

    /** 从路径中取扩展名；无扩展名按 txt 处理（与解析器默认口径一致） */
    private static String extOf(String path) {
        String name = fileNameOf(path);
        int dot = name.lastIndexOf('.');
        return dot < 0 || dot == name.length() - 1
                ? "txt" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /** 检索耗时与后端信息载体 */
    private record SearchOutcome(List<KnowledgeDtos.HitView> hits,
                                 List<KnowledgeDtos.HitView> beforeRerank,
                                 int scanned, String backend, List<String> engines) {
    }

    /**
     * 混合打分载体：同一片段可能同时被两路引擎命中。
     *
     * <p>final 分 = 关键词分 × w + 向量分 × (1-w)；只有一路命中时，
     * 用 0 补齐另一路，权重仍按配置生效，便于测试台观察单路贡献。</p>
     */
    private static final class Mixed {
        private KnowledgeDtos.HitView base;
        private double keywordScore;
        private double vectorScore;

        private Mixed(KnowledgeDtos.HitView base) {
            this.base = base;
        }

        private KnowledgeDtos.HitView fuse(double keywordWeight) {
            double mixed = keywordScore * keywordWeight + vectorScore * (1 - keywordWeight);
            // 只被一路命中时，避免加权后分数被腰斩：按命中路的原始分校准
            if (keywordScore == 0 || vectorScore == 0) {
                mixed = Math.max(keywordScore, vectorScore) * (0.6 + 0.4 * Math.max(keywordWeight,
                        keywordScore == 0 ? 1 - keywordWeight : keywordWeight));
            }
            double score = Math.round(Math.min(0.99, mixed) * 1000) / 1000.0;
            return new KnowledgeDtos.HitView(
                    base.kbId(), base.kbName(), base.docId(), base.docName(),
                    base.chunkNo(), score, base.text(), base.chunkId(),
                    base.pageFrom(), base.pageTo(), base.headingPath(),
                    base.charStart(), base.charEnd(), base.sourceUri(), base.sourceType(),
                    base.metadata(), base.mediaUrl(), base.parentContent());
        }
    }
}

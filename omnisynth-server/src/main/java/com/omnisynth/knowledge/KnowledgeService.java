package com.omnisynth.knowledge;

import com.omnisynth.audit.AuditService;
import com.omnisynth.auth.UserEntity;
import com.omnisynth.auth.UserRepository;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.config.OmniProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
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
 * 知识库服务（P2-B）。
 *
 * <p>职责边界：</p>
 * <ul>
 *   <li>知识库生命周期：新建、列表、详情、删除；</li>
 *   <li>文档入库：文本内容 → 固定窗口切分 → 关键词抽取 → 切片落库；</li>
 *   <li>检索编排：按可见性校验权限，调用检索引擎（关键词 / 向量）并合并结果；</li>
 *   <li>运行引擎支持：提供不做页面权限过滤的 {@link #retrieveForRuntime}，
 *       供 knowledge / agent / model 节点在后台线程调用。</li>
 * </ul>
 *
 * <p>权限口径：公开 = 所有人；内部 = 登录用户；机密 = 负责人、管理员、审计员。
 * 机密库的检索会写入审计日志，满足数据分级治理要求。</p>
 */
@Service
public class KnowledgeService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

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
    private final KnowledgeIngestWorker ingestWorker;
    private final DocumentTextExtractor textExtractor;
    private final com.omnisynth.common.TenantScope tenantScope;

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
                            KnowledgeIngestWorker ingestWorker,
                            DocumentTextExtractor textExtractor,
                            com.omnisynth.common.TenantScope tenantScope) {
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
        this.ingestWorker = ingestWorker;
        this.textExtractor = textExtractor;
        this.tenantScope = tenantScope;
    }

    /* ============================================================
     * 知识库管理
     * ============================================================ */

    /** 知识库列表：按租户隔离，再按可见性过滤，机密库仅对授权角色展示 */
    @Transactional(readOnly = true)
    public List<KnowledgeDtos.KbView> list() {
        String actor = ActorContext.get();
        return baseRepository.findAllByOrderByUpdatedAtDesc().stream()
                .filter(kb -> tenantScope.canAccess(kb.getTenantId()))
                .filter(kb -> canRead(kb, actor))
                .map(this::toView)
                .toList();
    }

    /** 知识库详情 */
    @Transactional(readOnly = true)
    public KnowledgeDtos.KbView detail(String id) {
        KnowledgeBaseEntity kb = require(id);
        if (!canRead(kb, ActorContext.get())) {
            throw new BizException(403, "无权访问该知识库");
        }
        return toView(kb);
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
     * 删除知识库：仅负责人或管理员可删除，文档与切片级联清理。
     *
     * <p>删除属于不可恢复动作，必须留痕。</p>
     */
    @Transactional
    public void delete(String id) {
        KnowledgeBaseEntity kb = require(id);
        String actor = ActorContext.get();
        if (!actor.equals(kb.getOwner()) && !"admin".equals(roleOf(actor))) {
            throw new BizException(403, "只能删除自己负责的知识库");
        }
        chunkRepository.deleteByKbId(id);
        docRepository.deleteByKbId(id);
        baseRepository.delete(kb);
        auditService.success("删除知识库", kb.getName(), "知识库",
                "级联删除 " + kb.getDocs() + " 篇文档 / " + kb.getChunks() + " 个切片");
    }

    /* ============================================================
     * 文档入库
     * ============================================================ */

    /** 文档列表 */
    @Transactional(readOnly = true)
    public List<KnowledgeDtos.DocView> listDocuments(String kbId) {
        KnowledgeBaseEntity kb = require(kbId);
        if (!canRead(kb, ActorContext.get())) {
            throw new BizException(403, "无权访问该知识库");
        }
        return docRepository.findByKbIdOrderByUploadedAtDesc(kbId).stream().map(this::toDocView).toList();
    }

    /**
     * 上传文档：先落「处理中」记录，再提交异步入库任务。
     *
     * <p>演示环境面向 UTF-8 文本 / Markdown；PDF、Word 等二进制格式
     * 需接入解析服务后转换为文本再进入本方法。切分、关键词抽取与向量化
     * 由 {@link KnowledgeIngestWorker} 在独立线程池异步完成，
     * 上传接口因此可以快速返回，不阻塞页面。</p>
     *
     * <p>异步任务在事务提交（afterCommit）后投递，避免工作线程读不到
     * 尚未提交的文档记录。</p>
     */
    @Transactional
    public KnowledgeDtos.DocView uploadDocument(String kbId, KnowledgeDtos.DocUploadRequest request) {
        KnowledgeBaseEntity kb = require(kbId);
        String actor = ActorContext.get();
        if (!canWrite(kb, actor)) {
            throw new BizException(403, "无权向该知识库上传文档");
        }
        String fileName = defaultIfBlank(request.fileName(), "未命名文档.txt").trim();
        String fileType = defaultIfBlank(request.fileType(), extensionOf(fileName));
        // content 支持「base64:」前缀传入 PDF / DOCX 二进制，由抽取器转成文本
        String raw = request.content();
        byte[] binary = raw.startsWith("base64:")
                ? java.util.Base64.getMimeDecoder().decode(raw.substring(7))
                : raw.getBytes(StandardCharsets.UTF_8);
        String content = textProcessor.normalize(textExtractor.extract(fileName, fileType, binary));
        if (content.isBlank()) {
            throw BizException.badRequest("文档内容不能为空");
        }
        long size = binary.length;

        KnowledgeDocEntity doc = new KnowledgeDocEntity();
        doc.setId(Ids.next("doc"));
        doc.setKbId(kbId);
        doc.setFileName(fileName);
        doc.setFileType(fileType);
        doc.setSizeBytes(size);
        // 切分与向量化在后台完成，接口先返回「处理中」
        doc.setStatus("处理中");
        doc.setChunks(0);
        doc.setUploadedAt(LocalDateTime.now());
        docRepository.save(doc);

        // 文档数即时 +1，切片数由后台任务完成后回写
        kb.setDocs(kb.getDocs() + 1);
        kb.setUpdatedAt(LocalDateTime.now());
        baseRepository.save(kb);

        scheduleIngest(doc.getId(), kbId, content);

        auditService.success("上传知识文档", kb.getName(), "知识库",
                fileName + " · 已提交异步入库");
        return toDocView(doc);
    }

    /**
     * 事务提交后投递异步入库任务。
     *
     * <p>若当前没有事务（理论上不会发生），直接投递，保证任务不丢失。</p>
     */
    private void scheduleIngest(String docId, String kbId, String content) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    ingestWorker.ingestAsync(docId, kbId, content);
                }
            });
        } else {
            ingestWorker.ingestAsync(docId, kbId, content);
        }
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
        SearchOutcome outcome = doSearch(targets, query, topK);
        // 命中率按 EWMA 平滑更新：有命中记 100，无命中记 0，避免单次噪声导致抖动
        for (KnowledgeBaseEntity kb : targets) {
            boolean hit = outcome.hits.stream().anyMatch(h -> h.kbId().equals(kb.getId()));
            kb.setHitRate(Math.round((kb.getHitRate() * 0.9 + (hit ? 100 : 0) * 0.1) * 10) / 10.0);
            baseRepository.save(kb);
        }
        auditService.success("知识库检索", "检索测试", "知识库",
                "问题：" + query + " · 命中 " + outcome.hits.size() + " 条");
        return new KnowledgeDtos.RetrieveResponse(query, ids(targets), outcome.hits,
                (int) (System.currentTimeMillis() - start), outcome.scanned, outcome.scanned);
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
        return doSearch(targets, query.trim(), normalizeTopK(topK)).hits;
    }

    /** 检索核心：逐个知识库调用可用引擎，按切片去重合并，取相似度最高的版本 */
    private SearchOutcome doSearch(List<KnowledgeBaseEntity> targets, String query, int topK) {
        if (query.isBlank() || targets.isEmpty()) {
            return new SearchOutcome(List.of(), 0);
        }
        // 按「切片 ID」去重，混合检索时关键词与向量命中同一片段只保留最高分
        Map<String, KnowledgeDtos.HitView> merged = new LinkedHashMap<>();
        int scanned = 0;
        for (KnowledgeBaseEntity kb : targets) {
            List<KnowledgeChunkEntity> chunks = chunkRepository.findByKbId(kb.getId());
            scanned += chunks.size();
            if (chunks.isEmpty()) {
                continue;
            }
            // 向量引擎是否可用：用于「向量检索」知识库的降级判断
            boolean vectorAvailable = engines.stream()
                    .anyMatch(engine -> "vector".equals(engine.mode()) && engine.available());
            for (RetrievalEngine engine : engines) {
                if (!engine.available() || !engineWanted(kb, engine, vectorAvailable)) {
                    continue;
                }
                for (KnowledgeDtos.HitView hit : engine.search(kb, chunks, query, topK)) {
                    String key = hit.kbId() + "|" + hit.docId() + "|" + hit.chunkNo();
                    KnowledgeDtos.HitView existing = merged.get(key);
                    if (existing == null || hit.similarity() > existing.similarity()) {
                        merged.put(key, hit);
                    }
                }
            }
        }
        List<KnowledgeDtos.HitView> hits = new ArrayList<>(merged.values());
        hits.sort(Comparator.comparingDouble(KnowledgeDtos.HitView::similarity).reversed());
        // 合并后先交给重排器：保留更相关的前 topK，而不是单纯看相似度
        return new SearchOutcome(reranker.rerank(query, hits, topK), scanned);
    }

    /**
     * 判断某个引擎是否参与该知识库的检索。
     *
     * <p>「关键词检索」只走关键词引擎；「向量检索」优先向量引擎，
     * 向量不可用（未开启或尚未向量化）时自动降级关键词，保证可演示；
     * 「混合检索」两路都参与并合并去重。</p>
     */
    private boolean engineWanted(KnowledgeBaseEntity kb, RetrievalEngine engine, boolean vectorAvailable) {
        String retrieval = kb.getRetrieval() == null ? "混合检索" : kb.getRetrieval();
        if ("关键词检索".equals(retrieval)) {
            return "keyword".equals(engine.mode());
        }
        if ("向量检索".equals(retrieval)) {
            if ("vector".equals(engine.mode())) {
                return true;
            }
            return !vectorAvailable && "keyword".equals(engine.mode());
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
     * 种子数据辅助（DataInitializer 调用）
     * ============================================================ */

    /**
     * 直接创建知识库（指定负责人与部门，跳过审计）。
     *
     * <p>供种子数据使用，保证演示环境有可检索的初始知识资产。</p>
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
        kb.setBoundAgents(boundAgents);
        kb.setStatus("启用");
        kb.setTenantId(tenantScope.currentTenantId());
        kb.setCreatedAt(LocalDateTime.now());
        kb.setUpdatedAt(LocalDateTime.now());
        baseRepository.save(kb);
        return kb;
    }

    /**
     * 种子文档入库：同步切分并直接计算向量。
     *
     * <p>种子数据只在空库启动时写入，数据量有限，同步执行可以保证
     * 启动完成后即可检索到带向量的完整知识资产。</p>
     */
    @Transactional
    public void seedDocument(String kbId, String fileName, String fileType, String content) {
        KnowledgeBaseEntity kb = require(kbId);
        String normalized = textProcessor.normalize(content);
        List<String> pieces = textProcessor.split(normalized);
        List<double[]> vectors = embeddingClient.embedAll(pieces);

        KnowledgeDocEntity doc = new KnowledgeDocEntity();
        doc.setId(Ids.next("doc"));
        doc.setKbId(kbId);
        doc.setFileName(fileName);
        doc.setFileType(fileType);
        doc.setSizeBytes(normalized.getBytes(StandardCharsets.UTF_8).length);
        doc.setStatus("已完成");
        doc.setChunks(pieces.size());
        doc.setUploadedAt(LocalDateTime.now());
        docRepository.save(doc);

        List<KnowledgeChunkEntity> chunks = new ArrayList<>();
        int seq = 1;
        for (int i = 0; i < pieces.size(); i++) {
            String piece = pieces.get(i);
            KnowledgeChunkEntity chunk = new KnowledgeChunkEntity();
            chunk.setId(Ids.next("chk"));
            chunk.setKbId(kbId);
            chunk.setDocId(doc.getId());
            chunk.setDocName(fileName);
            chunk.setSeq(seq++);
            chunk.setContent(piece);
            chunk.setKeywords(textProcessor.keywords(piece));
            chunk.setEmbedding(embeddingClient.toJson(vectors.get(i)));
            chunks.add(chunk);
        }
        chunkRepository.saveAll(chunks);

        kb.setDocs(kb.getDocs() + 1);
        kb.setChunks(kb.getChunks() + chunks.size());
        kb.setVectorized(isVectorized(kb));
        kb.setUpdatedAt(LocalDateTime.now());
        baseRepository.save(kb);
    }

    /* ============================================================
     * 数据补齐
     * ============================================================ */

    /**
     * 为历史切片补齐向量（幂等）。
     *
     * <p>二期增强上线前写入的切片没有 {@code embedding} 字段，
     * 启动时统一补齐，保证向量检索对存量数据同样生效。
     * 已经向量化的切片不会被重复计算。</p>
     *
     * @return 本次补齐的切片数量
     */
    public int backfillEmbeddings() {
        List<KnowledgeChunkEntity> pending = chunkRepository.findAll().stream()
                .filter(chunk -> chunk.getEmbedding() == null || chunk.getEmbedding().isBlank())
                .toList();
        if (pending.isEmpty()) {
            return 0;
        }
        List<String> texts = pending.stream()
                .map(chunk -> chunk.getContent() == null ? "" : chunk.getContent())
                .toList();
        List<double[]> vectors = embeddingClient.embedAll(texts);
        for (int i = 0; i < pending.size(); i++) {
            pending.get(i).setEmbedding(embeddingClient.toJson(vectors.get(i)));
        }
        chunkRepository.saveAll(pending);

        // 同步知识库的向量化标记，前端指标卡与详情页据此展示进度
        Set<String> kbIds = pending.stream().map(KnowledgeChunkEntity::getKbId).collect(Collectors.toSet());
        for (String kbId : kbIds) {
            baseRepository.findById(kbId).ifPresent(kb -> {
                kb.setVectorized(isVectorized(kb));
                kb.setUpdatedAt(LocalDateTime.now());
                baseRepository.save(kb);
            });
        }
        return pending.size();
    }

    /* ============================================================
     * 内部工具
     * ============================================================ */

    private KnowledgeBaseEntity require(String id) {
        return baseRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("知识库不存在：" + id));
    }

    private boolean isVectorized(KnowledgeBaseEntity kb) {
        return kb.getChunks() > 0
                && kb.getEmbeddingModel() != null
                && !kb.getEmbeddingModel().isBlank()
                && !"关键词检索".equals(kb.getRetrieval());
    }

    /** 读权限：公开 / 内部放行，机密仅负责人、管理员、审计员与系统 */
    private boolean canRead(KnowledgeBaseEntity kb, String actor) {
        if (!"机密".equals(kb.getVisibility())) {
            return true;
        }
        if (actor == null || actor.isBlank() || "系统".equals(actor) || actor.equals(kb.getOwner())) {
            return true;
        }
        String role = roleOf(actor);
        return "admin".equals(role) || "auditor".equals(role);
    }

    /** 写权限：负责人、管理员与系统可上传文档 */
    private boolean canWrite(KnowledgeBaseEntity kb, String actor) {
        if (actor == null || actor.isBlank() || "系统".equals(actor) || actor.equals(kb.getOwner())) {
            return true;
        }
        return "admin".equals(roleOf(actor));
    }

    private String roleOf(String actor) {
        return userRepository.findFirstByName(actor).map(UserEntity::getRole).orElse("");
    }

    private String departmentOf(String actor) {
        return userRepository.findFirstByName(actor).map(UserEntity::getDepartment).orElse("办公室");
    }

    private int normalizeTopK(Integer topK) {
        int max = Math.max(1, properties.getKnowledge().getMaxTopK());
        int value = topK == null ? properties.getKnowledge().getDefaultTopK() : topK;
        return Math.min(max, Math.max(1, value));
    }

    private List<String> ids(List<KnowledgeBaseEntity> targets) {
        return targets.stream().map(KnowledgeBaseEntity::getId).toList();
    }

    private KnowledgeDtos.KbView toView(KnowledgeBaseEntity kb) {
        return new KnowledgeDtos.KbView(
                kb.getId(), kb.getName(), kb.getDescription(), kb.getOwner(), kb.getDepartment(),
                kb.getVisibility(), kb.getRetrieval(), kb.getEmbeddingModel(),
                kb.getDocs(), kb.getChunks(), kb.isVectorized(), kb.getBoundAgents(),
                kb.getHitRate(), kb.getStatus(),
                kb.getUpdatedAt() == null ? "" : kb.getUpdatedAt().format(TIME_FMT));
    }

    private KnowledgeDtos.DocView toDocView(KnowledgeDocEntity doc) {
        return new KnowledgeDtos.DocView(
                doc.getId(), doc.getKbId(), doc.getFileName(), doc.getFileType(),
                doc.getSizeBytes(), doc.getStatus(), doc.getChunks(),
                doc.getUploadedAt() == null ? "" : doc.getUploadedAt().format(TIME_FMT),
                doc.getErrorMessage());
    }

    private String defaultIfBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private String extensionOf(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot >= 0 && dot < fileName.length() - 1 ? fileName.substring(dot + 1).toLowerCase(Locale.ROOT) : "txt";
    }

    /** 检索内部结果载体：命中列表与扫描切片数 */
    private record SearchOutcome(List<KnowledgeDtos.HitView> hits, int scanned) {
    }
}

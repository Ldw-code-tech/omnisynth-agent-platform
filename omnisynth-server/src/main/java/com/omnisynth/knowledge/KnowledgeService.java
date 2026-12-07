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

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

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

    public KnowledgeService(KnowledgeBaseRepository baseRepository,
                            KnowledgeDocRepository docRepository,
                            KnowledgeChunkRepository chunkRepository,
                            UserRepository userRepository,
                            AuditService auditService,
                            OmniProperties properties,
                            List<RetrievalEngine> engines) {
        this.baseRepository = baseRepository;
        this.docRepository = docRepository;
        this.chunkRepository = chunkRepository;
        this.userRepository = userRepository;
        this.auditService = auditService;
        this.properties = properties;
        this.engines = engines;
    }

    /* ============================================================
     * 知识库管理
     * ============================================================ */

    /** 知识库列表：按可见性过滤，机密库仅对授权角色展示 */
    @Transactional(readOnly = true)
    public List<KnowledgeDtos.KbView> list() {
        String actor = ActorContext.get();
        return baseRepository.findAllByOrderByUpdatedAtDesc().stream()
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
        kb.setTenantId("t-1");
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
     * 上传文档：文本内容入库并立即切分。
     *
     * <p>演示环境面向 UTF-8 文本 / Markdown；PDF、Word 等二进制格式
     * 需接入解析服务后再进入本方法。切分采用固定窗口 + 重叠，
     * 重叠保证跨窗口的句子不被割裂。</p>
     */
    @Transactional
    public KnowledgeDtos.DocView uploadDocument(String kbId, KnowledgeDtos.DocUploadRequest request) {
        KnowledgeBaseEntity kb = require(kbId);
        String actor = ActorContext.get();
        if (!canWrite(kb, actor)) {
            throw new BizException(403, "无权向该知识库上传文档");
        }
        String content = normalize(request.content());
        if (content.isBlank()) {
            throw BizException.badRequest("文档内容不能为空");
        }

        String fileName = defaultIfBlank(request.fileName(), "未命名文档.txt").trim();
        String fileType = defaultIfBlank(request.fileType(), extensionOf(fileName));
        long size = content.getBytes(StandardCharsets.UTF_8).length;

        KnowledgeDocEntity doc = new KnowledgeDocEntity();
        doc.setId(Ids.next("doc"));
        doc.setKbId(kbId);
        doc.setFileName(fileName);
        doc.setFileType(fileType);
        doc.setSizeBytes(size);
        doc.setStatus("已完成");
        doc.setUploadedAt(LocalDateTime.now());

        List<String> pieces = splitChunks(content);
        List<KnowledgeChunkEntity> chunks = new ArrayList<>();
        int seq = 1;
        for (String piece : pieces) {
            KnowledgeChunkEntity chunk = new KnowledgeChunkEntity();
            chunk.setId(Ids.next("chk"));
            chunk.setKbId(kbId);
            chunk.setDocId(doc.getId());
            chunk.setDocName(fileName);
            chunk.setSeq(seq++);
            chunk.setContent(piece);
            chunk.setKeywords(extractKeywords(piece));
            chunks.add(chunk);
        }
        doc.setChunks(chunks.size());
        docRepository.save(doc);
        chunkRepository.saveAll(chunks);

        // 更新知识库统计：文档数、切片数、向量化状态与更新时间
        kb.setDocs(kb.getDocs() + 1);
        kb.setChunks(kb.getChunks() + chunks.size());
        kb.setVectorized(isVectorized(kb));
        kb.setUpdatedAt(LocalDateTime.now());
        baseRepository.save(kb);

        auditService.success("上传知识文档", kb.getName(), "知识库",
                fileName + " · " + chunks.size() + " 个切片");
        return toDocView(doc);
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
            for (RetrievalEngine engine : engines) {
                if (!engine.available()) {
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
        if (hits.size() > topK) {
            hits = hits.subList(0, topK);
        }
        return new SearchOutcome(hits, scanned);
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
        kb.setTenantId("t-1");
        kb.setCreatedAt(LocalDateTime.now());
        kb.setUpdatedAt(LocalDateTime.now());
        baseRepository.save(kb);
        return kb;
    }

    /** 种子文档入库：复用正式切分逻辑，保证检索效果与页面一致 */
    @Transactional
    public void seedDocument(String kbId, String fileName, String fileType, String content) {
        KnowledgeBaseEntity kb = require(kbId);
        String normalized = normalize(content);
        List<String> pieces = splitChunks(normalized);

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
        for (String piece : pieces) {
            KnowledgeChunkEntity chunk = new KnowledgeChunkEntity();
            chunk.setId(Ids.next("chk"));
            chunk.setKbId(kbId);
            chunk.setDocId(doc.getId());
            chunk.setDocName(fileName);
            chunk.setSeq(seq++);
            chunk.setContent(piece);
            chunk.setKeywords(extractKeywords(piece));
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
     * 内部工具
     * ============================================================ */

    private KnowledgeBaseEntity require(String id) {
        return baseRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("知识库不存在：" + id));
    }

    /** 固定窗口切分：窗口默认 300 字，重叠 60 字，避免跨窗句子被割裂 */
    private List<String> splitChunks(String content) {
        int size = Math.max(80, properties.getKnowledge().getChunkSize());
        int overlap = Math.min(size / 2, Math.max(0, properties.getKnowledge().getChunkOverlap()));
        int step = Math.max(1, size - overlap);
        List<String> pieces = new ArrayList<>();
        int index = 0;
        while (index < content.length()) {
            int end = Math.min(content.length(), index + size);
            String piece = content.substring(index, end).trim();
            if (!piece.isBlank()) {
                pieces.add(piece);
            }
            if (end >= content.length()) {
                break;
            }
            index += step;
        }
        return pieces;
    }

    /** 关键词抽取：复用检索引擎分词，取词频最高的前 10 个词，逗号分隔 */
    private String extractKeywords(String content) {
        List<String> tokenized = KeywordRetriever.tokenize(content);
        Map<String, Integer> freq = new LinkedHashMap<>();
        for (String term : tokenized) {
            freq.merge(term, 1, Integer::sum);
        }
        return freq.entrySet().stream()
                .sorted((a, b) -> Integer.compare(b.getValue(), a.getValue()))
                .limit(10)
                .map(Map.Entry::getKey)
                .reduce((a, b) -> a + "," + b)
                .orElse("");
    }

    /** 清理多余空白：保留段落分隔，统一换行 */
    private String normalize(String content) {
        if (content == null) {
            return "";
        }
        return content.replace("\r\n", "\n")
                .replaceAll("[ \\t]+", " ")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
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
                doc.getUploadedAt() == null ? "" : doc.getUploadedAt().format(TIME_FMT));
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

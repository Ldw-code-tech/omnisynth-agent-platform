package com.omnisynth.knowledge;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.knowledge.vector.VectorStore;
import com.omnisynth.knowledge.vector.VectorStoreRouter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * 知识切片编辑服务（T-KB-07）：分块编辑、版本快照、回滚。
 *
 * <p>设计要点：</p>
 * <ul>
 *   <li><b>乐观锁</b>：编辑请求必须带 expectedVersion，与切片当前版本不一致返回 409，
 *       避免两个人同时编辑同一块时后写覆盖先写；</li>
 *   <li><b>只增不改的版本历史</b>：每次编辑/回滚都生成新版本快照，历史永久可查；</li>
 *   <li><b>索引随内容更新</b>：编辑后重算关键词、词频并增量重嵌入，保证检索命中新内容；
 *       向量化失败只记日志并保留编辑内容（不回滚正文），由存量迁移任务兜底补齐。</li>
 * </ul>
 */
@Service
public class KnowledgeChunkEditService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeChunkEditService.class);
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final KnowledgeChunkRepository chunkRepository;
    private final KnowledgeChunkVersionRepository versionRepository;
    private final KnowledgeBaseRepository baseRepository;
    private final KnowledgeDocRepository docRepository;
    private final KnowledgePermissionService permissionService;
    private final KnowledgeTextProcessor textProcessor;
    private final EmbeddingClient embeddingClient;
    private final VectorStoreRouter vectorStoreRouter;
    private final AuditService auditService;

    public KnowledgeChunkEditService(KnowledgeChunkRepository chunkRepository,
                                     KnowledgeChunkVersionRepository versionRepository,
                                     KnowledgeBaseRepository baseRepository,
                                     KnowledgeDocRepository docRepository,
                                     KnowledgePermissionService permissionService,
                                     KnowledgeTextProcessor textProcessor,
                                     EmbeddingClient embeddingClient,
                                     VectorStoreRouter vectorStoreRouter,
                                     AuditService auditService) {
        this.chunkRepository = chunkRepository;
        this.versionRepository = versionRepository;
        this.baseRepository = baseRepository;
        this.docRepository = docRepository;
        this.permissionService = permissionService;
        this.textProcessor = textProcessor;
        this.embeddingClient = embeddingClient;
        this.vectorStoreRouter = vectorStoreRouter;
        this.auditService = auditService;
    }

    /* ============================================================
     * 查询
     * ============================================================ */

    /** 文档切片列表：按序号升序，供前端分块编辑区展示 */
    @Transactional(readOnly = true)
    public List<KnowledgeDtos.ChunkView> listChunks(String kbId, String docId) {
        KnowledgeBaseEntity kb = requireKb(kbId);
        if (!permissionService.canRead(kb, ActorContext.get())) {
            throw new BizException(403, "无权访问该知识库");
        }
        KnowledgeDocEntity doc = docRepository.findById(docId)
                .filter(entity -> kbId.equals(entity.getKbId()))
                .orElseThrow(() -> BizException.notFound("文档不存在：" + docId));
        return chunkRepository.findByDocIdOrderBySeqAsc(doc.getId()).stream()
                .map(this::toView)
                .toList();
    }

    /** 单个切片详情：供内置 MCP 工具 kb_get_chunk 按切片 ID 取回正文与溯源信息 */
    @Transactional(readOnly = true)
    public KnowledgeDtos.ChunkView chunk(String chunkId) {
        KnowledgeChunkEntity chunk = requireChunk(chunkId);
        KnowledgeBaseEntity kb = requireKb(chunk.getKbId());
        if (!permissionService.canRead(kb, ActorContext.get())) {
            throw new BizException(403, "无权访问该知识库");
        }
        return toView(chunk);
    }

    /** 切片历史版本：新版本在前；从未编辑过的切片返回当前内容作为 v1 */
    @Transactional(readOnly = true)
    public List<KnowledgeDtos.ChunkVersionView> versions(String chunkId) {
        KnowledgeChunkEntity chunk = requireChunk(chunkId);
        KnowledgeBaseEntity kb = requireKb(chunk.getKbId());
        if (!permissionService.canRead(kb, ActorContext.get())) {
            throw new BizException(403, "无权访问该知识库");
        }
        List<KnowledgeChunkVersionEntity> snapshots =
                versionRepository.findByChunkIdOrderByVersionNoDesc(chunkId);
        if (snapshots.isEmpty()) {
            List<KnowledgeDtos.ChunkVersionView> single = new ArrayList<>(1);
            single.add(new KnowledgeDtos.ChunkVersionView(chunk.getVersionNo(),
                    chunk.getContent(), null, ""));
            return single;
        }
        return snapshots.stream()
                .map(item -> new KnowledgeDtos.ChunkVersionView(item.getVersionNo(), item.getContent(),
                        item.getEditor(), fmt(item.getCreatedAt())))
                .toList();
    }

    /* ============================================================
     * 编辑 / 回滚
     * ============================================================ */

    /** 编辑切片：校验乐观锁 → 留存旧版本 → 写入新内容 → 重算关键词/词频 → 增量重嵌入 */
    @Transactional
    public KnowledgeDtos.ChunkView updateChunk(String chunkId, KnowledgeDtos.ChunkUpdateRequest request) {
        KnowledgeChunkEntity chunk = requireChunk(chunkId);
        KnowledgeBaseEntity kb = requireKb(chunk.getKbId());
        String actor = ActorContext.get();
        if (!permissionService.canManage(kb, actor)) {
            throw new BizException(403, "无权编辑该知识库的切片");
        }
        String content = request.content() == null ? "" : request.content().trim();
        if (content.isEmpty()) {
            throw BizException.badRequest("切片内容不能为空");
        }
        if (request.expectedVersion() == null) {
            throw BizException.badRequest("缺少 expectedVersion，无法校验并发冲突");
        }
        if (request.expectedVersion() != chunk.getVersionNo()) {
            throw BizException.conflict("切片已被他人修改（当前 v" + chunk.getVersionNo()
                    + "，你基于 v" + request.expectedVersion() + "），请刷新后重试");
        }
        if (content.equals(chunk.getContent())) {
            // 内容未变化：不产生新版本，避免无意义的版本膨胀
            return toView(chunk);
        }
        int oldVersion = chunk.getVersionNo();
        ensureSnapshot(chunk, oldVersion, chunk.getContent(), null);
        int newVersion = oldVersion + 1;
        chunk.setContent(content);
        chunk.setVersionNo(newVersion);
        refreshIndexFields(chunk, kb, content);
        chunkRepository.save(chunk);
        saveVersion(chunkId, newVersion, content, actor);
        syncVector(chunk, kb);
        auditService.success("编辑知识切片", docNameOf(chunk), "知识库",
                "切片 #" + chunk.getSeq() + " v" + oldVersion + " → v" + newVersion);
        return toView(chunk);
    }

    /** 回滚切片到指定历史版本：生成新版本（不回退版本号），旧版本内容完整保留 */
    @Transactional
    public KnowledgeDtos.ChunkView rollback(String chunkId, KnowledgeDtos.ChunkRollbackRequest request) {
        KnowledgeChunkEntity chunk = requireChunk(chunkId);
        KnowledgeBaseEntity kb = requireKb(chunk.getKbId());
        String actor = ActorContext.get();
        if (!permissionService.canManage(kb, actor)) {
            throw new BizException(403, "无权回滚该知识库的切片");
        }
        if (request == null || request.targetVersion() == null) {
            throw BizException.badRequest("缺少目标版本 targetVersion");
        }
        if (request.expectedVersion() != null && request.expectedVersion() != chunk.getVersionNo()) {
            throw BizException.conflict("切片已被他人修改（当前 v" + chunk.getVersionNo()
                    + "，你基于 v" + request.expectedVersion() + "），请刷新后重试");
        }
        int targetVersion = request.targetVersion();
        if (targetVersion == chunk.getVersionNo()) {
            throw BizException.badRequest("目标版本已是当前版本，无需回滚");
        }
        KnowledgeChunkVersionEntity target = versionRepository
                .findByChunkIdAndVersionNo(chunkId, targetVersion)
                .orElseThrow(() -> BizException.notFound("目标版本不存在：v" + targetVersion));
        int oldVersion = chunk.getVersionNo();
        ensureSnapshot(chunk, oldVersion, chunk.getContent(), null);
        int newVersion = oldVersion + 1;
        chunk.setContent(target.getContent());
        chunk.setVersionNo(newVersion);
        refreshIndexFields(chunk, kb, target.getContent());
        chunkRepository.save(chunk);
        saveVersion(chunkId, newVersion, target.getContent(), actor);
        syncVector(chunk, kb);
        auditService.success("回滚知识切片", docNameOf(chunk), "知识库",
                "切片 #" + chunk.getSeq() + " 回滚至 v" + targetVersion + "（新版本 v" + newVersion + "）");
        return toView(chunk);
    }

    /**
     * 校对图片描述 / OCR 文本（T-KB-17）。
     *
     * <p>图片切片的正文由「图片描述 + 图片文字」拼成，人工校对后同步重写正文、
     * 留存旧版本快照并重算关键词与向量，保证检索立即命中新内容；
     * 仍以 expectedVersion 做乐观锁，并发冲突返回 409。</p>
     */
    @Transactional
    public KnowledgeDtos.ChunkView updateImageText(String chunkId,
                                                   KnowledgeDtos.ImageTextUpdateRequest request) {
        KnowledgeChunkEntity chunk = requireChunk(chunkId);
        KnowledgeBaseEntity kb = requireKb(chunk.getKbId());
        String actor = ActorContext.get();
        if (!permissionService.canManage(kb, actor)) {
            throw new BizException(403, "无权编辑该知识库的图片文本");
        }
        if (!"image".equals(chunk.getChunkType())) {
            throw BizException.badRequest("只有图片切片支持校对图片描述与 OCR 文本");
        }
        if (request == null || request.expectedVersion() == null) {
            throw BizException.badRequest("缺少 expectedVersion，无法校验并发冲突");
        }
        if (request.expectedVersion() != chunk.getVersionNo()) {
            throw BizException.conflict("图片切片已被他人修改（当前 v" + chunk.getVersionNo()
                    + "，你基于 v" + request.expectedVersion() + "），请刷新后重试");
        }
        String imageDesc = request.imageDesc() == null ? "" : request.imageDesc().trim();
        String ocrText = request.ocrText() == null ? "" : request.ocrText().trim();
        if (imageDesc.isEmpty() && ocrText.isEmpty()) {
            throw BizException.badRequest("图片描述与 OCR 文字不能同时为空");
        }
        String content = composeImageContent(imageDesc, ocrText, chunk.getDocName());
        boolean unchanged = content.equals(chunk.getContent())
                && imageDesc.equals(defaultIfBlank(chunk.getImageDesc()))
                && ocrText.equals(defaultIfBlank(chunk.getOcrText()));
        if (unchanged) {
            return toView(chunk);
        }
        int oldVersion = chunk.getVersionNo();
        ensureSnapshot(chunk, oldVersion, chunk.getContent(), null);
        int newVersion = oldVersion + 1;
        chunk.setImageDesc(imageDesc.isEmpty() ? null : imageDesc);
        chunk.setOcrText(ocrText.isEmpty() ? null : ocrText);
        chunk.setContent(content);
        chunk.setVersionNo(newVersion);
        refreshIndexFields(chunk, kb, content);
        chunkRepository.save(chunk);
        saveVersion(chunkId, newVersion, content, actor);
        syncVector(chunk, kb);
        auditService.success("校对图片文字", docNameOf(chunk), "知识库",
                "切片 #" + chunk.getSeq() + " v" + oldVersion + " → v" + newVersion);
        return toView(chunk);
    }

    /** 图片切片正文：描述 + OCR，两者都缺失时用文档名兜底，与入库口径一致 */
    private String composeImageContent(String imageDesc, String ocrText, String docName) {
        StringBuilder sb = new StringBuilder();
        if (!imageDesc.isEmpty()) {
            sb.append("图片描述：").append(imageDesc);
        }
        if (!ocrText.isEmpty()) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append("图片文字：").append(ocrText);
        }
        if (sb.length() == 0) {
            sb.append("图片：").append(docName == null ? "未命名" : docName);
        }
        return sb.toString();
    }

    private static String defaultIfBlank(String value) {
        return value == null ? "" : value;
    }

    /* ============================================================
     * 清理：切片被整体替换（删除文档 / 重建索引 / 删除知识库）时调用
     * ============================================================ */

    /** 批量清理版本历史，避免切片删除后遗留孤儿快照 */
    public void deleteVersions(Collection<String> chunkIds) {
        if (chunkIds == null || chunkIds.isEmpty()) {
            return;
        }
        versionRepository.deleteByChunkIdIn(chunkIds);
    }

    /* ============================================================
     * 内部工具
     * ============================================================ */

    /** 重算切片的关键词、BM25 词频与向量；嵌入失败保留编辑内容，由补偿任务补齐 */
    private void refreshIndexFields(KnowledgeChunkEntity chunk, KnowledgeBaseEntity kb, String content) {
        chunk.setKeywords(textProcessor.keywords(content));
        chunk.setTermFreqJson(textProcessor.termFreqJson(content));
        chunk.setTermCount(textProcessor.termCount(content));
        chunk.setVectorId(chunk.getId());
        chunk.setVectorCollection(kb == null ? null : kb.getVectorCollection());
        chunk.setEmbeddingModel(kb == null ? null : kb.getEmbeddingModel());
        try {
            List<double[]> vectors = embeddingClient.embedAll(List.of(content));
            double[] vector = vectors.isEmpty() ? null : vectors.get(0);
            if (vector != null && vector.length > 0) {
                chunk.setEmbedding(embeddingClient.toJson(vector));
                chunk.setEmbeddingDim(vector.length);
                chunk.setVectorSynced(false);
            } else {
                // 未开启向量或返回空：清空旧向量，避免检索仍命中旧语义
                chunk.setEmbedding(null);
                chunk.setEmbeddingDim(0);
                chunk.setVectorSynced(false);
            }
        } catch (Exception e) {
            // 关键要求：索引更新失败保留编辑内容，只标记待补偿
            log.warn("切片增量向量化失败，已保留编辑内容待补偿：chunk={} 原因={}",
                    chunk.getId(), e.getMessage());
        }
    }

    /** 同步外部向量库（Milvus 等）；内存后端由检索侧直接读切片表，无需额外动作 */
    private void syncVector(KnowledgeChunkEntity chunk, KnowledgeBaseEntity kb) {
        if (kb == null || chunk.getEmbedding() == null || chunk.getEmbedding().isBlank()) {
            return;
        }
        try {
            double[] vector = embeddingClient.fromJson(chunk.getEmbedding());
            if (vector == null || vector.length == 0) {
                return;
            }
            float[] floats = new float[vector.length];
            for (int i = 0; i < vector.length; i++) {
                floats[i] = (float) vector[i];
            }
            vectorStoreRouter.write(kb, List.of(new VectorStore.VectorEntry(
                    chunk.getId(), floats, chunk.getContent(), chunk.getKbId(),
                    chunk.getDocId(), chunk.getDocName(), chunk.getSeq())));
            chunk.setVectorSynced(true);
            chunk.setVectorCollection(kb.getVectorCollection());
            chunkRepository.save(chunk);
        } catch (Exception e) {
            log.warn("切片向量同步失败，已标记待补偿：chunk={} 原因={}", chunk.getId(), e.getMessage());
        }
    }

    /** 补录旧版本快照：首次编辑或历史数据没有快照时，先把当前内容留档，保证可回滚 */
    private void ensureSnapshot(KnowledgeChunkEntity chunk, int versionNo, String content, String editor) {
        if (versionRepository.findByChunkIdAndVersionNo(chunk.getId(), versionNo).isPresent()) {
            return;
        }
        saveVersion(chunk.getId(), versionNo, content, editor);
    }

    private void saveVersion(String chunkId, int versionNo, String content, String editor) {
        KnowledgeChunkVersionEntity version = new KnowledgeChunkVersionEntity();
        version.setId(Ids.next("kcv"));
        version.setChunkId(chunkId);
        version.setVersionNo(versionNo);
        version.setContent(content);
        version.setEditor(editor);
        version.setCreatedAt(LocalDateTime.now());
        versionRepository.save(version);
    }

    private KnowledgeChunkEntity requireChunk(String chunkId) {
        return chunkRepository.findById(chunkId)
                .orElseThrow(() -> BizException.notFound("切片不存在：" + chunkId));
    }

    private KnowledgeBaseEntity requireKb(String kbId) {
        return baseRepository.findById(kbId)
                .orElseThrow(() -> BizException.notFound("知识库不存在：" + kbId));
    }

    private String docNameOf(KnowledgeChunkEntity chunk) {
        return chunk.getDocName() == null || chunk.getDocName().isBlank()
                ? chunk.getDocId() : chunk.getDocName();
    }

    private KnowledgeDtos.ChunkView toView(KnowledgeChunkEntity chunk) {
        return new KnowledgeDtos.ChunkView(chunk.getId(), chunk.getKbId(), chunk.getDocId(),
                chunk.getDocName(), chunk.getSeq(), chunk.getContent(),
                chunk.getChunkType() == null ? "text" : chunk.getChunkType(),
                chunk.getPageFrom(), chunk.getPageTo(), chunk.getHeadingPath(),
                chunk.getCharStart(), chunk.getCharEnd(), chunk.getVersionNo(),
                chunk.getMediaUrl(), chunk.getMediaType(), chunk.getImageDesc(),
                chunk.getOcrText(), chunk.getParentId());
    }

    private static String fmt(LocalDateTime time) {
        return time == null ? "" : time.format(TIME_FMT);
    }
}

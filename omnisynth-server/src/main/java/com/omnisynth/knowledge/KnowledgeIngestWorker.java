package com.omnisynth.knowledge;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.Ids;
import com.omnisynth.knowledge.parse.ChunkStrategies;
import com.omnisynth.knowledge.vector.VectorStore;
import com.omnisynth.knowledge.vector.VectorStoreRouter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 知识文档异步解析入库任务（T-M17-02）。
 *
 * <p>上传接口只落「待处理」记录并投递任务，真正的「解析 → 切分 → 向量化 → 落库 → 写向量库」
 * 在独立线程池执行，避免大文档阻塞 HTTP 请求。状态机：</p>
 *
 * <pre>
 * 待处理 → 处理中 → 已完成
 *              ↘ 失败（可重试）
 * </pre>
 *
 * <p>事务边界：解析、切分与向量化都可能耗时或走网络，全部放在事务外；
 * 仅落库阶段开启短事务，降低数据库连接占用。向量库写入放在 MySQL 提交之后，
 * 保证「先有据可查，再有据可检」，向量写失败只标记待补偿，不回滚主数据。</p>
 */
@Component
public class KnowledgeIngestWorker {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeIngestWorker.class);
    /** 失败原因最大长度，与实体列宽保持一致 */
    private static final int MAX_ERROR_LENGTH = 280;

    private final KnowledgeDocRepository docRepository;
    private final KnowledgeChunkRepository chunkRepository;
    private final KnowledgeBaseRepository baseRepository;
    private final KnowledgeTextProcessor textProcessor;
    private final EmbeddingClient embeddingClient;
    private final ChunkStrategies chunkStrategies;
    private final VectorStoreRouter vectorStoreRouter;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;
    /** 任务状态流转（T-KB-09）：成功完成 / 失败退避 / 最终失败 */
    private final KnowledgeTaskStore taskStore;
    /** 切片版本历史（T-KB-07）：重建索引替换切片时一并清理 */
    private final KnowledgeChunkVersionRepository versionRepository;
    /** 图片理解（T-KB-13）：生成图片描述与 OCR 文本 */
    private final ImageUnderstandingService imageUnderstanding;
    /** 图片留存（T-KB-13）：按抽图清单回读图片二进制 */
    private final KnowledgeImageStore imageStore;
    /** 解析阶段时间线（T-KB-15）：切分 / 向量化 / 完成打点 */
    private final KnowledgeStageLog stageLog;

    public KnowledgeIngestWorker(KnowledgeDocRepository docRepository,
                                 KnowledgeChunkRepository chunkRepository,
                                 KnowledgeBaseRepository baseRepository,
                                 KnowledgeTextProcessor textProcessor,
                                 EmbeddingClient embeddingClient,
                                 ChunkStrategies chunkStrategies,
                                 VectorStoreRouter vectorStoreRouter,
                                 PlatformTransactionManager transactionManager,
                                 ObjectMapper objectMapper,
                                 KnowledgeTaskStore taskStore,
                                 KnowledgeChunkVersionRepository versionRepository,
                                 ImageUnderstandingService imageUnderstanding,
                                 KnowledgeImageStore imageStore,
                                 KnowledgeStageLog stageLog) {
        this.docRepository = docRepository;
        this.chunkRepository = chunkRepository;
        this.baseRepository = baseRepository;
        this.textProcessor = textProcessor;
        this.embeddingClient = embeddingClient;
        this.chunkStrategies = chunkStrategies;
        this.vectorStoreRouter = vectorStoreRouter;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.objectMapper = objectMapper;
        this.taskStore = taskStore;
        this.versionRepository = versionRepository;
        this.imageUnderstanding = imageUnderstanding;
        this.imageStore = imageStore;
        this.stageLog = stageLog;
    }

    /**
     * 任务执行入口（T-KB-09）：由派发器认领任务后投递到知识库线程池。
     *
     * <p>任务状态（尝试次数、退避重排、最终失败）由 {@link KnowledgeTaskStore}
     * 统一维护：成功标记完成；失败时未达上限则退避重试并让文档回到「待处理」，
     * 达到上限才把文档置为「失败」并写明原因。</p>
     */
    @Async("knowledgeExecutor")
    public void executeTask(String taskId) {
        KnowledgeTaskEntity task = taskStore.get(taskId);
        if (task == null || !"处理中".equals(task.getStatus())) {
            return;
        }
        String docId = task.getDocId();
        long start = System.currentTimeMillis();
        try {
            // T-KB-16：认领后先检查取消标记，已取消则直接收敛
            if (taskStore.isCancelRequested(taskId)) {
                taskStore.markCancelled(taskId);
                transactionTemplate.executeWithoutResult(status ->
                        markCancelledDoc(docId, "解析任务已取消，可重试"));
                return;
            }
            KnowledgeTaskStore.TaskPayload payload = taskStore.payloadOf(task);
            boolean reindex = "reindex".equals(task.getType());
            if (reindex) {
                prepareReindex(docId, taskId);
            }
            runIngest(docId, task.getKbId(), taskId, payload.content(), payload.pageSpans(), reindex);
            taskStore.complete(taskId);
            log.info("知识库任务完成：task={} doc={} 类型={} 尝试={} 耗时={}ms",
                    taskId, docId, task.getType(), task.getAttempts(), System.currentTimeMillis() - start);
        } catch (TaskCancelledException cancelled) {
            // T-KB-16：用户取消 / 停止解析，任务收敛为已取消，不再重试
            taskStore.markCancelled(taskId);
            transactionTemplate.executeWithoutResult(status ->
                    markCancelledDoc(docId, "解析任务已取消，可重试"));
            log.info("知识库任务已取消：task={} doc={} 尝试={}", taskId, docId, task.getAttempts());
        } catch (Exception e) {
            log.warn("知识库任务执行失败：task={} doc={} 第 {} 次尝试 原因={}",
                    taskId, docId, task.getAttempts(), e.getMessage());
            // T-KB-15：失败阶段打点（若已被取消则不覆盖取消态）
            if (!taskStore.isCancelRequested(taskId)) {
                stageLog.fail(docId, e.getMessage());
            }
            boolean willRetry = taskStore.rescheduleOrFail(taskId, e.getMessage());
            if (taskStore.isCancelRequested(taskId)) {
                // 失败与取消同时发生：以取消为准，文档置失败可重试
                transactionTemplate.executeWithoutResult(status ->
                        markCancelledDoc(docId, "解析任务已取消，可重试"));
            } else if (willRetry) {
                transactionTemplate.executeWithoutResult(status -> markQueuedForRetry(docId));
            } else {
                transactionTemplate.executeWithoutResult(status -> markFailed(docId, e.getMessage()));
            }
        }
    }

    /**
     * 重建索引前置（T-M17-14）：重置文档状态并开启新时间线，再走同一条入库管线。
     *
     * <p>T-KB-15：旧切片的删除推迟到落库事务内执行，解析中途停止不会破坏旧切片。</p>
     */
    private void prepareReindex(String docId, String taskId) {
        transactionTemplate.executeWithoutResult(status -> {
            docRepository.findById(docId).ifPresent(doc -> {
                doc.setStatus("待处理");
                doc.setProgress(0);
                doc.setChunks(0);
                doc.setVersionNo(doc.getVersionNo() + 1);
                docRepository.save(doc);
            });
        });
        // 新时间线：受理 → 切分 → 向量化 → 完成
        stageLog.reset(docId, List.of());
        stageLog.append(docId, KnowledgeStageLog.STAGE_ACCEPT, 0, "重建索引任务受理");
    }

    /** 取消检查点（T-KB-16）：任务已请求取消时抛出取消异常，由执行入口统一收敛 */
    private void checkCancelled(String taskId) {
        if (taskId != null && taskStore.isCancelRequested(taskId)) {
            throw new TaskCancelledException("解析任务已取消");
        }
    }

    /**
     * 入库主流程：切分 → 向量化 → 落库 → 写向量库。
     *
     * <p>异常直接向上抛出，由 {@link #executeTask} 统一按任务策略重试或置失败，
     * 避免两处各自处理状态造成口径不一致。</p>
     */
    private void runIngest(String docId, String kbId, String taskId, String content,
                           List<KnowledgeDtos.PageSpan> pageSpans, boolean replaceExisting) {
        long start = System.currentTimeMillis();
        markProcessing(docId);
        checkCancelled(taskId);
        KnowledgeDocEntity doc = docRepository.findById(docId).orElse(null);
        if (doc == null) {
            log.warn("知识文档已不存在，跳过入库：doc={}", docId);
            return;
        }
        KnowledgeBaseEntity kb = baseRepository.findById(kbId).orElse(null);
        // 切分参数：文档快照优先，其次知识库配置，最后全局默认
        String strategy = firstNonBlank(doc.getChunkStrategy(),
                kb == null ? null : kb.getChunkStrategy(), textProcessor.defaultStrategy());
        int size = firstNonZero(doc.getChunkSize(),
                kb == null ? null : kb.getChunkSize(), textProcessor.defaultChunkSize());
        int overlap = doc.getChunkOverlap() > 0 ? doc.getChunkOverlap()
                : (kb != null && kb.getChunkOverlap() != null ? kb.getChunkOverlap()
                : textProcessor.defaultChunkOverlap());

        // ---- 阶段：切分（T-KB-15 时间线打点）----
        stageLog.start(docId, KnowledgeStageLog.STAGE_SPLIT);
        long splitStart = System.currentTimeMillis();
        List<KnowledgeDtos.PageSpan> spans = pageSpans == null || pageSpans.isEmpty()
                ? List.of() : pageSpans;
        KnowledgeDtos.ParsedContent parsed = new KnowledgeDtos.ParsedContent(
                content, Math.max(1, spans.size()), spans, tablesOf(doc), List.of(), doc.getFileName());
        List<KnowledgeDtos.ChunkPreviewItem> items =
                chunkStrategies.split(parsed, strategy, size, overlap).stream()
                        .filter(item -> item.content() != null && !item.content().isBlank())
                        .toList();
        // T-KB-13：逐张理解图片（视觉模型 / OCR / 文件名降级），产出图片切片
        List<ImagePlan> imagePlans = imagePlansOf(doc);
        if (items.isEmpty() && imagePlans.isEmpty()) {
            throw new IllegalStateException("未能切分出有效切片，文档可能为空或全部为空白字符");
        }
        stageLog.finish(docId, KnowledgeStageLog.STAGE_SPLIT, System.currentTimeMillis() - splitStart,
                "文本切片 " + items.size() + " 条，图片切片 " + imagePlans.size() + " 条");
        checkCancelled(taskId);

        // ---- 阶段：向量化（事务外，可能走远程 embedding 接口）----
        stageLog.start(docId, KnowledgeStageLog.STAGE_EMBED);
        long embedStart = System.currentTimeMillis();
        List<String> texts = new ArrayList<>(items.size() + imagePlans.size());
        items.forEach(item -> texts.add(item.content()));
        imagePlans.forEach(plan -> texts.add(plan.content()));
        List<double[]> vectors = embeddingClient.embedAll(texts);
        stageLog.finish(docId, KnowledgeStageLog.STAGE_EMBED, System.currentTimeMillis() - embedStart,
                "生成向量 " + vectors.size() + " 条");
        checkCancelled(taskId);

        List<KnowledgeChunkEntity> saved = transactionTemplate.execute(status ->
                persist(docId, kbId, kb, items, imagePlans, vectors, strategy, size, overlap,
                        replaceExisting, taskId));
        // MySQL 提交后再写向量库：失败只标记待补偿，主数据不回滚
        syncVectors(kb, saved);

        long cost = System.currentTimeMillis() - start;
        // ---- 阶段：完成（与文档置完成同一事务提交，避免先见「已完成」后见时间线）----
        transactionTemplate.executeWithoutResult(status -> {
            checkCancelled(taskId);
            docRepository.findById(docId).ifPresent(entity -> {
                entity.setStatus("已完成");
                entity.setProgress(100);
                entity.setParseCostMs(cost);
                entity.setParsedAt(LocalDateTime.now());
                docRepository.save(entity);
                stageLog.append(docId, KnowledgeStageLog.STAGE_DONE, cost,
                        "入库完成，耗时 " + cost + "ms");
            });
        });
        log.info("知识文档入库完成：doc={} 策略={} 文本切片={} 图片切片={} 耗时={}ms",
                docId, strategy, items.size(), imagePlans.size(), cost);
    }

    /* ============================================================
     * 落库与同步
     * ============================================================ */

    /** 落库：写入切片、回写文档状态与知识库统计 */
    private List<KnowledgeChunkEntity> persist(String docId, String kbId,
                                               KnowledgeBaseEntity kb,
                                               List<KnowledgeDtos.ChunkPreviewItem> items,
                                               List<ImagePlan> imagePlans,
                                               List<double[]> vectors,
                                               String strategy, int size, int overlap,
                                               boolean replaceExisting, String taskId) {
        // T-KB-16：落库事务内再次检查取消标记，避免取消与落库竞争导致文档被写成已完成
        checkCancelled(taskId);
        // 再次校验文档存在：任务排队期间可能被删除；重新读取以拿到最新时间线，避免覆盖阶段打点
        KnowledgeDocEntity doc = docRepository.findById(docId).orElse(null);
        if (doc == null) {
            log.warn("知识文档已不存在，跳过落库：doc={}", docId);
            return List.of();
        }
        // T-KB-15：重建索引的旧切片删除推迟到落库事务内，解析中途停止不破坏旧切片
        if (replaceExisting) {
            List<String> oldChunkIds = chunkRepository.findByDocIdOrderBySeqAsc(docId).stream()
                    .map(KnowledgeChunkEntity::getId).toList();
            if (!oldChunkIds.isEmpty()) {
                versionRepository.deleteByChunkIdIn(oldChunkIds);
            }
            chunkRepository.deleteByDocId(docId);
        }
        List<KnowledgeChunkEntity> chunks = new ArrayList<>(items.size() + imagePlans.size());
        Map<Integer, String> parentByChildSeq = new HashMap<>();
        int parentCount = 0;
        // 父子块（T-KB-14）：开启后先把子块按上下文预算聚合成父块，父块不向量化
        if (kb != null && kb.isParentChild() && !items.isEmpty()) {
            int budget = Math.max(600, size * 4);
            int index = 0;
            int parentSeq = 100000;
            while (index < items.size()) {
                int startSeq = index + 1;
                StringBuilder builder = new StringBuilder();
                while (index < items.size()
                        && (builder.length() == 0 || builder.length() < budget)) {
                    if (builder.length() > 0) {
                        builder.append('\n');
                    }
                    builder.append(items.get(index).content());
                    index++;
                }
                KnowledgeChunkEntity parent = new KnowledgeChunkEntity();
                parent.setId(Ids.next("chk"));
                parent.setKbId(kbId);
                parent.setDocId(docId);
                parent.setDocName(doc.getFileName());
                parent.setSeq(parentSeq++);
                parent.setContent(builder.toString());
                parent.setChunkType("parent");
                parent.setPageFrom(items.get(startSeq - 1).pageFrom());
                parent.setPageTo(items.get(index - 1).pageTo());
                parent.setHeadingPath(truncate(items.get(startSeq - 1).headingPath(), 480));
                parent.setVectorId(parent.getId());
                parent.setVectorCollection(kb.getVectorCollection());
                parent.setEmbeddingModel(kb.getEmbeddingModel());
                chunks.add(parent);
                parentCount++;
                for (int childSeq = startSeq; childSeq <= index; childSeq++) {
                    parentByChildSeq.put(childSeq, parent.getId());
                }
            }
        }
        int seq = 1;
        int offset = 0;
        for (KnowledgeDtos.ChunkPreviewItem item : items) {
            KnowledgeChunkEntity chunk = new KnowledgeChunkEntity();
            chunk.setId(Ids.next("chk"));
            chunk.setKbId(kbId);
            chunk.setDocId(docId);
            chunk.setDocName(doc.getFileName());
            chunk.setSeq(seq);
            chunk.setContent(item.content());
            chunk.setKeywords(textProcessor.keywords(item.content()));
            // BM25 双字段（T-M17-17）：词频表与词项总数已随 V39 迁移落库（T-KB-02）
            chunk.setTermFreqJson(textProcessor.termFreqJson(item.content()));
            chunk.setTermCount(textProcessor.termCount(item.content()));
            chunk.setPageFrom(item.pageFrom());
            chunk.setPageTo(item.pageTo());
            chunk.setHeadingPath(truncate(item.headingPath(), 480));
            // 切片类型（T-KB-05）：表格策略产出的切片标记为 table
            chunk.setChunkType(item.chunkType() == null || item.chunkType().isBlank()
                    ? "text" : item.chunkType());
            // 父子块（T-KB-14）：子块记录所属父块，检索命中时回填父块上下文
            String parentId = parentByChildSeq.get(seq);
            if (parentId != null) {
                chunk.setParentId(parentId);
            }
            // 字符偏移：用于「跳转原文位置」，按累计长度推算，保证与切分顺序一致
            chunk.setCharStart(offset);
            offset += item.content().length();
            chunk.setCharEnd(offset);
            // 向量与切片按序号严格对应：seq 从 1 递增，下标为 seq-1
            int vectorIndex = seq - 1;
            seq++;
            double[] vector = vectorIndex < vectors.size() ? vectors.get(vectorIndex) : null;
            if (vector != null) {
                chunk.setEmbedding(embeddingClient.toJson(vector));
                chunk.setEmbeddingDim(vector.length);
            }
            // 向量主键与切片主键一致（T-M17-12），删除与重建可按主键精确操作
            chunk.setVectorId(chunk.getId());
            chunk.setVectorCollection(kb == null ? null : kb.getVectorCollection());
            chunk.setVectorSynced(false);
            // 向量化模型快照：更换模型后据此判断该切片是否需要重建（T-M17-14）
            chunk.setEmbeddingModel(kb == null ? null : kb.getEmbeddingModel());
            chunks.add(chunk);
        }
        // 图片切片（T-KB-13）：正文为「描述 + OCR」，与文本切片共用同一向量空间
        for (ImagePlan plan : imagePlans) {
            KnowledgeChunkEntity chunk = new KnowledgeChunkEntity();
            chunk.setId(Ids.next("chk"));
            chunk.setKbId(kbId);
            chunk.setDocId(docId);
            chunk.setDocName(doc.getFileName());
            chunk.setSeq(seq);
            chunk.setContent(plan.content());
            chunk.setKeywords(textProcessor.keywords(plan.content()));
            chunk.setTermFreqJson(textProcessor.termFreqJson(plan.content()));
            chunk.setTermCount(textProcessor.termCount(plan.content()));
            chunk.setPageFrom(plan.page());
            chunk.setPageTo(plan.page());
            chunk.setChunkType("image");
            chunk.setMediaUrl(plan.mediaUrl());
            chunk.setMediaType(plan.mediaType());
            chunk.setImageDesc(plan.imageDesc());
            chunk.setOcrText(plan.ocrText());
            chunk.setCharStart(offset);
            offset += plan.content().length();
            chunk.setCharEnd(offset);
            int vectorIndex = seq - 1;
            seq++;
            double[] vector = vectorIndex < vectors.size() ? vectors.get(vectorIndex) : null;
            if (vector != null) {
                chunk.setEmbedding(embeddingClient.toJson(vector));
                chunk.setEmbeddingDim(vector.length);
            }
            chunk.setVectorId(chunk.getId());
            chunk.setVectorCollection(kb == null ? null : kb.getVectorCollection());
            chunk.setVectorSynced(false);
            chunk.setEmbeddingModel(kb == null ? null : kb.getEmbeddingModel());
            chunks.add(chunk);
        }
        chunkRepository.saveAll(chunks);

        // 父块不计入文档切片数（T-KB-14）；完成状态与「完成」阶段打点在落库后的收尾事务统一提交
        doc.setChunks(chunks.size() - parentCount);
        doc.setStatus("处理中");
        doc.setErrorMessage(null);
        doc.setProgress(99);
        doc.setChunkStrategy(strategy);
        doc.setChunkSize(size);
        doc.setChunkOverlap(overlap);
        doc.setEmbeddingModel(kb == null ? null : kb.getEmbeddingModel());
        doc.setParsedAt(LocalDateTime.now());
        docRepository.save(doc);

        if (kb != null) {
            // 统计按实际有效切片数重算（排除父块），避免多次入库后累加漂移
            long total = chunkRepository.countEffectiveByKbId(kbId);
            kb.setChunks((int) total);
            kb.setDocs((int) docRepository.countByKbId(kbId));
            kb.setVectorized(total > 0
                    && kb.getEmbeddingModel() != null
                    && !kb.getEmbeddingModel().isBlank());
            kb.setUpdatedAt(LocalDateTime.now());
            baseRepository.save(kb);
        }
        return chunks;
    }

    /** 写向量库并回写同步标记（T-M17-12 双写） */
    private void syncVectors(KnowledgeBaseEntity kb, List<KnowledgeChunkEntity> chunks) {
        if (kb == null || chunks == null || chunks.isEmpty()) {
            return;
        }
        try {
            List<VectorStore.VectorEntry> entries = new ArrayList<>(chunks.size());
            for (KnowledgeChunkEntity chunk : chunks) {
                if (chunk.getEmbedding() == null) {
                    continue;
                }
                double[] vector = embeddingClient.fromJson(chunk.getEmbedding());
                if (vector == null || vector.length == 0) {
                    continue;
                }
                entries.add(new VectorStore.VectorEntry(chunk.getId(), toFloat(vector),
                        chunk.getContent(), chunk.getKbId(), chunk.getDocId(),
                        chunk.getDocName(), chunk.getSeq()));
            }
            vectorStoreRouter.write(kb, entries);
            // 回写同步标记（T-KB-14）：pgvector 等外部向量库据此区分「已写入」与「待补偿」
            transactionTemplate.executeWithoutResult(status -> {
                List<KnowledgeChunkEntity> synced = new ArrayList<>();
                for (KnowledgeChunkEntity chunk : chunks) {
                    if (chunk.getEmbedding() == null) {
                        continue;
                    }
                    chunk.setVectorSynced(true);
                    chunk.setVectorCollection(kb.getVectorCollection());
                    synced.add(chunk);
                }
                if (!synced.isEmpty()) {
                    chunkRepository.saveAll(synced);
                }
            });
        } catch (Exception e) {
            // 向量库写失败不影响检索可用性：内存/回表路径仍能工作，标记待补偿即可
            log.warn("向量库写入失败，已标记待补偿：kb={} 原因={}", kb.getId(), e.getMessage());
        }
    }

    /** 状态置为处理中（T-M17-02 状态机中间态） */
    private void markProcessing(String docId) {
        transactionTemplate.executeWithoutResult(status -> docRepository.findById(docId)
                .ifPresent(doc -> {
                    doc.setStatus("处理中");
                    doc.setProgress(10);
                    doc.setParsedAt(LocalDateTime.now());
                    docRepository.save(doc);
                }));
    }

    /** 失败待重试（T-KB-09）：文档回到「待处理」，刷新 parsed_at 避免被僵尸巡检误判 */
    private void markQueuedForRetry(String docId) {
        docRepository.findById(docId).ifPresent(doc -> {
            doc.setStatus("待处理");
            doc.setProgress(0);
            doc.setErrorMessage(null);
            doc.setParsedAt(LocalDateTime.now());
            docRepository.save(doc);
        });
    }

    /** 失败回写：文档置为「失败」并保存可读原因 */
    private void markFailed(String docId, String message) {
        transactionTemplate.executeWithoutResult(status -> docRepository.findById(docId)
                .ifPresent(doc -> {
                    doc.setStatus("失败");
                    doc.setProgress(100);
                    doc.setErrorMessage(message == null || message.isBlank()
                            ? "解析失败" : truncate(message));
                    docRepository.save(doc);
                }));
    }

    /** 取消 / 停止解析回写（T-KB-16）：文档置为「失败」可重试，保留可读原因 */
    private void markCancelledDoc(String docId, String message) {
        docRepository.findById(docId).ifPresent(doc -> {
            doc.setStatus("失败");
            doc.setProgress(100);
            doc.setErrorMessage(message);
            docRepository.save(doc);
        });
    }

    private float[] toFloat(double[] vector) {
        float[] values = new float[vector.length];
        for (int i = 0; i < vector.length; i++) {
            values[i] = (float) vector[i];
        }
        return values;
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "fixed";
    }

    private int firstNonZero(int value, Integer second, int fallback) {        if (value > 0) {
            return value;
        }
        if (second != null && second > 0) {
            return second;
        }
        return fallback;
    }

    /**
     * 读取抽图清单并逐张理解（T-KB-13）。
     *
     * <p>清单由 {@code KnowledgeService.ingestParsed} 写入文档记录；图片落盘缺失时跳过该张。
     * 每张图片产出一个图片切片：正文为「图片描述 + OCR 文字」，与文本共享同一文本向量。</p>
     */
    private List<ImagePlan> imagePlansOf(KnowledgeDocEntity doc) {
        String json = doc.getImagesJson();
        if (json == null || json.isBlank()) {
            return List.of();
        }
        List<ImageRef> refs;
        try {
            refs = objectMapper.readValue(json, objectMapper.getTypeFactory()
                    .constructCollectionType(List.class, ImageRef.class));
        } catch (Exception e) {
            log.warn("抽图清单 JSON 解析失败，按无图处理：doc={} err={}", doc.getId(), e.getMessage());
            return List.of();
        }
        if (refs == null || refs.isEmpty()) {
            return List.of();
        }
        List<ImagePlan> plans = new ArrayList<>(refs.size());
        for (ImageRef ref : refs) {
            byte[] bytes = imageStore.read(ref.path());
            if (bytes == null) {
                continue;
            }
            String mime = ref.mime() == null || ref.mime().isBlank()
                    ? KnowledgeImageStore.contentTypeOf(KnowledgeImageStore.extOfPath(ref.path()))
                    : ref.mime();
            ImageUnderstandingService.Understanding understanding = imageUnderstanding.understand(
                    bytes, mime, ref.name(), doc.getFileName(), ref.page());
            String content = composeImageContent(understanding, ref.name());
            plans.add(new ImagePlan(content, ref.path(), mime,
                    understanding.description(), understanding.ocrText(), ref.page()));
        }
        return plans;
    }

    /** 图片切片正文：描述 + OCR，两者都缺失时用文件名兜底，保证切片非空可检索 */
    private String composeImageContent(ImageUnderstandingService.Understanding understanding,
                                       String fileName) {
        StringBuilder sb = new StringBuilder();
        if (understanding.description() != null && !understanding.description().isBlank()) {
            sb.append("图片描述：").append(understanding.description().trim());
        }
        if (understanding.ocrText() != null && !understanding.ocrText().isBlank()) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append("图片文字：").append(understanding.ocrText().trim());
        }
        if (sb.length() == 0) {
            sb.append("图片：").append(fileName == null ? "未命名" : fileName);
        }
        return sb.toString();
    }

    /** 图片切片计划：内容与落库所需的图片元信息 */
    private record ImagePlan(String content, String mediaUrl, String mediaType,
                             String imageDesc, String ocrText, int page) {
    }

    /** 任务被取消（T-KB-16）：在阶段检查点抛出，由执行入口收敛为「已取消」 */
    private static class TaskCancelledException extends RuntimeException {
        TaskCancelledException(String message) {
            super(message);
        }
    }

    /** 抽图清单条目：与 ingestParsed 写入的 JSON 字段一一对应 */
    private record ImageRef(String path, String name, String mime, int page) {
    }

    /**
     * 读取解析阶段留存的表格块（T-KB-05）。
     *
     * <p>表格 JSON 由 {@code KnowledgeService.ingestParsed} 写入文档记录；
     * 缺失或解析失败时返回空列表，此时表格策略回退到段落切分，不影响正文入库。</p>
     */
    private List<String> tablesOf(KnowledgeDocEntity doc) {
        String json = doc.getTablesJson();
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> tables = objectMapper.readValue(json,
                    objectMapper.getTypeFactory().constructCollectionType(List.class, String.class));
            return tables == null ? List.of() : tables;
        } catch (Exception e) {
            log.warn("表格块 JSON 解析失败，按无表格处理：doc={} err={}", doc.getId(), e.getMessage());
            return List.of();
        }
    }

    private String truncate(String text, int max) {
        if (text == null) {
            return null;
        }
        return text.length() <= max ? text : text.substring(0, max) + "…";
    }

    private String truncate(String text) {
        return truncate(text, MAX_ERROR_LENGTH);
    }

    /** 词频表批量解析（供检索与统计复用） */
    public Map<String, Integer> parseTermFreq(String json) {
        return KeywordRetriever.parseTermFreq(json);
    }

    /** 关键词集合批量工具，预留给统计看板使用 */
    public List<String> tokens(String text) {
        return KeywordRetriever.tokenize(text).stream().distinct().collect(Collectors.toList());
    }
}

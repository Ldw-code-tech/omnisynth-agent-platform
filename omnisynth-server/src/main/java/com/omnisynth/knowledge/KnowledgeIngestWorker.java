package com.omnisynth.knowledge;

import com.omnisynth.common.Ids;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 知识文档异步入库任务（P2-B 增强）。
 *
 * <p>上传接口只负责落「处理中」记录并投递任务，真正的「切分 → 向量化 → 落切片」
 * 在独立线程池中执行，避免大文档阻塞 HTTP 请求。</p>
 *
 * <p>事务边界：Embedding 可能走网络，切分与向量化放在事务外；
 * 仅落库阶段开启短事务，降低数据库连接占用时间。
 * 失败时把文档置为「失败」并记录原因，便于运营排查后重新上传。</p>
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
    private final TransactionTemplate transactionTemplate;

    public KnowledgeIngestWorker(KnowledgeDocRepository docRepository,
                                 KnowledgeChunkRepository chunkRepository,
                                 KnowledgeBaseRepository baseRepository,
                                 KnowledgeTextProcessor textProcessor,
                                 EmbeddingClient embeddingClient,
                                 PlatformTransactionManager transactionManager) {
        this.docRepository = docRepository;
        this.chunkRepository = chunkRepository;
        this.baseRepository = baseRepository;
        this.textProcessor = textProcessor;
        this.embeddingClient = embeddingClient;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    /**
     * 异步入库入口：由知识库服务在事务提交后调用。
     *
     * @param docId   文档 ID
     * @param kbId    所属知识库 ID
     * @param content 已清洗的正文
     */
    @Async("knowledgeExecutor")
    public void ingestAsync(String docId, String kbId, String content) {
        long start = System.currentTimeMillis();
        try {
            // 切分与向量化在事务外执行，避免网络耗时拖长数据库事务
            List<String> pieces = textProcessor.split(content);
            List<double[]> vectors = embeddingClient.embedAll(pieces);
            transactionTemplate.executeWithoutResult(status -> persist(docId, kbId, pieces, vectors));
            log.info("知识文档入库完成：doc={} 切片={} 耗时={}ms",
                    docId, pieces.size(), System.currentTimeMillis() - start);
        } catch (Exception e) {
            log.warn("知识文档入库失败：doc={} 原因={}", docId, e.getMessage());
            transactionTemplate.executeWithoutResult(status -> markFailed(docId, e.getMessage()));
        }
    }

    /** 落库：写入切片、回写文档状态与知识库统计 */
    private void persist(String docId, String kbId, List<String> pieces, List<double[]> vectors) {
        KnowledgeDocEntity doc = docRepository.findById(docId).orElse(null);
        if (doc == null) {
            // 知识库在任务执行期间被删除：直接放弃，避免产生孤儿切片
            log.warn("知识文档已不存在，跳过入库：doc={}", docId);
            return;
        }
        KnowledgeBaseEntity kb = baseRepository.findById(kbId).orElse(null);

        List<KnowledgeChunkEntity> chunks = new ArrayList<>(pieces.size());
        int seq = 1;
        for (int i = 0; i < pieces.size(); i++) {
            String piece = pieces.get(i);
            KnowledgeChunkEntity chunk = new KnowledgeChunkEntity();
            chunk.setId(Ids.next("chk"));
            chunk.setKbId(kbId);
            chunk.setDocId(docId);
            chunk.setDocName(doc.getFileName());
            chunk.setSeq(seq++);
            chunk.setContent(piece);
            chunk.setKeywords(textProcessor.keywords(piece));
            chunk.setEmbedding(embeddingClient.toJson(vectors.get(i)));
            chunks.add(chunk);
        }
        chunkRepository.saveAll(chunks);

        doc.setChunks(chunks.size());
        doc.setStatus("已完成");
        doc.setErrorMessage(null);
        docRepository.save(doc);

        if (kb != null) {
            kb.setChunks(kb.getChunks() + chunks.size());
            kb.setVectorized(kb.getChunks() > 0
                    && kb.getEmbeddingModel() != null
                    && !kb.getEmbeddingModel().isBlank());
            kb.setUpdatedAt(LocalDateTime.now());
            baseRepository.save(kb);
        }
    }

    /** 失败回写：文档置为「失败」并保存可读原因 */
    private void markFailed(String docId, String message) {
        docRepository.findById(docId).ifPresent(doc -> {
            doc.setStatus("失败");
            doc.setErrorMessage(message == null || message.isBlank() ? "解析失败" : truncate(message));
            docRepository.save(doc);
        });
    }

    private String truncate(String text) {
        return text.length() <= MAX_ERROR_LENGTH ? text : text.substring(0, MAX_ERROR_LENGTH) + "…";
    }
}

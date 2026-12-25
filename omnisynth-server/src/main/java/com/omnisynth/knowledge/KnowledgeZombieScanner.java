package com.omnisynth.knowledge;

import com.omnisynth.audit.AuditService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 知识库僵尸解析任务巡检（T-KB-03）。
 *
 * <p>问题背景：解析任务跑在内存线程池 {@code knowledgeExecutor} 上，
 * 服务重启、队列溢出或线程异常退出时任务会直接丢失，
 * 文档永久停留在「处理中」，用户既看不到进度也无法重试。
 * 此前 {@link KnowledgeDocEntity#getParsedAt()} 的注释写了
 * 「超时未完成的任务据此判定为僵尸任务」，但判定逻辑从未实现。</p>
 *
 * <p>本巡检按「状态 = 处理中 且 parsed_at 早于阈值」筛选，
 * 统一置为「失败」并给出可重试的提示文案，让文档回到可操作状态。</p>
 *
 * <p>阈值默认 30 分钟：正常解析耗时在秒级到分钟级，
 * 超过 30 分钟没有任何进展基本可判定为任务已丢失。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class KnowledgeZombieScanner {

    private final KnowledgeDocRepository docRepository;
    private final AuditService auditService;

    /** 僵尸判定阈值（分钟），可通过配置覆盖 */
    @Value("${omnisynth.knowledge.zombie-timeout-minutes:30}")
    private int zombieTimeoutMinutes;

    /** 单次巡检最多处理的数量，避免一次事务过大 */
    private static final int BATCH_LIMIT = 200;

    /**
     * 每 5 分钟巡检一次。
     *
     * <p>初始延迟 2 分钟：避开应用启动期的数据库连接与向量后端探活，
     * 也让启动补偿（T-KB-09）优先把可恢复的任务重新投递完，
     * 避免刚恢复的任务被误判为僵尸。</p>
     */
    @Scheduled(initialDelay = 120_000, fixedDelay = 300_000)
    @Transactional
    public void scan() {
        LocalDateTime threshold = LocalDateTime.now().minusMinutes(zombieTimeoutMinutes);
        // 两种卡死形态都要回收：
        // 待处理 —— 任务投递后丢失（服务重启 / 队列溢出），从未开始；
        // 处理中 —— 已开始但线程异常退出，进度不再推进。
        List<KnowledgeDocEntity> candidates = new java.util.ArrayList<>();
        candidates.addAll(docRepository.findByStatus("待处理"));
        candidates.addAll(docRepository.findByStatus("处理中"));
        if (candidates.isEmpty()) {
            return;
        }
        int reclaimed = 0;
        for (KnowledgeDocEntity doc : candidates) {
            // 待处理看上传时间，处理中看开始解析时间；都为空视为历史脏数据
            LocalDateTime since = doc.getParsedAt() != null ? doc.getParsedAt() : doc.getUploadedAt();
            if (since != null && since.isAfter(threshold)) {
                continue;
            }
            if (reclaimed >= BATCH_LIMIT) {
                log.warn("知识库僵尸任务单批已达上限 {}，剩余留待下轮巡检", BATCH_LIMIT);
                break;
            }
            String previousStatus = doc.getStatus();
            doc.setStatus("失败");
            doc.setProgress(100);
            doc.setErrorMessage("解析超时未完成（超过 " + zombieTimeoutMinutes
                    + " 分钟无进展），任务可能已丢失。请点击重试重新解析。");
            docRepository.save(doc);
            reclaimed++;
            log.warn("回收知识库僵尸任务：docId={} kbId={} status={} since={}",
                    doc.getId(), doc.getKbId(), previousStatus, since);
        }
        if (reclaimed > 0) {
            auditService.success("回收僵尸解析任务", "知识库文档", "知识库",
                    "本次回收 " + reclaimed + " 个超时未完成的任务");
        }
    }
}

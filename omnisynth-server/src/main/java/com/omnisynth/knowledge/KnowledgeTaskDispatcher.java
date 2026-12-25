package com.omnisynth.knowledge;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 知识库任务派发器（T-KB-09）。
 *
 * <p>两条派发通道，互补而非互斥：</p>
 * <ol>
 *   <li><b>Redis 队列</b>：提交后即时唤醒，正常路径延迟在毫秒级；</li>
 *   <li><b>数据库轮询</b>：按 next_run_at 扫描到期任务，覆盖
 *       Redis 不可用、退避重试到期、重启恢复三类场景。</li>
 * </ol>
 *
 * <p>提交接口只落库 + 推队列，不再直接投递线程池；线程池满时任务退回
 * 待执行等待下一轮，不会像 CallerRunsPolicy 那样占用 HTTP 或调度线程。</p>
 */
@Component
public class KnowledgeTaskDispatcher {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeTaskDispatcher.class);
    /** 单轮最多从 Redis 消费的任务数，避免一轮占用过久 */
    private static final int DRAIN_LIMIT = 50;
    /** 单轮数据库兜底最多派发的任务数 */
    private static final int SCAN_LIMIT = 50;

    private final KnowledgeTaskStore taskStore;
    private final KnowledgeTaskQueue queue;
    private final KnowledgeIngestWorker ingestWorker;

    public KnowledgeTaskDispatcher(KnowledgeTaskStore taskStore,
                                   KnowledgeTaskQueue queue,
                                   KnowledgeIngestWorker ingestWorker) {
        this.taskStore = taskStore;
        this.queue = queue;
        this.ingestWorker = ingestWorker;
    }

    /**
     * 启动补偿：上次进程退出时未完成的任务（待执行 / 处理中）重新排队。
     *
     * <p>在应用就绪后执行，此时数据源、向量库与线程池均已初始化完毕，
     * 恢复的任务可以直接执行。</p>
     */
    @EventListener(ApplicationReadyEvent.class)
    public void recoverOnStartup() {
        try {
            int recovered = taskStore.recover();
            if (recovered > 0) {
                log.info("知识库任务启动补偿：{} 个未完成任务重新排队", recovered);
            }
        } catch (Exception e) {
            log.warn("知识库任务启动补偿失败：{}", e.getMessage());
        }
    }

    /**
     * 周期派发：先消费 Redis 唤醒队列，再按数据库到期任务兜底。
     *
     * <p>同一任务可能同时出现在 Redis 与数据库结果里，{@link #dispatchById}
     * 的认领是幂等的：已被认领或不在待执行状态的任务直接跳过。</p>
     */
    @Scheduled(fixedDelayString = "${omnisynth.knowledge.task-poll-ms:1000}", initialDelay = 5000)
    public void dispatch() {
        for (int i = 0; i < DRAIN_LIMIT; i++) {
            String taskId = queue.pop();
            if (taskId == null) {
                break;
            }
            dispatchById(taskId);
        }
        for (KnowledgeTaskEntity task : taskStore.findDue(SCAN_LIMIT)) {
            dispatchById(task.getId());
        }
    }

    /** 认领并投递到解析线程池；线程池满时退回待执行 */
    private void dispatchById(String taskId) {
        KnowledgeTaskEntity task;
        try {
            task = taskStore.claim(taskId);
        } catch (Exception e) {
            log.warn("认领知识库任务失败：task={} 原因={}", taskId, e.getMessage());
            return;
        }
        if (task == null) {
            return;
        }
        try {
            ingestWorker.executeTask(task.getId());
        } catch (Exception e) {
            // 线程池队列已满等拒绝场景：任务退回待执行，不阻塞派发线程
            log.warn("知识库任务投递被拒绝，退回待执行：task={} 原因={}", taskId, e.getMessage());
            try {
                taskStore.release(taskId);
            } catch (Exception releaseError) {
                log.warn("知识库任务退回失败，等待僵尸回收：task={} 原因={}",
                        taskId, releaseError.getMessage());
            }
        }
    }
}

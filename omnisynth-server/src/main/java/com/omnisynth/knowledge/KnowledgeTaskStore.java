package com.omnisynth.knowledge;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.Ids;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 知识库任务持久化与状态流转（T-KB-09）。
 *
 * <p>集中管理任务生命周期，避免「提交方、派发器、执行器」各自改状态导致口径不一致：</p>
 * <ul>
 *   <li>{@link #submit} 先落库，事务提交后再推 Redis 唤醒；</li>
 *   <li>{@link #claim} 派发前认领并递增尝试次数；</li>
 *   <li>{@link #complete} / {@link #rescheduleOrFail} 执行结果回写，
 *       失败按 1 / 5 / 15 分钟退避，超过最大次数置「失败」；</li>
 *   <li>{@link #recover} 启动时把未完成任务重新排队。</li>
 * </ul>
 */
@Component
public class KnowledgeTaskStore {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeTaskStore.class);
    public static final String STATUS_PENDING = "待执行";
    public static final String STATUS_RUNNING = "处理中";
    public static final String STATUS_DONE = "已完成";
    public static final String STATUS_FAILED = "失败";
    public static final String STATUS_CANCELLED = "已取消";
    private static final int DEFAULT_MAX_ATTEMPTS = 3;

    private final KnowledgeTaskRepository repository;
    private final KnowledgeTaskQueue queue;
    private final ObjectMapper objectMapper;

    public KnowledgeTaskStore(KnowledgeTaskRepository repository,
                              KnowledgeTaskQueue queue,
                              ObjectMapper objectMapper) {
        this.repository = repository;
        this.queue = queue;
        this.objectMapper = objectMapper;
    }

    /**
     * 提交任务：先落库（持久化），事务提交后再推 Redis 唤醒。
     *
     * <p>与业务写入同事务：文档记录与任务记录要么都在、要么都不在，
     * 不会出现「文档已落库但任务丢失、文档永远待处理」的中间态。</p>
     */
    public String submit(String docId, String kbId, String type, String content,
                         List<KnowledgeDtos.PageSpan> spans) {
        LocalDateTime now = LocalDateTime.now();
        KnowledgeTaskEntity task = new KnowledgeTaskEntity();
        task.setId(Ids.next("ktk"));
        task.setDocId(docId);
        task.setKbId(kbId);
        task.setType(type == null || type.isBlank() ? "ingest" : type);
        task.setStatus(STATUS_PENDING);
        task.setAttempts(0);
        task.setMaxAttempts(DEFAULT_MAX_ATTEMPTS);
        task.setNextRunAt(now);
        task.setPayloadJson(encode(content, spans));
        task.setCreatedAt(now);
        task.setUpdatedAt(now);
        repository.save(task);
        String taskId = task.getId();
        Runnable wake = () -> queue.push(taskId);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    wake.run();
                }
            });
        } else {
            wake.run();
        }
        return taskId;
    }

    /** 按 ID 查询任务 */
    public KnowledgeTaskEntity get(String taskId) {
        return repository.findById(taskId).orElse(null);
    }

    /** 认领一个到期任务：置「处理中」并递增尝试次数；不在待执行或未到期时返回 null */
    @Transactional
    public KnowledgeTaskEntity claim(String taskId) {
        KnowledgeTaskEntity task = repository.findById(taskId).orElse(null);
        if (task == null || !STATUS_PENDING.equals(task.getStatus())) {
            return null;
        }
        // T-KB-16：已请求取消的任务不再认领，直接收敛为已取消
        if (Boolean.TRUE.equals(task.getCancelRequested())) {
            markCancelledEntity(task);
            return null;
        }
        LocalDateTime now = LocalDateTime.now();
        if (task.getNextRunAt() != null && task.getNextRunAt().isAfter(now)) {
            return null;
        }
        task.setStatus(STATUS_RUNNING);
        task.setAttempts(task.getAttempts() + 1);
        task.setUpdatedAt(now);
        return repository.save(task);
    }

    /** 投递被线程池拒绝：退回待执行，不消耗尝试次数，稍后重试 */
    @Transactional
    public void release(String taskId) {
        repository.findById(taskId).ifPresent(task -> {
            task.setStatus(STATUS_PENDING);
            task.setAttempts(Math.max(0, task.getAttempts() - 1));
            task.setNextRunAt(LocalDateTime.now().plusSeconds(5));
            task.setUpdatedAt(LocalDateTime.now());
            repository.save(task);
        });
    }

    /** 任务成功完成 */
    @Transactional
    public void complete(String taskId) {
        repository.findById(taskId).ifPresent(task -> {
            task.setStatus(STATUS_DONE);
            task.setLastError(null);
            task.setNextRunAt(null);
            task.setUpdatedAt(LocalDateTime.now());
            repository.save(task);
        });
    }

    /**
     * 任务失败：未达最大尝试次数则按退避重排，否则置为「失败」。
     *
     * @return true 表示已安排重试；false 表示重试耗尽，任务最终失败
     */
    @Transactional
    public boolean rescheduleOrFail(String taskId, String error) {
        KnowledgeTaskEntity task = repository.findById(taskId).orElse(null);
        if (task == null) {
            return false;
        }
        LocalDateTime now = LocalDateTime.now();
        task.setLastError(truncate(error, 480));
        task.setUpdatedAt(now);
        // T-KB-16：已请求取消的任务不再重试，直接收敛为已取消
        if (Boolean.TRUE.equals(task.getCancelRequested())) {
            markCancelledEntity(task);
            log.info("知识库任务已取消，不再重试：task={} doc={}", taskId, task.getDocId());
            return false;
        }
        if (task.getAttempts() >= task.getMaxAttempts()) {
            task.setStatus(STATUS_FAILED);
            task.setNextRunAt(null);
            repository.save(task);
            log.warn("知识库任务重试耗尽，置为失败：task={} doc={} 尝试={} 原因={}",
                    taskId, task.getDocId(), task.getAttempts(), task.getLastError());
            return false;
        }
        task.setStatus(STATUS_PENDING);
        task.setNextRunAt(now.plusMinutes(backoffMinutes(task.getAttempts())));
        repository.save(task);
        log.info("知识库任务退避重试：task={} doc={} 第 {} 次失败，{} 分钟后重试",
                taskId, task.getDocId(), task.getAttempts(), backoffMinutes(task.getAttempts()));
        return true;
    }

    /** 启动补偿：待执行与上次中断的处理中任务统一重新排队，立即到期 */
    @Transactional
    public int recover() {
        List<KnowledgeTaskEntity> unfinished =
                repository.findByStatusIn(List.of(STATUS_PENDING, STATUS_RUNNING));
        if (unfinished.isEmpty()) {
            return 0;
        }
        LocalDateTime now = LocalDateTime.now();
        for (KnowledgeTaskEntity task : unfinished) {
            // T-KB-16：重启前已请求取消的任务不再恢复，直接收敛为已取消
            if (Boolean.TRUE.equals(task.getCancelRequested())) {
                markCancelledEntity(task);
                continue;
            }
            // 上次进程中断时任务停在处理中：回到待执行重新派发，尝试次数保持真实累计
            task.setStatus(STATUS_PENDING);
            task.setNextRunAt(now);
            task.setUpdatedAt(now);
        }
        repository.saveAll(unfinished);
        return unfinished.size();
    }

    /**
     * 请求取消任务（T-KB-16）。
     *
     * <p>待执行任务直接置「已取消」；处理中任务只置取消标记，由 Worker 在阶段检查点退出并收敛。
     * 已完成 / 失败 / 已取消的任务返回 false。</p>
     */
    @Transactional
    public boolean requestCancel(String taskId) {
        KnowledgeTaskEntity task = repository.findById(taskId).orElse(null);
        if (task == null) {
            return false;
        }
        if (STATUS_DONE.equals(task.getStatus()) || STATUS_FAILED.equals(task.getStatus())
                || STATUS_CANCELLED.equals(task.getStatus())) {
            return false;
        }
        task.setCancelRequested(true);
        task.setUpdatedAt(LocalDateTime.now());
        if (STATUS_PENDING.equals(task.getStatus())) {
            markCancelledEntity(task);
        }
        repository.save(task);
        return true;
    }

    /**
     * 取消某文档的全部未完成任务（T-KB-16 / T-KB-15 停止解析）。
     *
     * @return 受影响任务数
     */
    @Transactional
    public int cancelForDoc(String docId) {
        List<KnowledgeTaskEntity> tasks = repository.findByDocId(docId);
        LocalDateTime now = LocalDateTime.now();
        int affected = 0;
        for (KnowledgeTaskEntity task : tasks) {
            if (STATUS_PENDING.equals(task.getStatus())) {
                task.setCancelRequested(true);
                markCancelledEntity(task);
                affected++;
            } else if (STATUS_RUNNING.equals(task.getStatus())) {
                task.setCancelRequested(true);
                task.setUpdatedAt(now);
                affected++;
            }
        }
        if (affected > 0) {
            repository.saveAll(tasks);
        }
        return affected;
    }

    /** 任务是否已被请求取消（Worker 阶段检查点调用，读库保证拿到最新标记） */
    public boolean isCancelRequested(String taskId) {
        KnowledgeTaskEntity task = repository.findById(taskId).orElse(null);
        return task != null && (Boolean.TRUE.equals(task.getCancelRequested())
                || STATUS_CANCELLED.equals(task.getStatus()));
    }

    /** 把任务收敛为「已取消」 */
    @Transactional
    public void markCancelled(String taskId) {
        repository.findById(taskId).ifPresent(task -> {
            markCancelledEntity(task);
            repository.save(task);
        });
    }

    private void markCancelledEntity(KnowledgeTaskEntity task) {
        LocalDateTime now = LocalDateTime.now();
        task.setStatus(STATUS_CANCELLED);
        task.setCancelRequested(true);
        task.setCancelledAt(now);
        task.setNextRunAt(null);
        task.setUpdatedAt(now);
    }

    /** 到期任务：数据库兜底扫描（Redis 不可用、退避到期、重启恢复都靠它） */
    public List<KnowledgeTaskEntity> findDue(int limit) {
        List<KnowledgeTaskEntity> due = repository
                .findTop50ByStatusAndNextRunAtLessThanEqualOrderByCreatedAtAsc(STATUS_PENDING, LocalDateTime.now());
        return due.size() <= limit ? due : due.subList(0, limit);
    }

    /** 删除文档时清理其任务 */
    public void deleteForDoc(String docId) {
        repository.deleteByDocId(docId);
    }

    /** 删除知识库时清理其任务 */
    public void deleteForKb(String kbId) {
        repository.deleteByKbId(kbId);
    }

    /** 解析任务载荷 */
    public TaskPayload payloadOf(KnowledgeTaskEntity task) {
        String json = task.getPayloadJson();
        if (json == null || json.isBlank()) {
            return new TaskPayload("", List.of());
        }
        try {
            TaskPayload payload = objectMapper.readValue(json, TaskPayload.class);
            return payload == null ? new TaskPayload("", List.of()) : payload;
        } catch (Exception e) {
            throw new IllegalStateException("任务载荷解析失败：" + e.getMessage());
        }
    }

    private String encode(String content, List<KnowledgeDtos.PageSpan> spans) {
        try {
            return objectMapper.writeValueAsString(
                    new TaskPayload(content == null ? "" : content, spans == null ? List.of() : spans));
        } catch (Exception e) {
            throw new IllegalStateException("任务载荷序列化失败：" + e.getMessage());
        }
    }

    /** 退避策略：第 1 次失败等 1 分钟，第 2 次 5 分钟，第 3 次 15 分钟 */
    private long backoffMinutes(int attempts) {
        if (attempts <= 1) {
            return 1;
        }
        return attempts == 2 ? 5 : 15;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    /** 任务载荷：正文与页码区间（页码区间可为空） */
    public record TaskPayload(String content, List<KnowledgeDtos.PageSpan> pageSpans) {
    }
}

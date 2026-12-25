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
    private static final String STATUS_PENDING = "待执行";
    private static final String STATUS_RUNNING = "处理中";
    private static final String STATUS_DONE = "已完成";
    private static final String STATUS_FAILED = "失败";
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
            // 上次进程中断时任务停在处理中：回到待执行重新派发，尝试次数保持真实累计
            task.setStatus(STATUS_PENDING);
            task.setNextRunAt(now);
            task.setUpdatedAt(now);
        }
        repository.saveAll(unfinished);
        return unfinished.size();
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

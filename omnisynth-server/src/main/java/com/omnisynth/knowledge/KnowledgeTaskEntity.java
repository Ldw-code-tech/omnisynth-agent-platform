package com.omnisynth.knowledge;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 知识库解析任务（T-KB-09）。
 *
 * <p>任务此前只存在于内存线程池，服务重启即丢失、队列满时还会阻塞提交线程。
 * 这里把任务落库作为唯一事实源：提交先写「待执行」，Redis 列表只负责
 * 提交后的即时唤醒；重启后按状态恢复，失败按 1 / 5 / 15 分钟退避重试。</p>
 *
 * <pre>
 * 待执行 → 处理中 → 已完成
 *                ↘ 待执行（退避重试，最多 3 次）→ 失败
 * </pre>
 */
@Getter
@Setter
@Entity
@Table(name = "os_knowledge_task", indexes = {
        @Index(name = "idx_kb_task_due", columnList = "status,nextRunAt"),
        @Index(name = "idx_kb_task_doc", columnList = "docId")
})
public class KnowledgeTaskEntity {

    @Id
    @Column(length = 64)
    private String id;

    /** 关联文档 ID */
    @Column(nullable = false, length = 64)
    private String docId;

    /** 所属知识库 ID */
    @Column(nullable = false, length = 64)
    private String kbId;

    /** 任务类型：ingest 首次入库 / reindex 重建索引 */
    @Column(nullable = false, length = 20)
    private String type = "ingest";

    /** 任务状态：待执行 / 处理中 / 已完成 / 失败 / 已取消 */
    @Column(nullable = false, length = 16)
    private String status = "待执行";

    /** 取消标记（T-KB-16）：处理中任务置 true，Worker 在阶段检查点退出并收敛为「已取消」 */
    private Boolean cancelRequested = false;

    /** 取消时间（T-KB-16） */
    private LocalDateTime cancelledAt;

    /** 已尝试次数：真正开始执行时递增，重启续跑不会重复计数 */
    private int attempts;

    /** 最大尝试次数：达到后置为失败 */
    private int maxAttempts = 3;

    /** 下次可执行时间：失败退避或重启恢复后重新排队 */
    private LocalDateTime nextRunAt;

    /** 最近一次失败原因 */
    @Column(length = 500)
    private String lastError;

    /**
     * 任务载荷：正文与页码区间 JSON。
     *
     * <p>重启后续跑必须能拿回正文，否则任务只能重新抓取原始来源，
     * 而网页/数据源重抓可能已不可达。载荷随任务落库保证续跑确定性。</p>
     */
    @Column(columnDefinition = "LONGTEXT")
    private String payloadJson;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}

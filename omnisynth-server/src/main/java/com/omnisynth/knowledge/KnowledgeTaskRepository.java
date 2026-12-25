package com.omnisynth.knowledge;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * 知识库解析任务仓储（T-KB-09）。
 */
public interface KnowledgeTaskRepository extends JpaRepository<KnowledgeTaskEntity, String> {

    /** 启动恢复：待执行与处理中（上次进程中断）的任务都要重新投递 */
    List<KnowledgeTaskEntity> findByStatusIn(Collection<String> statuses);

    /** 到期待执行任务：按创建时间顺序取一批，保证先提交先执行 */
    List<KnowledgeTaskEntity> findTop50ByStatusAndNextRunAtLessThanEqualOrderByCreatedAtAsc(
            String status, LocalDateTime now);

    /** 删除文档时清理其任务，避免对已删除文档继续续跑 */
    void deleteByDocId(String docId);

    /** 删除知识库时清理其全部任务 */
    void deleteByKbId(String kbId);
}

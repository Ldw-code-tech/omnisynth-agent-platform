package com.omnisynth.knowledge;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * 知识库文档仓储。
 */
public interface KnowledgeDocRepository extends JpaRepository<KnowledgeDocEntity, String> {

    /** 文档列表按上传时间倒序 */
    List<KnowledgeDocEntity> findByKbIdOrderByUploadedAtDesc(String kbId);

    /** 统计某知识库的文档数 */
    long countByKbId(String kbId);

    /** 删除知识库时级联清理文档 */
    void deleteByKbId(String kbId);

    /** 按状态筛选文档（T-M17-02）：用于「失败可重试」列表与僵尸任务巡检 */
    List<KnowledgeDocEntity> findByStatus(String status);

    /** 按状态批量统计（T-M17-24 统计看板：处理中 / 失败 数量） */
    long countByStatus(String status);
}

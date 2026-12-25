package com.omnisynth.knowledge;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

/**
 * 文档-标签关联仓储（T-KB-06）。
 */
public interface KnowledgeDocTagRepository extends JpaRepository<KnowledgeDocTagEntity, String> {

    /** 某文档的全部标签关联 */
    List<KnowledgeDocTagEntity> findByDocId(String docId);

    /** 批量取多篇文档的标签关联，避免列表页逐条查询 */
    List<KnowledgeDocTagEntity> findByDocIdIn(Collection<String> docIds);

    /** 按标签反查关联：用于「按标签筛选文档」与统计标签覆盖量 */
    List<KnowledgeDocTagEntity> findByTagId(String tagId);

    /** 删除文档时清理其标签关联 */
    void deleteByDocId(String docId);

    /** 批量重设文档标签前清理旧关联 */
    void deleteByDocIdIn(Collection<String> docIds);

    /** 删除标签时清理其全部关联 */
    void deleteByTagId(String tagId);

    /** 统计标签关联数量 */
    long countByTagId(String tagId);
}

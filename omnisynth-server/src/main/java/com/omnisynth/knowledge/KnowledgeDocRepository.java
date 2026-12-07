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
}

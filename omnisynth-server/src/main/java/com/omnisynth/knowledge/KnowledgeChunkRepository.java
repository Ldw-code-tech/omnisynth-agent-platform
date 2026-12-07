package com.omnisynth.knowledge;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * 知识切片仓储。
 */
public interface KnowledgeChunkRepository extends JpaRepository<KnowledgeChunkEntity, String> {

    /** 按知识库取全部切片：演示环境数据量小，直接在内存中评分 */
    List<KnowledgeChunkEntity> findByKbId(String kbId);

    /** 统计某知识库的切片数 */
    long countByKbId(String kbId);

    /** 删除知识库时级联清理切片 */
    void deleteByKbId(String kbId);
}

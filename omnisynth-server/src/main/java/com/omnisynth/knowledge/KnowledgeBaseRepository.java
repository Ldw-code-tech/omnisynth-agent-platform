package com.omnisynth.knowledge;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * 知识库仓储。
 */
public interface KnowledgeBaseRepository extends JpaRepository<KnowledgeBaseEntity, String> {

    /** 列表按更新时间倒序，最近维护的知识库排在前面 */
    List<KnowledgeBaseEntity> findAllByOrderByUpdatedAtDesc();

    /** 判断同名知识库是否已存在，避免重复创建 */
    boolean existsByName(String name);
}

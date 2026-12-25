package com.omnisynth.knowledge;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 知识切片版本快照仓储（T-KB-07）。
 */
public interface KnowledgeChunkVersionRepository extends JpaRepository<KnowledgeChunkVersionEntity, String> {

    /** 某切片的全部历史版本，新版本在前 */
    List<KnowledgeChunkVersionEntity> findByChunkIdOrderByVersionNoDesc(String chunkId);

    /** 按版本号取快照：回滚目标 */
    Optional<KnowledgeChunkVersionEntity> findByChunkIdAndVersionNo(String chunkId, int versionNo);

    /** 删除切片时清理其版本历史 */
    void deleteByChunkId(String chunkId);

    /** 批量清理（删除文档 / 重建索引时切片被整体替换） */
    void deleteByChunkIdIn(Collection<String> chunkIds);
}

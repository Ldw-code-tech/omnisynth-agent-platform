package com.omnisynth.knowledge;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * 知识库文件夹仓储（T-KB-06）。
 */
public interface KnowledgeFolderRepository extends JpaRepository<KnowledgeFolderEntity, String> {

    /** 按知识库取全部文件夹，同级按 sortNo 排序 */
    List<KnowledgeFolderEntity> findByKbIdOrderBySortNoAscIdAsc(String kbId);

    /** 判断同一父级下是否已有同名文件夹（同级重名会让路径冲突） */
    boolean existsByKbIdAndParentIdAndName(String kbId, String parentId, String name);

    /** 子文件夹数量：删除非空文件夹前校验 */
    long countByParentId(String parentId);

    /** 删除知识库时级联清理文件夹 */
    void deleteByKbId(String kbId);
}

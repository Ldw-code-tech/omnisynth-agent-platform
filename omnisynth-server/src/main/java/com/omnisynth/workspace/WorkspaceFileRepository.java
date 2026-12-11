package com.omnisynth.workspace;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

/**
 * 工作空间文件仓储（M1 / T-M1-08）。
 *
 * <p>所有查询都限定 {@code deleted=false}，软删除记录仅保留追溯，不参与列表。</p>
 */
public interface WorkspaceFileRepository extends JpaRepository<WorkspaceFileEntity, String> {

    Optional<WorkspaceFileEntity> findByWorkspaceIdAndPathAndDeletedFalse(String workspaceId, String path);

    /** 同层列表：目录条目优先由服务层排序 */
    List<WorkspaceFileEntity> findByWorkspaceIdAndParentPathAndDeletedFalse(String workspaceId, String parentPath);

    /** 目录树删除时按前缀匹配子项 */
    List<WorkspaceFileEntity> findByWorkspaceIdAndPathStartingWithAndDeletedFalse(String workspaceId, String prefix);

    /** 全量搜索（名称 / 路径 / 扩展名 / MIME），只返回文件 */
    @Query("""
            select f from WorkspaceFileEntity f
            where f.workspaceId = :workspaceId and f.deleted = false and f.entryType = 'FILE'
              and (:keyword is null or lower(f.name) like lower(concat('%', :keyword, '%'))
                   or lower(f.path) like lower(concat('%', :keyword, '%')))
              and (:ext is null or f.ext = :ext)
            order by f.updatedAt desc
            """)
    List<WorkspaceFileEntity> search(@Param("workspaceId") String workspaceId,
                                     @Param("keyword") String keyword,
                                     @Param("ext") String ext,
                                     PageRequest page);

    /** 按来源统计：产物归档列表与去重判断 */
    List<WorkspaceFileEntity> findByWorkspaceIdAndSourceAndSourceRefAndDeletedFalse(
            String workspaceId, String source, String sourceRef);

    /** 引用计数：@文件 解析时校验路径存在性，批量查询避免 N+1 */
    List<WorkspaceFileEntity> findByWorkspaceIdAndPathInAndDeletedFalse(String workspaceId, List<String> paths);

    long countByWorkspaceIdAndDeletedFalse(String workspaceId);

    long countByWorkspaceIdAndDeletedFalseAndEntryType(String workspaceId, String entryType);
}

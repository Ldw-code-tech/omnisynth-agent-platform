package com.omnisynth.workspace;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 工作空间仓储（M1 / T-M1-07）。
 */
public interface WorkspaceRepository extends JpaRepository<WorkspaceEntity, String> {

    /** 租户 + 归属维度 + 归属对象 唯一确定一个空间（与建表唯一键一致） */
    Optional<WorkspaceEntity> findByTenantIdAndScopeAndOwnerIdAndDeletedFalse(
            String tenantId, String scope, String ownerId);

    /** 用户可见的全部空间：本人空间 + 本人参与的项目空间（由 owner 维度区分） */
    List<WorkspaceEntity> findByTenantIdAndUserIdAndDeletedFalseOrderByCreatedAtDesc(
            String tenantId, String userId);

    /** 用户默认空间（首次登录自动创建） */
    Optional<WorkspaceEntity> findFirstByTenantIdAndUserIdAndIsDefaultTrueAndDeletedFalse(
            String tenantId, String userId);

    List<WorkspaceEntity> findByOwnerIdAndScopeAndDeletedFalse(String ownerId, String scope);

    Optional<WorkspaceEntity> findByIdAndDeletedFalse(String id);
}

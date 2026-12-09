package com.omnisynth.dispatch;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 项目组成员仓储。
 */
public interface DispatchProjectMemberRepository extends JpaRepository<DispatchProjectMemberEntity, String> {

    List<DispatchProjectMemberEntity> findByProjectIdAndTenantId(String projectId, String tenantId);

    List<DispatchProjectMemberEntity> findByUserIdAndTenantId(String userId, String tenantId);

    Optional<DispatchProjectMemberEntity> findByProjectIdAndUserIdAndTenantId(
            String projectId, String userId, String tenantId);

    void deleteByProjectIdAndTenantId(String projectId, String tenantId);
}

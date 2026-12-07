package com.omnisynth.system;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * 权限点仓储。
 */
public interface PermissionRepository extends JpaRepository<PermissionEntity, String> {

    List<PermissionEntity> findAllByOrderBySortAsc();
}

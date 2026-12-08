package com.omnisynth.system;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 租户菜单配置仓储：按租户隔离读取，菜单键在租户内唯一。
 */
public interface MenuConfigRepository extends JpaRepository<MenuConfigEntity, String> {

    List<MenuConfigEntity> findAllByTenantIdOrderBySortOrderAsc(String tenantId);

    Optional<MenuConfigEntity> findByTenantIdAndMenuKey(String tenantId, String menuKey);
}

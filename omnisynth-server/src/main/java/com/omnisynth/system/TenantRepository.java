package com.omnisynth.system;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * 租户仓储。
 */
public interface TenantRepository extends JpaRepository<TenantEntity, String> {

    List<TenantEntity> findAllByOrderByCreatedAtAsc();

    boolean existsByName(String name);
}

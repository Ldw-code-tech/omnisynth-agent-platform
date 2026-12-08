package com.omnisynth.system;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 角色仓储。
 */
public interface RoleRepository extends JpaRepository<RoleEntity, String> {

    List<RoleEntity> findAllByOrderByBuiltinDescRoleKeyAsc();

    Optional<RoleEntity> findByRoleKey(String roleKey);
}

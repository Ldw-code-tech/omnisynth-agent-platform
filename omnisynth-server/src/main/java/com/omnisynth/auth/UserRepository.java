package com.omnisynth.auth;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/**
 * 用户仓储。
 */
public interface UserRepository extends JpaRepository<UserEntity, String> {

    Optional<UserEntity> findByAccount(String account);

    /** 按姓名查询：知识库权限、部门归属等场景使用（姓名在演示数据中唯一） */
    Optional<UserEntity> findFirstByName(String name);

    boolean existsByAccount(String account);
}

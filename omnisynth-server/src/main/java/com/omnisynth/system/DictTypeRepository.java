package com.omnisynth.system;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/**
 * 字典类型仓储：类型编码全局唯一，供选项接口按编码反查。
 */
public interface DictTypeRepository extends JpaRepository<DictTypeEntity, String> {

    Optional<DictTypeEntity> findByCode(String code);

    boolean existsByCode(String code);

    boolean existsByCodeAndIdNot(String code, String id);
}

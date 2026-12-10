package com.omnisynth.system;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 字典项仓储：同一字典类型下 value 唯一，按排序值升序返回。
 */
public interface DictItemRepository extends JpaRepository<DictItemEntity, String> {

    List<DictItemEntity> findAllByTypeCodeOrderBySortOrderAsc(String typeCode);

    List<DictItemEntity> findAllByTypeCodeAndStatusOrderBySortOrderAsc(String typeCode, String status);

    Optional<DictItemEntity> findByTypeCodeAndValue(String typeCode, String value);

    boolean existsByTypeCodeAndValueAndIdNot(String typeCode, String value, String id);

    long countByTypeCode(String typeCode);

    void deleteByTypeCode(String typeCode);
}

package com.omnisynth.governance;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * 数据分级策略仓储。
 */
public interface DataPolicyRepository extends JpaRepository<DataPolicyEntity, String> {

    List<DataPolicyEntity> findAllByOrderByLevelAscCreatedAtDesc();
}

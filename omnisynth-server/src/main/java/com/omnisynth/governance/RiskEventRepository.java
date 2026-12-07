package com.omnisynth.governance;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * 风险事件仓储。
 */
public interface RiskEventRepository extends JpaRepository<RiskEventEntity, String> {

    List<RiskEventEntity> findAllByOrderByCreatedAtDesc();
}

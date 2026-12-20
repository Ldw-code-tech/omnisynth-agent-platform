package com.omnisynth.governance.gray;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * 放量变更流水仓储：按对象倒序取最近变更，用于观测面板的时间线。
 */
public interface GrayReleaseLogRepository extends JpaRepository<GrayReleaseLogEntity, String> {

    List<GrayReleaseLogEntity> findByTargetTypeAndTargetIdOrderByCreatedAtDesc(String targetType, String targetId);

    List<GrayReleaseLogEntity> findTop50ByOrderByCreatedAtDesc();
}

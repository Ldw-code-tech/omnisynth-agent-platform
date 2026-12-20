package com.omnisynth.governance.gray;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 放量策略仓储：按对象唯一命中，另支持按放量阶段筛选。
 */
public interface GrayReleaseRepository extends JpaRepository<GrayReleaseEntity, String> {

    Optional<GrayReleaseEntity> findByTargetTypeAndTargetId(String targetType, String targetId);

    List<GrayReleaseEntity> findAllByOrderByUpdatedAtDesc();

    List<GrayReleaseEntity> findByStatusOrderByUpdatedAtDesc(String status);
}

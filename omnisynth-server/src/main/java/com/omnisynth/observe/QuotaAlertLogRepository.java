package com.omnisynth.observe;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/** 配额告警记录仓储（T-M10-05） */
public interface QuotaAlertLogRepository extends JpaRepository<QuotaAlertLogEntity, String> {

    /** 取窗口期内该租户最近一次告警，用于去重判定 */
    Optional<QuotaAlertLogEntity> findTopByTenantIdAndCreatedAtAfterOrderByCreatedAtDesc(
            String tenantId, LocalDateTime since);

    List<QuotaAlertLogEntity> findByTenantIdOrderByCreatedAtDesc(String tenantId);
}

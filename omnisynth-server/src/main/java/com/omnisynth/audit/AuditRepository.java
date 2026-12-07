package com.omnisynth.audit;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * 审计日志仓储。
 */
public interface AuditRepository extends JpaRepository<AuditEntity, String> {

    /** 按时间倒序取最近 N 条，治理中心直接展示 */
    default List<AuditEntity> latest(int limit) {
        return findAllByOrderByTimeDesc(PageRequest.of(0, limit));
    }

    List<AuditEntity> findAllByOrderByTimeDesc(PageRequest pageRequest);

    /** 全量按时间倒序，供治理中心在内存中按条件过滤 */
    List<AuditEntity> findAllByOrderByTimeDesc();
}

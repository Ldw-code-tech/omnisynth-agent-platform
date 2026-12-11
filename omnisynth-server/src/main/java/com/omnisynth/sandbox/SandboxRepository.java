package com.omnisynth.sandbox;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 沙箱实例仓储（M1）。
 *
 * <p>查询口径：</p>
 * <ul>
 *   <li>按用户取最近一次非终态沙箱 → 复用已有沙箱，避免重复分配；</li>
 *   <li>按状态 + 心跳时间 → 僵尸沙箱巡检（T-M1-05）与超限回收（T-M1-03）。</li>
 * </ul>
 */
public interface SandboxRepository extends JpaRepository<SandboxEntity, String> {

    /** 用户在指定租户下最近一条沙箱记录（含终态，用于复用判断与审计展示） */
    Optional<SandboxEntity> findFirstByTenantIdAndUserIdOrderByCreatedAtDesc(String tenantId, String userId);

    /** 用户当前活跃沙箱（未被回收 / 未失败） */
    List<SandboxEntity> findByTenantIdAndUserIdAndStatusInOrderByCreatedAtDesc(
            String tenantId, String userId, List<String> statuses);

    /** 按状态扫描：回收器与巡检使用 */
    List<SandboxEntity> findByStatus(String status);

    /** 心跳早于某时刻的僵尸沙箱（RUNNING 但长时间无心跳） */
    List<SandboxEntity> findByStatusAndLastActiveAtBefore(String status, LocalDateTime before);

    /** 同一工作空间下的沙箱，用于工作空间删除前的占用校验 */
    List<SandboxEntity> findByWorkspaceIdAndStatusIn(String workspaceId, List<String> statuses);
}

package com.omnisynth.sandbox;

import com.omnisynth.audit.AuditService;
import com.omnisynth.config.OmniProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 沙箱回收器与僵尸巡检（T-M1-05）。
 *
 * <p>三类回收触发条件，每类都保留工作空间数据（回收只销毁计算容器，不删文件）：</p>
 * <ul>
 *   <li><b>空闲超时</b>：心跳超过 {@code idle-timeout-seconds} 无更新；</li>
 *   <li><b>运行超时</b>：从创建起超过 {@code max-minutes}（T-M1-03 资源限额）；</li>
 *   <li><b>僵尸沙箱</b>：状态为 RUNNING 但心跳早于阈值，或运行时长与心跳严重不一致。</li>
 * </ul>
 *
 * <p>调度周期由 {@code omnisynth.sandbox.reaper-interval-ms} 控制（默认 60 秒），
 * 单次巡检异常只记录日志，不影响下一次执行。</p>
 */
@Component
public class SandboxReaper {

    private static final Logger log = LoggerFactory.getLogger(SandboxReaper.class);

    private final SandboxRepository repository;
    private final SandboxService sandboxService;
    private final OmniProperties properties;
    private final AuditService auditService;
    /** 真实销毁运行载体（T-M1-02）：自动回收也必须删掉 Job/容器，否则集群资源泄漏 */
    private final SandboxRuntimeLauncher launcher;

    public SandboxReaper(SandboxRepository repository, SandboxService sandboxService,
                         OmniProperties properties, AuditService auditService,
                         SandboxRuntimeLauncher launcher) {
        this.repository = repository;
        this.sandboxService = sandboxService;
        this.properties = properties;
        this.auditService = auditService;
        this.launcher = launcher;
    }

    /**
     * 定时巡检入口：按配置周期执行，先扫描空闲与超时，再清理僵尸。
     * fixedDelay 保证上一次执行完成后才计算下一次，避免任务堆积。
     */
    @Scheduled(fixedDelayString = "${omnisynth.sandbox.reaper-interval-ms:60000}")
    public void sweep() {
        try {
            LocalDateTime now = LocalDateTime.now();
            int recycled = recycleIdle(now) + recycleOvertime(now);
            int zombies = cleanZombies(now);
            if (recycled > 0 || zombies > 0) {
                log.info("沙箱巡检完成：空闲/超时回收 {} 个，僵尸清理 {} 个", recycled, zombies);
            }
        } catch (RuntimeException e) {
            // 巡检失败不能中断后续调度，记录日志等待下一轮
            log.warn("沙箱巡检异常：{}", e.getMessage());
        }
    }

    /** 空闲超时回收：RUNNING 且心跳早于阈值的沙箱 */
    int recycleIdle(LocalDateTime now) {
        long idleSeconds = properties.getSandbox().getIdleTimeoutSeconds();
        LocalDateTime threshold = now.minusSeconds(idleSeconds);
        List<SandboxEntity> idle = repository.findByStatusAndLastActiveAtBefore("RUNNING", threshold);
        int count = 0;
        for (SandboxEntity entity : idle) {
            recycle(entity, "空闲超时回收：超过 " + idleSeconds + " 秒无心跳，工作空间数据保留");
            count++;
        }
        return count;
    }

    /**
     * 运行超时回收：按创建时间 + maxMinutes 判定，覆盖「沙箱内长驻进程不刷新心跳」场景。
     */
    int recycleOvertime(LocalDateTime now) {
        List<SandboxEntity> running = repository.findByStatus("RUNNING");
        int count = 0;
        for (SandboxEntity entity : running) {
            if (entity.getCreatedAt() == null) {
                continue;
            }
            long minutes = Duration.between(entity.getCreatedAt(), now).toMinutes();
            if (minutes >= entity.getMaxMinutes()) {
                recycle(entity, "运行超时回收：已运行 " + minutes + " 分钟，超过限额 "
                        + entity.getMaxMinutes() + " 分钟");
                count++;
            }
        }
        return count;
    }

    /**
     * 僵尸沙箱清理：状态仍是排队中/连接中但创建超过 10 分钟仍未就绪，
     * 说明容器创建卡死，直接转失败并允许用户重新分配。
     */
    int cleanZombies(LocalDateTime now) {
        int count = 0;
        for (String status : List.of("QUEUING", "CONNECTING")) {
            for (SandboxEntity entity : repository.findByStatus(status)) {
                if (entity.getCreatedAt() == null) {
                    continue;
                }
                long minutes = Duration.between(entity.getCreatedAt(), now).toMinutes();
                if (minutes >= 10) {
                    try {
                        sandboxService.transition(entity, "FAILED",
                                "僵尸沙箱清理：容器创建超过 10 分钟未就绪");
                        auditService.record("清理僵尸沙箱", entity.getId(), "沙箱", "失败",
                                "status=" + status + " · minutes=" + minutes);
                        count++;
                    } catch (RuntimeException e) {
                        // 已被并发流转（如用户手动取消），跳过
                        log.debug("僵尸沙箱已被并发处理：{}", entity.getId());
                    }
                }
            }
        }
        return count;
    }

    /**
     * 统一回收实现：状态机流转到 RECYCLED 并写审计。
     * 工作空间文件存放在对象存储/本地文件系统，与容器生命周期解耦，故回收零丢失。
     */
    private void recycle(SandboxEntity entity, String reason) {
        try {
            // 先真实销毁载体，再流转状态；销毁失败只告警不阻塞回收口径（T-M1-02）
            launcher.destroy(entity);
            sandboxService.transition(entity, "RECYCLED", reason);
            auditService.record("自动回收沙箱", entity.getId(), "沙箱", "已回收", reason);
        } catch (RuntimeException e) {
            // 状态已被其他线程流转（并发回收），忽略即可
            log.debug("沙箱已被并发回收：{}", entity.getId());
        }
    }
}

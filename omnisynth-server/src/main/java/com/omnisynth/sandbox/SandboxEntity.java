package com.omnisynth.sandbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 执行沙箱实例（M1 / T-M1-01 ~ T-M1-06）。
 *
 * <p>一条记录代表一次「排队中 → 连接中 → 运行中 → 已回收」的完整生命周期：
 * 分配时写入资源限额与运行时形态，运行中由心跳刷新 lastActiveAt，
 * 回收时保留记录（软回收）以便审计与断点重建，绝不物理删除。</p>
 *
 * <p>运行时形态三选一：</p>
 * <ul>
 *   <li>K8S：K8s Job + gVisor(runsc) 动态创建 Pod，生产环境标准形态；</li>
 *   <li>DOCKER：无 K8s 集群时的降级形态（degraded=true 并返回降级标记）；</li>
 *   <li>LOCAL：连 Docker 也不可用时的最后兜底，沙箱能力受限（仅文件与受限命令）。</li>
 * </ul>
 */
@Getter
@Setter
@Entity
@Table(name = "os_sandbox")
public class SandboxEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 40)
    private String tenantId;

    @Column(nullable = false, length = 40)
    private String userId;

    /** 所属工作空间：沙箱数据卷挂载到该工作空间目录，回收后数据零丢失 */
    @Column(length = 64)
    private String workspaceId;

    /** 关联执行 ID（任务/工作流）；独立调试沙箱为空 */
    @Column(length = 64)
    private String executionId;

    /** 运行时形态：K8S / DOCKER / LOCAL */
    @Column(nullable = false, length = 10)
    private String runtime = "DOCKER";

    /** 是否降级（无 K8s 集群时为 true，接口需把降级标记回传给前端） */
    @Column(nullable = false)
    private boolean degraded = false;

    /**
     * 状态机（只允许以下流转，禁止跳跃）：
     * QUEUING 排队中 → CONNECTING 连接中 → RUNNING 运行中 → RECYCLED 已回收；
     * 任意非终态在分配或重建失败时转 FAILED。
     */
    @Column(nullable = false, length = 12)
    private String status = "QUEUING";

    @Column(length = 200)
    private String image;

    /** K8s 命名空间 */
    @Column(length = 80)
    private String namespace;

    /** Pod 名称 / Docker 容器名 */
    @Column(length = 120)
    private String podName;

    /** 容器运行时 ID，用于日志拉取与重建判断 */
    @Column(length = 120)
    private String containerId;

    /**
     * 运行载体名称（T-M1-02）：K8s Job 名 / Docker 容器名 / 本地受限执行目录名。
     * 分配时由 {@link SandboxRuntimeLauncher} 真实创建后回填，回收与重建都据此操作真实载体。
     */
    @Column(length = 160)
    private String runtimeHandle;

    /**
     * 运行载体落点说明：命名空间 + Job、容器短 ID、本地执行根目录。
     * 用于运维排查与前端「沙箱安全」面板展示，避免只能翻日志定位。
     */
    @Column(length = 300)
    private String runtimeEndpoint;

    /** CPU 限额（毫核，1000 = 1 核） */
    @Column(nullable = false)
    private int cpuMilli = 1000;

    /** 内存限额（MB） */
    @Column(nullable = false)
    private int memoryMb = 2048;

    /** 磁盘限额（MB） */
    @Column(nullable = false)
    private int diskMb = 1024;

    /** 单次运行最长时长（分钟），到期强制回收（T-M1-03） */
    @Column(nullable = false)
    private int maxMinutes = 60;

    /** 出口网络策略 JSON（T-M1-13 / T-M1-14） */
    @Column(columnDefinition = "TEXT")
    private String networkPolicyJson;

    /** 状态说明：最近一次流转原因（降级原因 / 失败原因 / 回收原因） */
    @Column(length = 300)
    private String statusMessage;

    /** 累计使用时长（秒），超限判定与审计用 */
    @Column(nullable = false)
    private long usedSeconds = 0;

    /** 最近心跳时间：空闲超时回收（T-M1-05）依据此字段 */
    private LocalDateTime lastActiveAt;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    private LocalDateTime recycledAt;

    /** 异常重建次数（T-M1-06），超过阈值则不再自动重建，转人工介入 */
    @Column(nullable = false)
    private int recoverCount = 0;

    /** 是否处于终态（已回收 / 失败）：终态不可再流转 */
    public boolean terminal() {
        return "RECYCLED".equals(status) || "FAILED".equals(status);
    }

    /**
     * 状态机校验：只允许相邻流转。
     *
     * @param target 目标状态
     * @return 是否允许流转
     */
    public boolean canTransitionTo(String target) {
        if (target == null || target.isBlank() || terminal()) {
            return false;
        }
        return switch (status) {
            case "QUEUING" -> "CONNECTING".equals(target) || "FAILED".equals(target);
            // 载体创建失败时直接从连接中转回收（记录保留，便于审计与重建）
            case "CONNECTING" -> "RUNNING".equals(target) || "FAILED".equals(target)
                    || "RECYCLED".equals(target);
            case "RUNNING" -> "RECYCLED".equals(target) || "FAILED".equals(target)
                    || "CONNECTING".equals(target); // 重建场景回到连接中
            default -> false;
        };
    }
}

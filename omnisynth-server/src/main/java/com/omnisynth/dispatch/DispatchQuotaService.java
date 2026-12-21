package com.omnisynth.dispatch;

import com.omnisynth.common.BizException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * 租户级调度并发闸门（T-M7-11）。
 *
 * <p>定时任务集中到整点会形成洪峰，若无上限会挤占工作流引擎线程池。
 * 这里按租户发许可：拿得到就执行，拿不到就让本次触发延后一个短周期重排，
 * 形成「先排队、错峰跑」的效果，排队不消耗失败重试次数。</p>
 *
 * <p>许可在进程内维护，集群下每实例各限一份，实际并发上限为「单实例上限 × 实例数」；
 * 跨实例的严格配额由调度分片与任务状态机兜底，不额外引入分布式锁组件。
 * 同时承载失败重试退避参数（T-M7-07），保证重试节奏可统一配置。</p>
 *
 * <p>T-M7-06 的分片与故障转移也收在这里，与限流共用同一份「谁在跑哪个任务」的视图：</p>
 * <ul>
 *   <li>分片：绕过 Quartz 的补跑动作按任务 ID 稳定散列，只由归属实例执行；</li>
 *   <li>故障转移：任务级租约带 TTL，持有者失联后租约过期，其它实例可接管执行。</li>
 * </ul>
 */
@Service
public class DispatchQuotaService {

    /** 单租户同时执行的调度任务上限，默认 2，避免定时任务把引擎线程池吃满 */
    private final int maxConcurrentPerTenant;
    /** 失败重试上限 */
    private final int maxRetry;
    /** 退避基数（秒）：第 n 次重试等待 base × 2^(n-1)，最多 5 分钟 */
    private final long retryBaseSeconds;
    /** 排队重排间隔（秒） */
    private final long busyRetrySeconds;
    /** 调度分片总数（T-M7-06）：1 表示不分片 */
    private final int shardTotal;
    /** 当前实例分片序号，从 0 开始 */
    private final int shardIndex;
    /** 其它实例在途租约的有效期（秒），过期即视为对方已失联 */
    private final long leaseSeconds;

    private final Map<String, Semaphore> permits = new ConcurrentHashMap<>();
    /** 任务级在途租约：taskId → 持有者与到期时间（T-M7-06 故障转移依据） */
    private final Map<String, Lease> leases = new ConcurrentHashMap<>();

    @org.springframework.beans.factory.annotation.Autowired
    public DispatchQuotaService(
            @Value("${omnisynth.schedule.max-concurrent-per-tenant:2}") int maxConcurrentPerTenant,
            @Value("${omnisynth.schedule.max-retry:3}") int maxRetry,
            @Value("${omnisynth.schedule.retry-base-seconds:60}") long retryBaseSeconds,
            @Value("${omnisynth.schedule.busy-retry-seconds:30}") long busyRetrySeconds,
            @Value("${omnisynth.schedule.shard-total:1}") int shardTotal,
            @Value("${omnisynth.schedule.shard-index:0}") int shardIndex,
            @Value("${omnisynth.schedule.lease-seconds:300}") long leaseSeconds) {
        this.maxConcurrentPerTenant = Math.max(1, maxConcurrentPerTenant);
        this.maxRetry = Math.max(0, maxRetry);
        this.retryBaseSeconds = Math.max(1, retryBaseSeconds);
        this.busyRetrySeconds = Math.max(5, busyRetrySeconds);
        this.shardTotal = Math.max(1, shardTotal);
        this.shardIndex = Math.min(Math.max(0, shardIndex), this.shardTotal - 1);
        this.leaseSeconds = Math.max(1, leaseSeconds);
    }

    /** 兼容旧签名：默认单分片、无在途租约 */
    public DispatchQuotaService(int maxConcurrentPerTenant, int maxRetry, long retryBaseSeconds, long busyRetrySeconds) {
        this(maxConcurrentPerTenant, maxRetry, retryBaseSeconds, busyRetrySeconds, 1, 0, 300);
    }

    /** 申请执行许可；超限抛 429，由调用方转为排队 */
    public void acquire(String tenantId) {
        Semaphore semaphore = permits.computeIfAbsent(key(tenantId),
                ignored -> new Semaphore(maxConcurrentPerTenant, true));
        if (!semaphore.tryAcquire()) {
            throw new BizException(429,
                    "当前租户定时任务并发已达上限 " + maxConcurrentPerTenant + "，本次执行进入排队");
        }
    }

    public void release(String tenantId) {
        Semaphore semaphore = permits.get(key(tenantId));
        if (semaphore != null) {
            semaphore.release();
        }
    }

    /** 当前租户在跑的任务数，用于监控与测试 */
    public int inFlight(String tenantId) {
        Semaphore semaphore = permits.get(key(tenantId));
        return semaphore == null ? 0 : maxConcurrentPerTenant - semaphore.availablePermits();
    }

    public int maxRetry() {
        return maxRetry;
    }

    /**
     * 第 attempt 次失败后的退避秒数（从 1 开始计）：指数退避。
     *
     * <p>第 1 次失败等 base，之后每失败一次翻倍（base × 2^(attempt-1)），
     * 上限 300 秒。指数而非线性，是为了让「外部依赖长时间不可用」的场景
     * 迅速把重试间隔拉长，避免高频重试把配额与对方服务一起打挂。</p>
     */
    public long retryDelaySeconds(int attempt) {
        int step = Math.max(1, attempt) - 1;
        // 右移等价于 2 的幂，同时天然防止移位溢出
        long factor = step >= 20 ? Long.MAX_VALUE : 1L << step;
        long delay = retryBaseSeconds > Long.MAX_VALUE / factor ? Long.MAX_VALUE : retryBaseSeconds * factor;
        return Math.min(300, delay);
    }

    public long busyRetrySeconds() {
        return busyRetrySeconds;
    }

    public int maxConcurrentPerTenant() {
        return maxConcurrentPerTenant;
    }

    /** 等待指定时长获取许可，供测试与同步补跑场景使用 */
    public boolean tryAcquire(String tenantId, long timeoutMillis) throws InterruptedException {
        Semaphore semaphore = permits.computeIfAbsent(key(tenantId),
                ignored -> new Semaphore(maxConcurrentPerTenant, true));
        return semaphore.tryAcquire(timeoutMillis, TimeUnit.MILLISECONDS);
    }

    private String key(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? "default" : tenantId;
    }

    /* ============================================================
     * T-M7-06 调度分片与故障转移
     * ============================================================ */

    /**
     * 任务是否归属当前实例分片。
     *
     * <p>Quartz 集群本身已保证「同一个 Trigger 只被一个实例取走」，分片解决的是另一件事：
     * 启动补偿、错过任务补跑这类「绕过 Quartz 直接扫库」的动作，如果不分片，
     * N 个实例会同时补跑同一条任务，产出 N 份重复执行。这里按任务 ID 稳定散列，
     * 每个实例只处理属于自己的那一份，多实例扩容后重新分配也不会重复。</p>
     */
    public boolean ownsShard(String taskId) {
        if (shardTotal <= 1) {
            return true;
        }
        return Math.floorMod(taskId == null ? 0 : taskId.hashCode(), shardTotal) == shardIndex;
    }

    public int shardTotal() {
        return shardTotal;
    }

    public int shardIndex() {
        return shardIndex;
    }

    /**
     * 尝试占用任务执行租约，成功表示当前实例负责本次执行。
     *
     * <p>故障转移的判定完全落在租约里：</p>
     * <ul>
     *   <li>无人持有 → 直接占用；</li>
     *   <li>自己持有 → 视为重入（同一实例的重试），续期后继续；</li>
     *   <li>他人持有且未过期 → 放弃本次执行，避免与存活实例抢跑；</li>
     *   <li>他人持有但已过期 → 判定对方实例失联（宕机/被杀），接管执行。</li>
     * </ul>
     * 租约带 TTL，因此不需要额外的实例心跳表，进程消失后租约自然失效。
     */
    public boolean tryAcquireLease(String taskId) {
        String owner = instanceId();
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime deadline = now.plusSeconds(leaseSeconds);
        boolean[] acquired = {false};
        leases.compute(taskId == null ? "" : taskId, (id, current) -> {
            if (current == null || current.owner().equals(owner) || !current.expireAt().isAfter(now)) {
                acquired[0] = true;
                return new Lease(owner, deadline);
            }
            return current;
        });
        return acquired[0];
    }

    /** 释放任务租约，仅持有者可释放 */
    public void releaseLease(String taskId) {
        String owner = instanceId();
        leases.computeIfPresent(taskId == null ? "" : taskId,
                (id, current) -> current.owner().equals(owner) ? null : current);
    }

    /** 续期在途租约，长任务执行期间定期调用，避免被其它实例判定为失联而接管 */
    public boolean renewLease(String taskId) {
        String owner = instanceId();
        LocalDateTime deadline = LocalDateTime.now().plusSeconds(leaseSeconds);
        boolean[] renewed = {false};
        leases.computeIfPresent(taskId == null ? "" : taskId, (id, current) -> {
            if (current.owner().equals(owner)) {
                renewed[0] = true;
                return new Lease(owner, deadline);
            }
            return current;
        });
        return renewed[0];
    }

    /** 当前未过期的在途任务数，用于监控与测试 */
    public int activeLeases() {
        LocalDateTime now = LocalDateTime.now();
        return (int) leases.values().stream().filter(lease -> lease.expireAt().isAfter(now)).count();
    }

    public long leaseSeconds() {
        return leaseSeconds;
    }

    /**
     * 实例标识：容器内取主机名，本地开发取进程标识。
     *
     * <p>不用随机 UUID——同一实例在重启前后必须能被识别为「不同持有者」，
     * 而同一实例内的多次调用必须稳定，主机名 + PID 满足这两点。</p>
     */
    private String instanceId() {
        String host = System.getenv("HOSTNAME");
        if (host == null || host.isBlank()) {
            host = "local";
        }
        return host + "-" + ProcessHandle.current().pid();
    }

    private record Lease(String owner, LocalDateTime expireAt) {
    }
}

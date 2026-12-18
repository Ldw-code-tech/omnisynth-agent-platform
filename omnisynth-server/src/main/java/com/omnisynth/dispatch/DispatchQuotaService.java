package com.omnisynth.dispatch;

import com.omnisynth.common.BizException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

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
 */
@Service
public class DispatchQuotaService {

    /** 单租户同时执行的调度任务上限，默认 2，避免定时任务把引擎线程池吃满 */
    private final int maxConcurrentPerTenant;
    /** 失败重试上限 */
    private final int maxRetry;
    /** 退避基数（秒）：第 n 次重试等待 base × n，最多 5 分钟 */
    private final long retryBaseSeconds;
    /** 排队重排间隔（秒） */
    private final long busyRetrySeconds;

    private final Map<String, Semaphore> permits = new ConcurrentHashMap<>();

    public DispatchQuotaService(
            @Value("${omnisynth.schedule.max-concurrent-per-tenant:2}") int maxConcurrentPerTenant,
            @Value("${omnisynth.schedule.max-retry:3}") int maxRetry,
            @Value("${omnisynth.schedule.retry-base-seconds:60}") long retryBaseSeconds,
            @Value("${omnisynth.schedule.busy-retry-seconds:30}") long busyRetrySeconds) {
        this.maxConcurrentPerTenant = Math.max(1, maxConcurrentPerTenant);
        this.maxRetry = Math.max(0, maxRetry);
        this.retryBaseSeconds = Math.max(1, retryBaseSeconds);
        this.busyRetrySeconds = Math.max(5, busyRetrySeconds);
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

    /** 第 attempt 次失败后的退避秒数（从 1 开始计），上限 300 秒 */
    public long retryDelaySeconds(int attempt) {
        return Math.min(300, retryBaseSeconds * Math.max(1, attempt));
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
}

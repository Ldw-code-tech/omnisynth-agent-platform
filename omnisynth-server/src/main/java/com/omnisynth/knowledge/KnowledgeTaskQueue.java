package com.omnisynth.knowledge;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 知识库任务唤醒队列（T-KB-09，Redis 实现）。
 *
 * <p>定位：只做「提交后即时唤醒」的加速通道，任务状态与续跑完全以
 * 数据库 {@code os_knowledge_task} 为准。因此这里刻意做成弱依赖：</p>
 * <ul>
 *   <li>Redis 不可用（本地 dev 未启动、网络抖动）时自动进入冷却期，
 *       期间不再尝试连接，避免每次提交都等连接超时；</li>
 *   <li>任务不因 Redis 故障丢失——数据库轮询会按 next_run_at 兜底派发。</li>
 * </ul>
 */
@Component
public class KnowledgeTaskQueue {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeTaskQueue.class);
    /** Redis 列表键：待唤醒的任务 ID，先进先出 */
    private static final String QUEUE_KEY = "omni:knowledge:task:queue";
    /** 连接失败后的冷却时长：期间直接走数据库轮询，不再试探 Redis */
    private static final long COOLDOWN_MILLIS = 60_000L;

    private final StringRedisTemplate redis;
    /** 冷却截止时间戳：小于当前时间表示可以尝试访问 Redis */
    private volatile long cooldownUntil;

    public KnowledgeTaskQueue(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** 提交任务后推入队列，唤醒派发器立即处理 */
    public void push(String taskId) {
        if (taskId == null || taskId.isBlank() || coolingDown()) {
            return;
        }
        try {
            redis.opsForList().leftPush(QUEUE_KEY, taskId);
        } catch (Exception e) {
            enterCooldown("入队", e);
        }
    }

    /** 取一个待唤醒任务 ID；队列空、冷却中或 Redis 异常时返回 null */
    public String pop() {
        if (coolingDown()) {
            return null;
        }
        try {
            return redis.opsForList().rightPop(QUEUE_KEY);
        } catch (Exception e) {
            enterCooldown("出队", e);
            return null;
        }
    }

    /** Redis 当前是否可用（最近一次访问成功且不在冷却期） */
    public boolean available() {
        return !coolingDown();
    }

    private boolean coolingDown() {
        return System.currentTimeMillis() < cooldownUntil;
    }

    private void enterCooldown(String action, Exception e) {
        cooldownUntil = System.currentTimeMillis() + COOLDOWN_MILLIS;
        log.warn("知识库任务队列 Redis {}失败，{} 秒内降级为数据库轮询：{}",
                action, COOLDOWN_MILLIS / 1000, e.getMessage());
    }
}

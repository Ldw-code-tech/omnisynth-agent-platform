package com.omnisynth.engine;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 执行事件推送中心（SSE）。
 *
 * <p>前端画布与执行详情页通过 {@code GET /api/v1/executions/{id}/events} 建立长连接，
 * 节点状态变化、HITL 挂起、执行结束都会实时推送，避免高频轮询。</p>
 *
 * <p>单实例内存实现；多实例部署时改为 Redis Pub/Sub 广播（接口不变）。</p>
 */
@Component
public class ExecutionEventHub {

    private static final Logger log = LoggerFactory.getLogger(ExecutionEventHub.class);
    /** SSE 连接超时：2 分钟无事件会由容器关闭，前端自动重连并重新拉取快照 */
    private static final long TIMEOUT_MS = 120_000L;

    private final Map<String, List<SseEmitter>> emitters = new ConcurrentHashMap<>();

    /** 订阅某次执行的事件流 */
    public SseEmitter subscribe(String executionId) {
        SseEmitter emitter = new SseEmitter(TIMEOUT_MS);
        emitters.computeIfAbsent(executionId, key -> new CopyOnWriteArrayList<>()).add(emitter);

        Runnable cleanup = () -> remove(executionId, emitter);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(error -> cleanup.run());
        return emitter;
    }

    /** 推送事件：type 作为事件名，data 由 Spring 序列化为 JSON */
    public void publish(String executionId, String type, Object data) {
        List<SseEmitter> list = emitters.get(executionId);
        if (list == null || list.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : list) {
            try {
                emitter.send(SseEmitter.event().name(type).data(data));
            } catch (IOException | IllegalStateException e) {
                // 客户端断开属正常现象，移除失效连接即可
                log.debug("SSE 连接已断开：execution={}", executionId);
                remove(executionId, emitter);
            }
        }
    }

    /** 执行结束后关闭全部连接，避免连接泄漏 */
    public void complete(String executionId) {
        List<SseEmitter> list = emitters.remove(executionId);
        if (list == null) {
            return;
        }
        for (SseEmitter emitter : list) {
            try {
                emitter.complete();
            } catch (RuntimeException ignored) {
                // 已关闭的连接忽略
            }
        }
    }

    private void remove(String executionId, SseEmitter emitter) {
        List<SseEmitter> list = emitters.get(executionId);
        if (list != null) {
            list.remove(emitter);
            if (list.isEmpty()) {
                emitters.remove(executionId);
            }
        }
    }
}

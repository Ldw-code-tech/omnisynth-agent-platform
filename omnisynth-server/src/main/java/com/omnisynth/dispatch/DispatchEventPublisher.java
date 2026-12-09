package com.omnisynth.dispatch;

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
 * 调度任务事件推送中心（SSE）。
 *
 * <p>任务详情页通过 {@code GET /api/v1/dispatch/tasks/{id}/events/stream} 建立长连接，
 * 派发、委派、评论、状态流转和执行结果都会实时推送。
 * 单实例内存实现；多实例部署可替换为 Redis Pub/Sub，接口保持不变。</p>
 */
@Component
public class DispatchEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(DispatchEventPublisher.class);
    private static final long TIMEOUT_MS = 120_000L;

    private final Map<String, List<SseEmitter>> emitters = new ConcurrentHashMap<>();

    /** 订阅某任务的时间线事件流 */
    public SseEmitter subscribe(String taskId) {
        SseEmitter emitter = new SseEmitter(TIMEOUT_MS);
        emitters.computeIfAbsent(taskId, key -> new CopyOnWriteArrayList<>()).add(emitter);
        Runnable cleanup = () -> remove(taskId, emitter);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(error -> cleanup.run());
        return emitter;
    }

    /** 推送事件：事件名为事件类型，data 为事件视图 */
    public void publish(String taskId, String type, Object data) {
        List<SseEmitter> list = emitters.get(taskId);
        if (list == null || list.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : list) {
            try {
                emitter.send(SseEmitter.event().name(type).data(data));
            } catch (IOException | IllegalStateException e) {
                log.debug("调度 SSE 连接已断开：task={}", taskId);
                remove(taskId, emitter);
            }
        }
    }

    /** 任务关闭时清理连接 */
    public void complete(String taskId) {
        List<SseEmitter> list = emitters.remove(taskId);
        if (list == null) {
            return;
        }
        for (SseEmitter emitter : list) {
            try {
                emitter.complete();
            } catch (RuntimeException ignored) {
                // 已断开连接忽略
            }
        }
    }

    private void remove(String taskId, SseEmitter emitter) {
        List<SseEmitter> list = emitters.get(taskId);
        if (list != null) {
            list.remove(emitter);
            if (list.isEmpty()) {
                emitters.remove(taskId);
            }
        }
    }
}

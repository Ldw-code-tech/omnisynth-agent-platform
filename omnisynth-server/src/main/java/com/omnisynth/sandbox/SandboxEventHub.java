package com.omnisynth.sandbox;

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
 * 沙箱状态推送中心（SSE，T-M1-04）。
 *
 * <p>前端沙箱面板通过 {@code GET /api/v1/sandboxes/{id}/events} 建立长连接，
 * 状态机每次流转（排队中 → 连接中 → 运行中 → 已回收）都会实时推送，
 * 保证「状态流转无跳跃、前端 3s 内可见」的验收口径。</p>
 *
 * <p>单实例内存实现；多实例部署时改为 Redis Pub/Sub（接口不变，
 * 与一期 {@code ExecutionEventHub} 保持同一模式）。</p>
 */
@Component
public class SandboxEventHub {

    private static final Logger log = LoggerFactory.getLogger(SandboxEventHub.class);
    /** SSE 连接超时：2 分钟无事件由容器关闭，前端自动重连并重新拉取快照 */
    private static final long TIMEOUT_MS = 120_000L;

    private final Map<String, List<SseEmitter>> emitters = new ConcurrentHashMap<>();

    /** 订阅某个沙箱的状态事件流 */
    public SseEmitter subscribe(String sandboxId) {
        SseEmitter emitter = new SseEmitter(TIMEOUT_MS);
        emitters.computeIfAbsent(sandboxId, key -> new CopyOnWriteArrayList<>()).add(emitter);
        Runnable cleanup = () -> remove(sandboxId, emitter);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(error -> cleanup.run());
        return emitter;
    }

    /** 推送事件：type 作为事件名（status / snapshot），data 由 Spring 序列化为 JSON */
    public void publish(String sandboxId, String type, Object data) {
        List<SseEmitter> list = emitters.get(sandboxId);
        if (list == null || list.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : list) {
            try {
                emitter.send(SseEmitter.event().name(type).data(data));
            } catch (IOException | IllegalStateException e) {
                // 客户端断开属正常现象，移除失效连接即可
                log.debug("沙箱 SSE 连接已断开：sandbox={}", sandboxId);
                remove(sandboxId, emitter);
            }
        }
    }

    /** 沙箱进入终态（已回收 / 失败）后关闭连接，避免连接泄漏 */
    public void complete(String sandboxId) {
        List<SseEmitter> list = emitters.remove(sandboxId);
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

    private void remove(String sandboxId, SseEmitter emitter) {
        List<SseEmitter> list = emitters.get(sandboxId);
        if (list != null) {
            list.remove(emitter);
            if (list.isEmpty()) {
                emitters.remove(sandboxId);
            }
        }
    }
}

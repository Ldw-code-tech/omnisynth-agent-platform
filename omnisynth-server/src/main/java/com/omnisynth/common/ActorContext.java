package com.omnisynth.common;

/**
 * 当前操作人上下文。
 *
 * <p>由鉴权拦截器在请求进入时写入，业务层（审计留痕、发起人、订阅归属）直接读取。
 * 使用 ThreadLocal 保证同一次请求内共享，请求结束后必须清理，避免线程池复用导致串号。</p>
 */
public final class ActorContext {

    private static final ThreadLocal<String> ACTOR = new ThreadLocal<>();

    private ActorContext() {
    }

    public static void set(String actor) {
        ACTOR.set(actor);
    }

    /** 读取当前操作人；未登录或异步线程场景返回系统账号 */
    public static String get() {
        String actor = ACTOR.get();
        return (actor == null || actor.isBlank()) ? "系统" : actor;
    }

    public static void clear() {
        ACTOR.remove();
    }
}

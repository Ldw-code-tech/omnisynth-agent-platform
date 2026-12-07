package com.omnisynth.auth;

import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 令牌吊销名单。
 *
 * <p>JWT 本身无状态，无法在服务端主动失效。为支持「退出登录」「踢下线」
 * 等安全动作，这里保存已吊销令牌的 jti 与过期时间，鉴权时先查名单再放行。
 * 单实例内存实现，过期项定时清理；多实例部署时应替换为 Redis 共享存储。</p>
 */
@Component
public class TokenStore {

    /** jti → 令牌过期时间，过期后自然移除 */
    private final Map<String, LocalDateTime> revoked = new ConcurrentHashMap<>();

    private final ScheduledExecutorService cleaner = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "omni-token-cleaner");
        t.setDaemon(true);
        return t;
    });

    public TokenStore() {
        cleaner.scheduleAtFixedRate(this::evictExpired, 5, 5, TimeUnit.MINUTES);
    }

    /** 吊销令牌：记录 jti，直到原令牌过期 */
    public void revoke(String jti, LocalDateTime expiresAt) {
        if (jti == null || jti.isBlank()) {
            return;
        }
        revoked.put(jti, expiresAt == null ? LocalDateTime.now() : expiresAt);
    }

    /** 判断令牌是否已被吊销 */
    public boolean isRevoked(String jti) {
        if (jti == null || jti.isBlank()) {
            return false;
        }
        LocalDateTime expiresAt = revoked.get(jti);
        if (expiresAt == null) {
            return false;
        }
        if (expiresAt.isBefore(LocalDateTime.now())) {
            revoked.remove(jti);
            return false;
        }
        return true;
    }

    private void evictExpired() {
        LocalDateTime now = LocalDateTime.now();
        revoked.entrySet().removeIf(entry -> entry.getValue().isBefore(now));
    }

    @PreDestroy
    public void shutdown() {
        cleaner.shutdownNow();
    }
}

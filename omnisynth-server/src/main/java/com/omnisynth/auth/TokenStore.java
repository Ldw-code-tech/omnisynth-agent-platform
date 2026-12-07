package com.omnisynth.auth;

import com.omnisynth.config.OmniProperties;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 登录令牌存储。
 *
 * <p>单实例内存实现，满足二期首批联调与演示；生产多实例部署时替换为 Redis
 * （Key: omni:token:{token}，TTL 与 token-ttl-minutes 对齐），接口保持不变。</p>
 */
@Component
public class TokenStore {

    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private final OmniProperties properties;
    /** 定时清理过期令牌，避免内存随登录次数持续增长 */
    private final ScheduledExecutorService cleaner = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "omni-token-cleaner");
        t.setDaemon(true);
        return t;
    });

    public TokenStore(OmniProperties properties) {
        this.properties = properties;
        cleaner.scheduleAtFixedRate(this::evictExpired, 5, 5, TimeUnit.MINUTES);
    }

    /** 令牌对应会话信息 */
    public record Session(String userId, String name, String role, LocalDateTime expiresAt) {
    }

    /** 签发令牌，返回明文 Token 供前端保存 */
    public String issue(UserEntity user) {
        String token = UUID.randomUUID().toString().replace("-", "");
        LocalDateTime expiresAt = LocalDateTime.now()
                .plusMinutes(properties.getAuth().getTokenTtlMinutes());
        Session session = new Session(user.getId(), user.getName(), user.getRole(), expiresAt);
        sessions.put(token, session);
        return token;
    }

    public Optional<Session> resolve(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        Session session = sessions.get(token);
        if (session == null) {
            return Optional.empty();
        }
        if (session.expiresAt().isBefore(LocalDateTime.now())) {
            sessions.remove(token);
            return Optional.empty();
        }
        return Optional.of(session);
    }

    public void revoke(String token) {
        if (token != null) {
            sessions.remove(token);
        }
    }

    private void evictExpired() {
        LocalDateTime now = LocalDateTime.now();
        sessions.entrySet().removeIf(entry -> entry.getValue().expiresAt().isBefore(now));
    }

    @PreDestroy
    public void shutdown() {
        cleaner.shutdownNow();
    }
}

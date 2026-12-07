package com.omnisynth.auth;

import com.omnisynth.config.OmniProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;

/**
 * JWT 签发与校验。
 *
 * <p>采用无状态 HS256 令牌：服务端不保存会话，多实例部署时无需共享存储。
 * 令牌携带用户 ID、姓名、角色与租户，过期时间与 {@code omnisynth.auth.token-ttl-minutes}
 * 对齐。密钥必须通过环境变量注入，长度不足 32 字节时先做 SHA-256 归一到合法长度。</p>
 */
@Service
public class JwtService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final OmniProperties properties;
    private final SecretKey key;

    public JwtService(OmniProperties properties) {
        this.properties = properties;
        this.key = Keys.hmacShaKeyFor(normalizeSecret(properties.getAuth().getJwtSecret()));
    }

    /** 签发结果：明文令牌与过期时间（供前端展示与续期判断） */
    public record Issued(String token, LocalDateTime expiresAt) {
    }

    /** 解析后的会话信息 */
    public record Session(String userId, String name, String role, String tenantId,
                          LocalDateTime expiresAt, String jti) {
    }

    /** 为用户签发访问令牌 */
    public Issued issue(UserEntity user) {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime expiresAt = now.plusMinutes(properties.getAuth().getTokenTtlMinutes());
        String jti = UUID.randomUUID().toString().replace("-", "");
        String token = Jwts.builder()
                .issuer(properties.getAuth().getJwtIssuer())
                .subject(user.getId())
                .id(jti)
                .claim("name", user.getName())
                .claim("role", user.getRole())
                .claim("tenantId", user.getTenantId())
                .issuedAt(Date.from(now.atZone(ZoneId.systemDefault()).toInstant()))
                .expiration(Date.from(expiresAt.atZone(ZoneId.systemDefault()).toInstant()))
                .signWith(key)
                .compact();
        return new Issued(token, expiresAt);
    }

    /** 校验并解析令牌；签名错误、过期或格式非法均返回空 */
    public Optional<Session> parse(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(key)
                    .requireIssuer(properties.getAuth().getJwtIssuer())
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            Date expiration = claims.getExpiration();
            LocalDateTime expiresAt = expiration == null
                    ? LocalDateTime.now()
                    : LocalDateTime.ofInstant(expiration.toInstant(), ZoneId.systemDefault());
            return Optional.of(new Session(
                    claims.getSubject(),
                    claims.get("name", String.class),
                    claims.get("role", String.class),
                    claims.get("tenantId", String.class),
                    expiresAt,
                    claims.getId()));
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** 令牌过期时间的展示格式 */
    public String format(LocalDateTime time) {
        return time == null ? "" : time.format(TIME_FMT);
    }

    /**
     * 把任意长度的密钥归一为 32 字节。
     *
     * <p>JJWT 要求 HS256 密钥不少于 256 位；这里允许配置较短的开发密钥，
     * 通过 SHA-256 派生固定长度密钥，同时保证生产密钥的熵不被削弱。</p>
     */
    private byte[] normalizeSecret(String raw) {
        byte[] bytes = (raw == null ? "" : raw).getBytes(StandardCharsets.UTF_8);
        if (bytes.length >= 32) {
            return bytes;
        }
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JDK 未提供 SHA-256 实现", e);
        }
    }
}

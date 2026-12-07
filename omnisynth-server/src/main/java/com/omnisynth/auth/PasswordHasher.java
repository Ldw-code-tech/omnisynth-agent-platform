package com.omnisynth.auth;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * 密码摘要工具。
 *
 * <p>新密码统一使用 BCrypt（自适应加盐哈希，抗彩虹表与暴力破解）。
 * 为兼容历史数据，仍能校验旧的「随机盐 + SHA-256」摘要；
 * 旧摘要在一次成功登录后会被自动升级为 BCrypt。</p>
 */
@Component
public class PasswordHasher {

    private static final SecureRandom RANDOM = new SecureRandom();
    /** BCrypt 存储格式统一以 $2a/$2b/$2y 开头，用于区分历史摘要 */
    private static final String BCRYPT_PREFIX = "$2";

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    /** 生成 16 字节随机盐（Hex 编码）：仅历史 SHA-256 摘要使用 */
    public String newSalt() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    /** 生成新密码摘要（BCrypt） */
    public String hash(String rawPassword) {
        return encoder.encode(rawPassword == null ? "" : rawPassword);
    }

    /**
     * 兼容旧签名：忽略外部传入的盐，按 BCrypt 生成摘要。
     *
     * <p>保留该重载是为了兼容既有调用方，新代码应直接使用 {@link #hash(String)}。</p>
     */
    public String hash(String salt, String rawPassword) {
        return hash(rawPassword);
    }

    /** 是否为历史 SHA-256 摘要 */
    public boolean isLegacy(String expectedHash) {
        return expectedHash == null || !expectedHash.startsWith(BCRYPT_PREFIX);
    }

    /**
     * 校验密码。
     *
     * <p>BCrypt 摘要直接匹配；历史摘要使用恒定时间比较 SHA-256 结果。</p>
     */
    public boolean matches(String salt, String rawPassword, String expectedHash) {
        if (expectedHash == null || rawPassword == null) {
            return false;
        }
        if (expectedHash.startsWith(BCRYPT_PREFIX)) {
            return encoder.matches(rawPassword, expectedHash);
        }
        String actual = legacyHash(salt, rawPassword);
        return MessageDigest.isEqual(
                actual.getBytes(StandardCharsets.UTF_8),
                expectedHash.getBytes(StandardCharsets.UTF_8));
    }

    /** 历史摘要算法：SHA-256(salt + password)，仅用于校验存量数据 */
    private String legacyHash(String salt, String rawPassword) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] result = digest.digest(((salt == null ? "" : salt) + rawPassword)
                    .getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(result);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JDK 未提供 SHA-256 实现", e);
        }
    }
}

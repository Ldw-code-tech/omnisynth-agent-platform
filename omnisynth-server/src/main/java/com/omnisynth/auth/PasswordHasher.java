package com.omnisynth.auth;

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
 * <p>当前使用「随机盐 + SHA-256」满足最小可运行闭环；接入 Keycloak（P2-E）后
 * 由统一身份平台负责凭证校验，本工具随之退役。</p>
 */
@Component
public class PasswordHasher {

    private static final SecureRandom RANDOM = new SecureRandom();

    /** 生成 16 字节随机盐（Hex 编码） */
    public String newSalt() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    /** 计算哈希：SHA-256(salt + password) */
    public String hash(String salt, String rawPassword) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] result = digest.digest((salt + rawPassword).getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(result);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JDK 未提供 SHA-256 实现", e);
        }
    }

    /** 校验密码：使用恒定时间比较，降低时序攻击风险 */
    public boolean matches(String salt, String rawPassword, String expectedHash) {
        String actual = hash(salt, rawPassword);
        return MessageDigest.isEqual(
                actual.getBytes(StandardCharsets.UTF_8),
                expectedHash.getBytes(StandardCharsets.UTF_8));
    }
}

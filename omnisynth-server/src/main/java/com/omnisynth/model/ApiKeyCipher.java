package com.omnisynth.model;

import com.omnisynth.config.OmniProperties;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 自定义模型 API 密钥的落库加密器。
 *
 * <p>平台不接受明文密钥入库：使用 AES-256-GCM 加密后保存密文，
 * 主密钥由 {@code omnisynth.auth.jwt-secret} 经 SHA-256 派生。生产环境通过
 * {@code OMNI_AUTH_JWT_SECRET} 注入独立强密钥即可，无需额外配置密钥中心。</p>
 *
 * <p>密文格式：Base64(12 字节 IV + 密文 + 16 字节认证标签)。</p>
 */
@Component
public class ApiKeyCipher {

    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public ApiKeyCipher(OmniProperties properties) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(properties.getAuth().getJwtSecret().getBytes(StandardCharsets.UTF_8));
            this.key = new SecretKeySpec(digest, "AES");
        } catch (Exception e) {
            throw new IllegalStateException("初始化模型密钥加密器失败", e);
        }
    }

    /** 加密明文密钥；空值返回 null，避免把空串当作已配置 */
    public String encrypt(String plain) {
        if (plain == null || plain.isBlank()) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_LENGTH];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] encrypted = cipher.doFinal(plain.trim().getBytes(StandardCharsets.UTF_8));
            byte[] payload = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, payload, 0, iv.length);
            System.arraycopy(encrypted, 0, payload, iv.length, encrypted.length);
            return Base64.getEncoder().encodeToString(payload);
        } catch (Exception e) {
            throw new IllegalStateException("模型密钥加密失败", e);
        }
    }

    /** 解密密钥；密钥被轮换或数据损坏时返回空串，由调用方按未配置处理 */
    public String decrypt(String cipherText) {
        if (cipherText == null || cipherText.isBlank()) {
            return "";
        }
        try {
            byte[] payload = Base64.getDecoder().decode(cipherText);
            byte[] iv = new byte[IV_LENGTH];
            byte[] encrypted = new byte[payload.length - IV_LENGTH];
            System.arraycopy(payload, 0, iv, 0, IV_LENGTH);
            System.arraycopy(payload, IV_LENGTH, encrypted, 0, encrypted.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    /** 只回传末 4 位，供管理页确认密钥已配置 */
    public String mask(String cipherText) {
        String plain = decrypt(cipherText);
        if (plain.isBlank()) {
            return "";
        }
        return plain.length() <= 4 ? "••••" : "••••" + plain.substring(plain.length() - 4);
    }
}

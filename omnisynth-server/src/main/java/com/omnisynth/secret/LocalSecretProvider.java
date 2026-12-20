package com.omnisynth.secret;

import com.omnisynth.config.OmniProperties;
import com.omnisynth.model.ApiKeyCipher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 内置密钥托管（T-M16-07 / T-M16-09），即任务清单中的「内置 LocalSecretProvider」。
 *
 * <p>支持四种引用，无需任何外部组件即可运行：</p>
 * <ul>
 *   <li>{@code env:VAR}：环境变量；</li>
 *   <li>{@code prop:key}：JVM 系统属性；</li>
 *   <li>{@code file:/path/to/secret}：本地文件（K8s Secret 挂载卷）；</li>
 *   <li>{@code aes:<Base64(AES-256-GCM 密文)>}：平台自加密密文，密钥由
 *       {@code omnisynth.auth.jwt-secret} 派生，复用 {@link ApiKeyCipher}。</li>
 * </ul>
 *
 * <p>Vault 不可达时由 {@link SecretProviderRouter} 切回本实现，因此
 * {@code aes:} 前缀必须能独立解密，这是「切回不阻断业务」的兜底路径。</p>
 */
@Component
public class LocalSecretProvider implements SecretProvider {

    private static final Logger log = LoggerFactory.getLogger(LocalSecretProvider.class);

    /** 加密引用前缀：区分明文与密文，避免误把密文当明文下发 */
    public static final String CIPHER_PREFIX = "aes:";

    private final ApiKeyCipher cipher;

    public LocalSecretProvider(ApiKeyCipher cipher) {
        this.cipher = cipher;
    }

    @Override
    public String name() {
        return "local";
    }

    @Override
    public boolean supports(String ref) {
        if (ref == null || ref.isBlank()) {
            return false;
        }
        return ref.startsWith("env:") || ref.startsWith("prop:")
                || ref.startsWith("file:") || ref.startsWith(CIPHER_PREFIX);
    }

    @Override
    public SecretValue resolve(String ref) {
        if (!supports(ref)) {
            return SecretValue.MISSING;
        }
        String value = ref.trim();
        try {
            if (value.startsWith("env:")) {
                return SecretValue.of(System.getenv(value.substring(4)), name());
            }
            if (value.startsWith("prop:")) {
                return SecretValue.of(System.getProperty(value.substring(5)), name());
            }
            if (value.startsWith("file:")) {
                return SecretValue.of(Files.readString(
                        Path.of(value.substring(5)), StandardCharsets.UTF_8).trim(), name());
            }
            if (value.startsWith(CIPHER_PREFIX)) {
                return SecretValue.of(cipher.decrypt(value.substring(CIPHER_PREFIX.length())), name());
            }
        } catch (Exception e) {
            log.warn("内置密钥解析失败：{} · {}", maskRef(value), e.getMessage());
        }
        return SecretValue.MISSING;
    }

    /**
     * 加密明文，返回可直接落库的 {@code aes:...} 引用（T-M16-09）。
     *
     * <p>写入密钥中心失败、或管理员选择「内置托管」时使用；
     * 落库后与 Vault 引用同等对待，路由按前缀分派。</p>
     */
    public String encryptRef(String plain) {
        String encrypted = cipher.encrypt(plain);
        return encrypted == null || encrypted.isBlank() ? "" : CIPHER_PREFIX + encrypted;
    }

    /** 日志脱敏：只保留前缀与末段路径，避免把完整引用写进日志 */
    static String maskRef(String ref) {
        if (ref == null) {
            return "";
        }
        int colon = ref.indexOf(':');
        String prefix = colon > 0 ? ref.substring(0, colon) : "";
        String rest = colon > 0 ? ref.substring(colon + 1) : ref;
        int hash = rest.lastIndexOf('#');
        return prefix + ":" + (hash > 0 ? rest.substring(hash) : "***");
    }

    /** 供路由判断配置的提供方类型 */
    static boolean isVault(OmniProperties.Secret config) {
        return "vault".equalsIgnoreCase(config.getProvider());
    }
}

package com.omnisynth.secret;

import com.omnisynth.config.OmniProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 密钥托管降级路由（T-M16-09）。
 *
 * <p>按引用前缀分派并处理降级：</p>
 * <ol>
 *   <li>{@code vault:} 引用优先走 {@link VaultSecretProvider}；</li>
 *   <li>Vault 解析失败（不可达 / Token 失效 / 路径缺失）时，抛给调用方之前先尝试内置托管，
 *       这样已用 {@code aes:}/{@code env:} 存储的存量引用不受影响；</li>
 *   <li>提供方切换（{@code secret.provider=vault|local}）只改变首选顺序，不做强制拦截，
 *       因此运行时切换无需重启，已存引用始终可解析。</li>
 * </ol>
 *
 * <p>降级次数累加计数，供设置页「密钥托管」行展示最近降级时间与原因。</p>
 */
@Service
public class SecretProviderRouter {

    private static final Logger log = LoggerFactory.getLogger(SecretProviderRouter.class);

    private final OmniProperties properties;
    private final LocalSecretProvider localProvider;
    private final VaultSecretProvider vaultProvider;

    private final AtomicLong fallbackCount = new AtomicLong();
    private volatile String lastDegradeReason = "";
    private volatile long lastDegradeAt = 0L;

    public SecretProviderRouter(OmniProperties properties, LocalSecretProvider localProvider,
                                VaultSecretProvider vaultProvider) {
        this.properties = properties;
        this.localProvider = localProvider;
        this.vaultProvider = vaultProvider;
    }

    /**
     * 解析密钥引用（保留旧签名语义，返回明文；失败返回空串）。
     *
     * <p>与 {@link com.omnisynth.common.SecretResolver#resolve(String)} 行为对齐，
     * 未加前缀的值按「直接值」返回，兼容本地调试。</p>
     */
    public String resolve(String ref) {
        if (ref == null || ref.isBlank()) {
            return "";
        }
        String value = ref.trim();
        if (vaultProvider.supports(value)) {
            SecretProvider.SecretValue vaulted = vaultProvider.resolve(value);
            if (vaulted.present()) {
                return vaulted.value();
            }
            // fallback 1：切回内置托管，已存 aes:/env: 引用仍可解析
            SecretProvider.SecretValue local = localProvider.resolve(value);
            if (local.present()) {
                return local.value();
            }
            degrade("Vault 不可用（" + vaultProvider.lastError() + "），密钥引用 " + LocalSecretProvider.maskRef(value) + " 未能解析");
            return "";
        }
        if (localProvider.supports(value)) {
            return localProvider.resolve(value).value();
        }
        // 未识别前缀：本地调试直值
        return value;
    }

    /** 带元信息的解析：设置页与审计需要区分「谁给的」 */
    public SecretProvider.SecretValue resolveWithMeta(String ref) {
        if (ref == null || ref.isBlank()) {
            return SecretProvider.SecretValue.MISSING;
        }
        String value = ref.trim();
        if (vaultProvider.supports(value)) {
            SecretProvider.SecretValue vaulted = vaultProvider.resolve(value);
            if (vaulted.present()) {
                return vaulted;
            }
            SecretProvider.SecretValue local = localProvider.resolve(value);
            if (local.present()) {
                return local;
            }
            return SecretProvider.SecretValue.MISSING;
        }
        if (localProvider.supports(value)) {
            return localProvider.resolve(value);
        }
        return SecretProvider.SecretValue.of(value, "direct");
    }

    /** 当前首选提供方：vault 或 local，读取配置实时值，切换无需重启 */
    public String preferredProvider() {
        return LocalSecretProvider.isVault(properties.getSecret()) ? "vault" : "local";
    }

    /** Vault 是否真实可用：首选 vault 且最近一次探测未失败 */
    public boolean vaultAvailable() {
        return vaultProvider.healthy();
    }

    public long fallbackCount() {
        return fallbackCount.get();
    }

    public String lastDegradeReason() {
        return lastDegradeReason;
    }

    public long lastDegradeAt() {
        return lastDegradeAt;
    }

    public LocalSecretProvider localProvider() {
        return localProvider;
    }

    public VaultSecretProvider vaultProvider() {
        return vaultProvider;
    }

    private void degrade(String reason) {
        fallbackCount.incrementAndGet();
        lastDegradeReason = reason;
        lastDegradeAt = System.currentTimeMillis();
        log.warn("密钥托管降级：{}", reason);
    }
}

package com.omnisynth.secret;

/**
 * 密钥托管提供方统一接口（T-M16-07）。
 *
 * <p>平台只保存「密钥引用」不保存明文：业务表里出现 {@code vault:kv/omnisynth/mcp/erp#api_key}
 * 这类字符串，由本接口的实现负责解析。内置实现 {@link LocalSecretProvider}（env / prop / file /
 * AES-256-GCM 密文），外部实现 {@link VaultSecretProvider}（HashiCorp Vault KV v1/v2）。</p>
 *
 * <p>约定：任何实现都不抛异常，解析失败返回 {@link SecretValue#MISSING}，
 * 由 {@link SecretProviderRouter} 决定是否降级到另一实现，避免密钥中心抖动导致业务中断。</p>
 */
public interface SecretProvider {

    /** 提供方标识：local / vault，用于设置页展示与日志 */
    String name();

    /** 能否解析该引用；路由据此决定是否交给本实现 */
    boolean supports(String ref);

    /** 解析引用，无法解析时返回 {@code MISSING}，永不抛异常 */
    SecretValue resolve(String ref);

    /**
     * 解析结果。
     *
     * @param value    明文密钥；未解析到为空串
     * @param provider 实际解析成功的提供方（降级时能看出是谁给的）
     * @param version  密钥版本（Vault 的 version 元数据，本地实现为 {null}）
     * @param leaseEnd 租约到期时间（epoch 毫秒），0 表示无租约
     */
    record SecretValue(String value, String provider, Integer version, long leaseEnd) {

        public static final SecretValue MISSING = new SecretValue("", "", null, 0L);

        public static SecretValue of(String value, String provider) {
            return new SecretValue(value == null ? "" : value, provider, null, 0L);
        }

        public boolean present() {
            return value != null && !value.isBlank();
        }
    }
}

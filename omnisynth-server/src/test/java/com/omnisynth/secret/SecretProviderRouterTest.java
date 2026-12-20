package com.omnisynth.secret;

import com.omnisynth.config.OmniProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * 密钥托管路由与降级单测（T-M16-07 / T-M16-09）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SecretProviderRouterTest {

    @Mock
    private LocalSecretProvider localProvider;
    @Mock
    private VaultSecretProvider vaultProvider;

    private OmniProperties properties;
    private SecretProviderRouter router;

    @BeforeEach
    void setUp() {
        properties = new OmniProperties();
        when(localProvider.supports("aes:abc")).thenReturn(true);
        when(vaultProvider.supports("vault:kv/app#apiKey")).thenReturn(true);
        router = new SecretProviderRouter(properties, localProvider, vaultProvider);
    }

    @Test
    void vaultRefIsResolvedByVaultWhenAvailable() {
        when(vaultProvider.resolve("vault:kv/app#apiKey"))
                .thenReturn(SecretProvider.SecretValue.of("vault-secret", "vault"));

        assertEquals("vault-secret", router.resolve("vault:kv/app#apiKey"));
        assertEquals(0, router.fallbackCount());
    }

    @Test
    void vaultFailureFallsBackToLocalProvider() {
        when(vaultProvider.resolve("vault:kv/app#apiKey")).thenReturn(SecretProvider.SecretValue.MISSING);
        when(vaultProvider.lastError()).thenReturn("connect timed out");
        when(localProvider.resolve("vault:kv/app#apiKey"))
                .thenReturn(SecretProvider.SecretValue.of("local-secret", "local"));

        assertEquals("local-secret", router.resolve("vault:kv/app#apiKey"));
        // 回落到内置托管不算降级：同一引用仍能解析，业务不感知
        assertEquals(0, router.fallbackCount());
    }

    @Test
    void unresolvableVaultRefDegradesAndReturnsEmpty() {
        when(vaultProvider.resolve("vault:kv/app#apiKey")).thenReturn(SecretProvider.SecretValue.MISSING);
        when(vaultProvider.lastError()).thenReturn("connection refused");
        when(localProvider.resolve("vault:kv/app#apiKey")).thenReturn(SecretProvider.SecretValue.MISSING);

        assertEquals("", router.resolve("vault:kv/app#apiKey"));
        assertEquals(1, router.fallbackCount());
        assertTrue(router.lastDegradeReason().contains("Vault 不可用"));
        assertTrue(router.lastDegradeAt() > 0);
        // 脱敏：降级原因里不能出现完整路径后的字段值
        assertFalse(router.lastDegradeReason().contains("local-secret"));
    }

    @Test
    void localRefIsResolvedByLocalProvider() {
        when(localProvider.resolve("aes:abc"))
                .thenReturn(SecretProvider.SecretValue.of("plain", "local"));

        assertEquals("plain", router.resolve("aes:abc"));
        assertEquals("plain", router.resolveWithMeta("aes:abc").value());
    }

    @Test
    void unprefixedValueIsTreatedAsDirectValue() {
        assertEquals("raw-value", router.resolve("raw-value"));
        assertEquals("direct", router.resolveWithMeta("raw-value").provider());
    }

    @Test
    void blankRefReturnsEmpty() {
        assertEquals("", router.resolve(null));
        assertEquals("", router.resolve("  "));
        assertFalse(router.resolveWithMeta(null).present());
    }

    @Test
    void preferredProviderFollowsConfig() {
        properties.getSecret().setProvider("vault");
        assertEquals("vault", router.preferredProvider());
        properties.getSecret().setProvider("local");
        assertEquals("local", router.preferredProvider());
    }
}

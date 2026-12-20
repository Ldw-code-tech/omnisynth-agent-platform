package com.omnisynth.secret;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.BizException;
import com.omnisynth.common.SecretResolver;
import com.omnisynth.config.OmniProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * Vault 密钥托管单测（T-M16-07）。
 *
 * <p>不连真实 Vault：覆盖「未配置 → MISSING、不抛异常」这类降级前提，
 * 以及写入在未配置时的显式拒绝。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class VaultSecretProviderTest {

    @Mock
    private SecretResolver secretResolver;

    private OmniProperties properties;
    private VaultSecretProvider provider;

    @BeforeEach
    void setUp() {
        properties = new OmniProperties();
        provider = new VaultSecretProvider(properties, new ObjectMapper(), secretResolver);
    }

    @Test
    void onlyVaultRefsAreSupported() {
        assertTrue(provider.supports("vault:kv/app#key"));
        assertFalse(provider.supports("env:FOO"));
        assertFalse(provider.supports(null));
        assertEquals("vault", provider.name());
    }

    @Test
    void missingTokenResolvesToMissingWithoutThrowing() {
        when(secretResolver.resolve(any())).thenReturn("");

        SecretProvider.SecretValue value = provider.resolve("vault:kv/app#key");

        assertFalse(value.present());
        assertTrue(provider.lastError().contains("Token"));
    }

    @Test
    void blankPathIsRejected() {
        when(secretResolver.resolve(any())).thenReturn("token");

        // 路径段前后都是斜杠时会被裁剪为空，此时不应发起网络请求
        SecretProvider.SecretValue value = provider.resolve("vault:/#key");

        assertFalse(value.present());
        assertEquals("密钥引用缺少路径", provider.lastError());
    }

    @Test
    void unreachableVaultMarksUnhealthy() {
        when(secretResolver.resolve(any())).thenReturn("token");
        properties.getSecret().setVaultAddr("http://127.0.0.1:1");
        properties.getSecret().setVaultTimeoutMs(300);

        SecretProvider.SecretValue value = provider.resolve("vault:kv/app#key");

        assertFalse(value.present());
        assertFalse(provider.healthy());
        assertFalse(provider.lastError().isBlank());
    }

    @Test
    void writeWithoutConfigIsRejectedExplicitly() {
        when(secretResolver.resolve(any())).thenReturn("");

        BizException e = assertThrows(BizException.class,
                () -> provider.write("kv/app", Map.of("key", "v")));

        assertEquals(501, e.getCode());
    }

    @Test
    void writeFailureMapsToBadGateway() {
        when(secretResolver.resolve(any())).thenReturn("token");
        properties.getSecret().setVaultAddr("http://127.0.0.1:1");
        properties.getSecret().setVaultTimeoutMs(300);

        BizException e = assertThrows(BizException.class,
                () -> provider.write("kv/app", Map.of("key", "v")));

        assertEquals(502, e.getCode());
    }
}

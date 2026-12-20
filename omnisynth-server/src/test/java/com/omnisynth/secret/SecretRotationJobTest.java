package com.omnisynth.secret;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.BizException;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 密钥轮换单测（T-M16-08）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SecretRotationJobTest {

    @Mock
    private SecretProviderRouter router;
    @Mock
    private VaultSecretProvider vaultProvider;
    @Mock
    private AuditService auditService;

    private OmniProperties properties;
    private SecretRotationJob job;

    @BeforeEach
    void setUp() {
        properties = new OmniProperties();
        when(router.vaultProvider()).thenReturn(vaultProvider);
        job = new SecretRotationJob(properties, router, auditService);
    }

    @Test
    void intervalIsCappedAtComplianceLimit() {
        properties.getSecret().setRotationDays(365);
        assertEquals(90, job.effectiveIntervalDays());

        properties.getSecret().setRotationDays(30);
        assertEquals(30, job.effectiveIntervalDays());

        // 非法值回落到合规默认
        properties.getSecret().setRotationDays(0);
        assertEquals(SecretRotationJob.MAX_ROTATION_DAYS, job.effectiveIntervalDays());
    }

    @Test
    void rotationSkippedWhenVaultDisabled() {
        when(vaultProvider.supports("vault:kv/app")).thenReturn(false);

        SecretRotationJob.Result result = job.rotate("kv/app", "token", () -> "new-value");

        assertEquals("跳过", result.result());
        assertEquals("跳过", job.status().getResult());
        verify(vaultProvider, never()).write(anyString(), any());
    }

    @Test
    void rotationSucceedsWhenReadBackMatches() {
        when(vaultProvider.supports("vault:kv/app")).thenReturn(true);
        when(vaultProvider.write("kv/app", Map.of("token", "new-value"))).thenReturn(7);
        when(vaultProvider.resolve("vault:kv/app#token"))
                .thenReturn(SecretProvider.SecretValue.of("new-value", "vault"));

        SecretRotationJob.Result result = job.rotate("kv/app", "token", () -> "new-value");

        assertEquals("成功", result.result());
        assertEquals(7, result.version());
        assertEquals(7, job.status().getLastVersion());
        assertNotNull(job.status().getLastSuccessAt());
        verify(auditService).success(eq("密钥轮换成功"), anyString(), eq("密钥托管"), anyString());
    }

    @Test
    void rotationFailsWhenReadBackDiffersAndKeepsOldVersion() {
        when(vaultProvider.supports("vault:kv/app")).thenReturn(true);
        when(vaultProvider.write("kv/app", Map.of("token", "new-value"))).thenReturn(8);
        // Vault 返回旧值：说明写入未生效，不能宣布成功
        when(vaultProvider.resolve("vault:kv/app#token"))
                .thenReturn(SecretProvider.SecretValue.of("old-value", "vault"));

        SecretRotationJob.Result result = job.rotate("kv/app", "token", () -> "new-value");

        assertEquals("失败", result.result());
        assertEquals("失败", job.status().getResult());
        org.junit.jupiter.api.Assertions.assertNull(job.status().getLastSuccessAt());
        org.junit.jupiter.api.Assertions.assertTrue(result.detail().contains("保留旧版本"));
    }

    @Test
    void rotationFailureIsAuditedNotThrown() {
        when(vaultProvider.supports("vault:kv/app")).thenReturn(true);
        when(vaultProvider.write(anyString(), any())).thenThrow(new BizException(502, "Vault 写入失败"));

        SecretRotationJob.Result result = job.rotate("kv/app", "token", () -> "new-value");

        assertEquals("失败", result.result());
        org.junit.jupiter.api.Assertions.assertTrue(result.detail().contains("轮换异常"));
        verify(auditService).success(eq("密钥轮换失败"), anyString(), eq("密钥托管"), anyString());
    }

    @Test
    void emptyGeneratedValueKeepsOldVersion() {
        when(vaultProvider.supports("vault:kv/app")).thenReturn(true);

        SecretRotationJob.Result result = job.rotate("kv/app", "token", () -> "  ");

        assertEquals("跳过", result.result());
        verify(vaultProvider, never()).write(anyString(), any());
    }

    @Test
    void scheduledCheckIsNoOpForLocalProvider() {
        when(vaultProvider.supports("vault:x")).thenReturn(false);

        job.scheduledCheck();

        assertEquals("未启用", job.status().getResult());
        assertNotNull(job.status().getCheckedAt());
    }
}

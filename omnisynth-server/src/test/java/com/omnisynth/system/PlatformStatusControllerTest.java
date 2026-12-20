package com.omnisynth.system;

import com.omnisynth.auth.SsoService;
import com.omnisynth.authz.AuthorizationRouter;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.secret.SecretProviderRouter;
import com.omnisynth.secret.SecretRotationJob;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * 平台加固状态汇总：四条外部依赖的降级判定口径。
 *
 * <p>判定原则：未接入不算降级；接入了但当前不可用才算降级。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PlatformStatusControllerTest {

    @Mock
    private SsoService ssoService;
    @Mock
    private SecretProviderRouter secretRouter;
    @Mock
    private SecretRotationJob rotationJob;
    @Mock
    private AuthorizationRouter authorizationRouter;

    private OmniProperties properties;
    private PlatformStatusController controller;

    @BeforeEach
    void setUp() {
        properties = new OmniProperties();
        controller = new PlatformStatusController(ssoService, secretRouter, rotationJob,
                authorizationRouter, properties);
        SecretRotationJob.SecretRotationEntity rotation = new SecretRotationJob.SecretRotationEntity();
        rotation.setResult("成功");
        when(rotationJob.status()).thenReturn(rotation);
        when(rotationJob.effectiveIntervalDays()).thenReturn(90);
        when(secretRouter.preferredProvider()).thenReturn("local");
        when(secretRouter.vaultAvailable()).thenReturn(false);
        when(authorizationRouter.opaConfigured()).thenReturn(false);
        when(authorizationRouter.breakerOpen()).thenReturn(false);
        when(authorizationRouter.activeDecisionPoint()).thenReturn("builtin");
    }

    private void sso(boolean enabled, boolean ready) {
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("enabled", enabled);
        status.put("protocol", "oidc");
        status.put("provider", "azure-ad");
        status.put("ready", ready);
        status.put("fallbackLocal", true);
        status.put("issues", ready ? List.of() : List.of("issuer 未配置"));
        when(ssoService.status()).thenReturn(status);
    }

    @Test
    @SuppressWarnings("unchecked")
    void ssoDisabledIsNotDegraded() {
        sso(false, false);

        Map<String, Object> ssoRow = (Map<String, Object>) controller.platformStatus().data().get("sso");

        assertFalse((Boolean) ssoRow.get("enabled"));
        assertFalse((Boolean) ssoRow.get("degraded"));
        assertEquals("OIDC", ssoRow.get("mode"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void ssoEnabledButIncompleteIsDegraded() {
        sso(true, false);

        Map<String, Object> ssoRow = (Map<String, Object>) controller.platformStatus().data().get("sso");

        assertTrue((Boolean) ssoRow.get("degraded"));
        assertTrue(String.valueOf(ssoRow.get("detail")).contains("回落本地"));
        assertEquals(1, ((List<?>) ssoRow.get("issues")).size());
    }

    @Test
    @SuppressWarnings("unchecked")
    void localSecretProviderIsNotDegraded() {
        Map<String, Object> row = (Map<String, Object>) controller.platformStatus().data().get("secret");

        assertEquals("LOCAL", row.get("mode"));
        assertFalse((Boolean) row.get("degraded"));
        assertEquals(90, row.get("rotationDays"));
        assertEquals("成功", row.get("rotationResult"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void vaultPreferredButUnavailableIsDegraded() {
        when(secretRouter.preferredProvider()).thenReturn("vault");
        when(secretRouter.vaultAvailable()).thenReturn(false);

        Map<String, Object> row = (Map<String, Object>) controller.platformStatus().data().get("secret");

        assertEquals("LOCAL", row.get("mode"));
        assertTrue((Boolean) row.get("degraded"));
        assertTrue(String.valueOf(row.get("detail")).contains("回落本地"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void opaUnconfiguredUsesBuiltinWithoutDegrade() {
        Map<String, Object> row = (Map<String, Object>) controller.platformStatus().data().get("authz");

        assertEquals("BUILTIN", row.get("mode"));
        assertFalse((Boolean) row.get("degraded"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void opaBreakerOpenIsDegraded() {
        when(authorizationRouter.opaConfigured()).thenReturn(true);
        when(authorizationRouter.breakerOpen()).thenReturn(true);
        when(authorizationRouter.activeDecisionPoint()).thenReturn("builtin");

        Map<String, Object> row = (Map<String, Object>) controller.platformStatus().data().get("authz");

        assertEquals("OPA", row.get("mode"));
        assertTrue((Boolean) row.get("degraded"));
        assertEquals("builtin", row.get("activeDecisionPoint"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void mockModeIsReportedAsDegraded() {
        properties.getMcp().setAllowRealCalls(false);
        properties.getMcp().setAllowStdio(false);
        properties.getMcp().setStdioAllowCommands("node,npx");

        Map<String, Object> row = (Map<String, Object>) controller.platformStatus().data().get("mcp");

        assertEquals("MOCK", row.get("mode"));
        assertTrue((Boolean) row.get("degraded"));
        assertEquals(2, row.get("stdioWhitelist"));
        assertFalse((Boolean) row.get("allowStdio"));
    }
}

package com.omnisynth.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.BizException;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.secret.SecretProviderRouter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * SSO 服务层单测（T-M16-01 / T-M16-06）。
 *
 * <p>覆盖登录页配置下发（不泄露密钥）、state 防重放、配置缺失时的明确报错，
 * 以及 IdP 故障时的降级口径。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SsoServiceTest {

    @Mock
    private AuthService authService;
    @Mock
    private UserRepository userRepository;
    @Mock
    private SecretProviderRouter secretRouter;
    @Mock
    private OidcTokenVerifier oidcVerifier;
    @Mock
    private SamlAssertionVerifier samlVerifier;
    @Mock
    private LdapAuthenticator ldapAuthenticator;
    @Mock
    private SsoRoleMappingService roleMappingService;
    @Mock
    private SsoLoginLogRepository loginLogRepository;
    @Mock
    private AuditService auditService;

    private OmniProperties properties;
    private SsoService service;

    @BeforeEach
    void setUp() {
        properties = new OmniProperties();
        service = new SsoService(authService, userRepository, new ObjectMapper(), properties, secretRouter,
                oidcVerifier, samlVerifier, ldapAuthenticator, roleMappingService, loginLogRepository,
                auditService);
        when(samlVerifier.spMetadata()).thenReturn(Map.of("entityId", "urn:omnisynth:sp"));
    }

    private void enableOidc() {
        OmniProperties.Sso sso = properties.getSso();
        sso.setEnabled(true);
        sso.setProtocol("oidc");
        sso.setAuthorizeUrl("https://idp.example.com/authorize");
        sso.setTokenUrl("https://idp.example.com/token");
        sso.setJwksUrl("https://idp.example.com/jwks.json");
        sso.setIssuer("https://idp.example.com");
        sso.setAudience("omnisynth-portal");
        sso.setClientId("omnisynth");
        sso.setRedirectUri("https://portal.example.com/login");
    }

    @Test
    void configOmitsClientSecret() {
        enableOidc();

        Map<String, Object> config = service.config();

        assertEquals(true, config.get("enabled"));
        assertEquals("oidc", config.get("protocol"));
        assertNotNull(config.get("state"));
        assertNotNull(config.get("nonce"));
        assertEquals("code", config.get("responseType"));
        // 密钥类字段绝不下发给浏览器
        assertFalse(config.containsKey("clientSecret"));
        assertFalse(config.toString().contains("client-secret"));
        assertEquals(1, service.pendingStateCount());
    }

    @Test
    void stateAndNonceAreUniquePerCall() {
        enableOidc();

        Map<String, Object> first = service.config();
        Map<String, Object> second = service.config();

        assertFalse(String.valueOf(first.get("state")).equals(String.valueOf(second.get("state"))));
        assertFalse(String.valueOf(first.get("nonce")).equals(String.valueOf(second.get("nonce"))));
        assertEquals(2, service.pendingStateCount());
    }

    @Test
    void disabledSsoReportsIssues() {
        Map<String, Object> config = service.config();

        assertEquals(false, config.get("enabled"));
        List<?> issues = (List<?>) config.get("issues");
        assertFalse(issues.isEmpty());
        // 未启用时不下发 state，避免前端误发起授权
        assertFalse(config.containsKey("state"));
    }

    @Test
    void callbackRejectedWhenDisabled() {
        BizException e = assertThrows(BizException.class, () -> service.callback("code", "u", "s"));

        assertEquals(501, e.getCode());
        assertTrue(e.getMessage().contains("未启用"));
    }

    @Test
    void callbackReportsMissingConfig() {
        properties.getSso().setEnabled(true);
        properties.getSso().setProtocol("oidc");

        BizException e = assertThrows(BizException.class, () -> service.callback("code", "u", "s"));

        assertEquals(501, e.getCode());
        assertTrue(e.getMessage().contains("配置不完整"));
    }

    @Test
    void invalidStateIsRejectedAndLogged() {
        enableOidc();

        BizException e = assertThrows(BizException.class,
                () -> service.callback("code", null, "forged-state"));

        assertEquals(401, e.getCode());
        assertTrue(e.getMessage().contains("state"));
        // 攻击尝试必须落登录流水，便于事后审计
        verify(loginLogRepository).save(any());
        verify(authService, never()).login(anyString(), anyString());
    }

    @Test
    void missingCodeIsBadRequest() {
        enableOidc();

        BizException e = assertThrows(BizException.class, () -> service.callback("", null, null));

        assertEquals(400, e.getCode());
        assertTrue(e.getMessage().contains("授权码"));
    }

    @Test
    void tokenExchangeFailureDegradesToLocalWhenFallbackEnabled() {
        enableOidc();
        properties.getSso().setFallbackLocal(true);
        String state = String.valueOf(service.config().get("state"));
        when(secretRouter.resolve(properties.getSso().getClientSecretRef())).thenReturn("");

        BizException e = assertThrows(BizException.class, () -> service.callback("code", null, state));

        // 降级回落本地登录：556 统一用 503 提示用户改用账号密码
        assertEquals(503, e.getCode());
        assertTrue(e.getMessage().contains("回落本地"));
        verify(loginLogRepository).save(any());
    }

    @Test
    void tokenExchangeFailureWithoutFallbackIsBadGateway() {
        enableOidc();
        properties.getSso().setFallbackLocal(false);
        String state = String.valueOf(service.config().get("state"));
        when(secretRouter.resolve(properties.getSso().getClientSecretRef())).thenReturn("");

        BizException e = assertThrows(BizException.class, () -> service.callback("code", null, state));

        assertEquals(502, e.getCode());
    }

    @Test
    void ldapSuperfluousAccountStillValidated() {
        properties.getSso().setEnabled(true);
        properties.getSso().setProtocol("ldap");
        properties.getSso().setLdapUrl("ldap://127.0.0.1:389");
        when(ldapAuthenticator.authenticate(anyString(), anyString()))
                .thenReturn(new LdapAuthenticator.Result("zhangsan", "张三", "uid=zhangsan,dc=x",
                        List.of("omni-dev")));
        when(roleMappingService.resolve(anyString(), any(), anyString()))
                .thenReturn(new SsoRoleMappingService.Resolution("developer", true, List.of("omni-dev")));
        UserEntity user = new UserEntity();
        user.setId("u-1");
        user.setAccount("zhangsan");
        user.setName("张三");
        user.setRole("user");
        user.setStatus("启用");
        when(userRepository.findByAccount("zhangsan")).thenReturn(java.util.Optional.of(user));
        JwtService.Issued issued = new JwtService.Issued("token-1", java.time.LocalDateTime.now().plusMinutes(30));
        when(authService.issueFor(any())).thenReturn(issued);
        when(authService.parseSession("token-1")).thenReturn(new JwtService.Session(
                "u-1", "张三", "developer", "t-1", java.time.LocalDateTime.now().plusMinutes(30), "jti-1"));

        service.callback("pwd", "zhangsan", null);

        verify(ldapAuthenticator).authenticate("zhangsan", "pwd");
        verify(roleMappingService).resolve(eq("ldap"), any(), anyString());
        // 映射命中：平台角色被同步为映射角色
        assertEquals("developer", user.getRole());
    }

    @Test
    void unprovisionedAccountIsRejected() {
        properties.getSso().setEnabled(true);
        properties.getSso().setProtocol("ldap");
        properties.getSso().setLdapUrl("ldap://127.0.0.1:389");
        when(ldapAuthenticator.authenticate(anyString(), anyString()))
                .thenReturn(new LdapAuthenticator.Result("lisi", "李四", "uid=lisi,dc=x", List.of()));
        when(roleMappingService.resolve(anyString(), any(), anyString()))
                .thenReturn(new SsoRoleMappingService.Resolution("user", false, List.of()));
        when(userRepository.findByAccount("lisi")).thenReturn(java.util.Optional.empty());

        BizException e = assertThrows(BizException.class, () -> service.callback("pwd", "lisi", null));

        // 不自动建号：IdP 全体成员不等于平台用户
        assertEquals(403, e.getCode());
        assertTrue(e.getMessage().contains("尚未在平台开通"));
        verify(userRepository, never()).save(any());
    }

    @Test
    void statusNeverExposesSecretMaterial() {
        enableOidc();

        Map<String, Object> status = service.status();

        assertFalse(status.toString().contains("clientSecret"));
        assertEquals("oidc", status.get("protocol"));
        assertNotNull(status.get("issues"));
    }

    @Test
    void recentLoginsReadsLatestRecords() {
        when(loginLogRepository.findAllByOrderByCreatedAtDesc(any())).thenReturn(List.of());

        assertTrue(service.recentLogins(5).isEmpty());
    }
}

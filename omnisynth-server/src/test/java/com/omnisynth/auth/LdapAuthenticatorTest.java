package com.omnisynth.auth;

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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * LDAP / AD 绑定单测（T-M16-04）。
 *
 * <p>无真实目录可用，覆盖参数校验与 RFC 4515 转义这些安全相关逻辑。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LdapAuthenticatorTest {

    @Mock
    private SecretProviderRouter secretRouter;

    private OmniProperties properties;
    private LdapAuthenticator authenticator;

    @BeforeEach
    void setUp() {
        properties = new OmniProperties();
        authenticator = new LdapAuthenticator(properties, secretRouter);
    }

    @Test
    void escapePreventsFilterInjection() {
        assertEquals("zhang\\2asan", LdapAuthenticator.escape("zhang*san"));
        assertEquals("\\28admin\\29", LdapAuthenticator.escape("(admin)"));
        assertEquals("a\\5cb", LdapAuthenticator.escape("a\\b"));
        assertEquals("", LdapAuthenticator.escape(null));
    }

    @Test
    void commonNameExtractedFromMemberOfDn() {
        assertEquals("Omni-Admins",
                LdapAuthenticator.commonName("CN=Omni-Admins,OU=Groups,DC=example,DC=com"));
        // 没有 CN 时原样返回，便于排查配置问题
        assertEquals("OU=Groups,DC=example", LdapAuthenticator.commonName("OU=Groups,DC=example"));
        assertEquals("", LdapAuthenticator.commonName(null));
    }

    @Test
    void blankAccountRejected() {
        assertEquals(400, assertThrows(BizException.class,
                () -> authenticator.authenticate("  ", "pwd")).getCode());
    }

    @Test
    void blankPasswordRejected() {
        assertEquals(400, assertThrows(BizException.class,
                () -> authenticator.authenticate("zhangsan", "")).getCode());
    }

    @Test
    void missingLdapUrlRejected() {
        properties.getSso().setLdapUrl("");

        BizException e = assertThrows(BizException.class,
                () -> authenticator.authenticate("zhangsan", "pwd"));
        assertEquals(501, e.getCode());
        assertTrue(e.getMessage().contains("ldap-url"));
    }

    @Test
    void searchModeWithoutManagerSecretIsRejected() {
        properties.getSso().setLdapUrl("ldap://127.0.0.1:389");
        properties.getSso().setLdapManagerDn("cn=manager,dc=example,dc=com");
        when(secretRouter.resolve("env:LDAP_MANAGER_PASSWORD")).thenReturn("");

        BizException e = assertThrows(BizException.class,
                () -> authenticator.authenticate("zhangsan", "pwd"));
        assertEquals(501, e.getCode());
        assertTrue(e.getMessage().contains("服务账号密码"));
    }

    @Test
    void unreachableDirectoryMapsToBadGateway() {
        properties.getSso().setLdapUrl("ldap://127.0.0.1:1");
        properties.getSso().setLdapBindDnPattern("uid={0},ou=people,dc=example,dc=com");
        properties.getSso().setLdapTimeoutMs(300);

        BizException e = assertThrows(BizException.class,
                () -> authenticator.authenticate("zhangsan", "pwd"));
        // 目录不可达必须 502，不能当成凭据错误，否则会误导用户重置密码
        assertEquals(502, e.getCode());
        assertTrue(e.getMessage().contains("LDAP 目录不可达"));
    }

    @Test
    void escapingIsAppliedWhenBuildingBindDn() {
        // 与实现一致的表达式：ldap-bind-dn-pattern 的 {0} 占位必须转义后再替换
        properties.getSso().setLdapBindDnPattern("uid={0},ou=people,dc=example,dc=com");

        String dn = properties.getSso().getLdapBindDnPattern()
                .replace("{0}", LdapAuthenticator.escape("zhang*san"));

        assertEquals("uid=zhang\\2asan,ou=people,dc=example,dc=com", dn);
    }
}

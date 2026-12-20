package com.omnisynth.auth;

import com.omnisynth.common.BizException;
import com.omnisynth.common.TenantScope;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.system.RoleEntity;
import com.omnisynth.system.RoleRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * SSO 角色映射单测（T-M16-05）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SsoRoleMappingServiceTest {

    @Mock
    private SsoRoleMappingRepository repository;
    @Mock
    private RoleRepository roleRepository;
    @Mock
    private UserRepository userRepository;

    private SsoRoleMappingService service;

    @BeforeEach
    void setUp() {
        service = new SsoRoleMappingService(repository, roleRepository,
                new TenantScope(userRepository, new OmniProperties()));
        when(roleRepository.findByRoleKey(any())).thenAnswer(invocation -> {
            String key = invocation.getArgument(0);
            RoleEntity role = new RoleEntity();
            role.setRoleKey(key);
            role.setName(key);
            return Optional.of(role);
        });
    }

    private SsoRoleMappingEntity rule(String protocol, String group, String role) {
        SsoRoleMappingEntity entity = new SsoRoleMappingEntity();
        entity.setProtocol(protocol);
        entity.setIdpGroup(group);
        entity.setRoleKey(role);
        entity.setTenantId("t-1");
        entity.setEnabled(true);
        return entity;
    }

    @Test
    void groupMatchResolvesToMappedRoleIgnoringCase() {
        when(repository.findAllByEnabledTrueAndTenantId("t-1"))
                .thenReturn(List.of(rule("oidc", "Omni Developers", "developer")));

        SsoRoleMappingService.Resolution result =
                service.resolve("oidc", List.of("omni developers"), "user");

        assertTrue(result.mapped());
        assertEquals("developer", result.role());
        assertEquals(List.of("Omni Developers"), result.matchedGroups());
    }

    @Test
    void multipleMatchesTakeHighestPrivilege() {
        when(repository.findAllByEnabledTrueAndTenantId("t-1")).thenReturn(List.of(
                rule("oidc", "omni-users", "user"),
                rule("oidc", "omni-admins", "admin"),
                rule("oidc", "omni-ops", "operator")));

        assertEquals("admin", service.resolve("oidc",
                List.of("omni-users", "omni-ops", "omni-admins"), "user").role());
    }

    @Test
    void wildcardProtocolAppliesToEveryProtocol() {
        when(repository.findAllByEnabledTrueAndTenantId("t-1"))
                .thenReturn(List.of(rule("*", "platform-team", "developer")));

        assertTrue(service.resolve("ldap", List.of("platform-team"), "user").mapped());
        assertEquals("developer", service.resolve("saml", List.of("platform-team"), "user").role());
    }

    @Test
    void otherProtocolRuleIsIgnored() {
        when(repository.findAllByEnabledTrueAndTenantId("t-1"))
                .thenReturn(List.of(rule("saml", "omni-admins", "admin")));

        SsoRoleMappingService.Resolution result =
                service.resolve("oidc", List.of("omni-admins"), "user");

        assertFalse(result.mapped());
        assertEquals("user", result.role());
    }

    @Test
    void unmatchedGroupFallsBackToDefaultRole() {
        when(repository.findAllByEnabledTrueAndTenantId("t-1")).thenReturn(List.of());

        assertEquals("operator", service.resolve("oidc", List.of("unknown"), "operator").role());
        // 兜底角色在平台不存在时收敛到 user，避免登录后拿到悬空角色
        when(roleRepository.findByRoleKey("ghost")).thenReturn(Optional.empty());
        assertEquals("user", service.resolve("oidc", List.of(), "ghost").role());
    }

    @Test
    void emptyGroupsSkipRepository() {
        SsoRoleMappingService.Resolution result = service.resolve("oidc", null, "user");

        assertFalse(result.mapped());
        assertEquals("user", result.role());
    }

    @Test
    void createRejectsUnsupportedProtocol() {
        BizException e = assertThrows(BizException.class,
                () -> service.create("kerberos", "g", "user", null, true));
        assertEquals(400, e.getCode());
    }

    @Test
    void createRejectsUnknownRole() {
        when(roleRepository.findByRoleKey("ghost")).thenReturn(Optional.empty());

        BizException e = assertThrows(BizException.class,
                () -> service.create("oidc", "g", "ghost", null, true));
        assertEquals(400, e.getCode());
    }

    @Test
    void createRejectsDuplicateMapping() {
        when(repository.findAllByTenantIdOrderByProtocolAscIdpGroupAsc("t-1"))
                .thenReturn(List.of(rule("oidc", "Omni Devs", "developer")));

        BizException e = assertThrows(BizException.class,
                () -> service.create("OIDC", "omni devs", "developer", null, true));
        assertEquals(409, e.getCode());
    }

    @Test
    void createNormalizesProtocolAndGroup() {
        when(repository.findAllByTenantIdOrderByProtocolAscIdpGroupAsc("t-1")).thenReturn(List.of());
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        var view = service.create(" OIDC ", "  Omni Admins  ", "admin", "运维组", true);

        assertEquals("oidc", view.get("protocol"));
        assertEquals("Omni Admins", view.get("idpGroup"));
        assertEquals("admin", view.get("roleKey"));
        assertTrue(String.valueOf(view.get("id")).startsWith("srm"));
    }
}

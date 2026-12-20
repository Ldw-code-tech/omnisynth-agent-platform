package com.omnisynth.authz;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.system.RoleEntity;
import com.omnisynth.system.RoleRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * 内置 RBAC 决策点单测（T-M16-11 兜底实现）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BuiltinRbacDecisionPointTest {

    @Mock
    private RoleRepository roleRepository;

    private BuiltinRbacDecisionPoint decisionPoint;

    @BeforeEach
    void setUp() {
        decisionPoint = new BuiltinRbacDecisionPoint(roleRepository, new ObjectMapper());
    }

    private void role(String key, String permissionsJson) {
        RoleEntity entity = new RoleEntity();
        entity.setRoleKey(key);
        entity.setPermissionsJson(permissionsJson);
        when(roleRepository.findByRoleKey(key)).thenReturn(Optional.of(entity));
    }

    private AuthorizationDecisionPoint.Request request(String role, String action, String resource) {
        return new AuthorizationDecisionPoint.Request("u-1", role, "t-1", action, resource, "x-1");
    }

    @Test
    void adminAlwaysAllowed() {
        AuthorizationDecisionPoint.Decision decision =
                decisionPoint.decide(request("admin", "delete", "tenant"));

        assertTrue(decision.allowed());
        assertEquals("allow", decision.decision());
        assertEquals("builtin", decision.evaluatedBy());
    }

    @Test
    void readMappedToUsePermissionPoint() {
        role("developer", "[\"use:agent\",\"manage:workflow\"]");

        assertTrue(decisionPoint.decide(request("developer", "read", "agent")).allowed());
        // read 不等价于 manage，最小权限拒绝
        assertFalse(decisionPoint.decide(request("developer", "delete", "agent")).allowed());
        assertTrue(decisionPoint.decide(request("developer", "publish", "workflow")).allowed());
    }

    @Test
    void unknownRoleDeniedByDefault() {
        when(roleRepository.findByRoleKey("ghost")).thenReturn(Optional.empty());

        AuthorizationDecisionPoint.Decision decision =
                decisionPoint.decide(request("ghost", "read", "agent"));

        assertFalse(decision.allowed());
        assertTrue(decision.reason().contains("最小权限"));
    }

    @Test
    void menuPermissionCoversReadOnSameModule() {
        role("auditor", "[\"menu:mcp\"]");

        // 只配了菜单权限的存量角色仍可读该模块
        assertTrue(decisionPoint.decide(request("auditor", "read", "mcp-service")).allowed());
    }

    @Test
    void usePermissionCoversReadButNotWrite() {
        role("auditor", "[\"use:mcp\"]");

        assertTrue(decisionPoint.decide(request("auditor", "read", "mcp-service")).allowed());
        // use 只覆盖读，写仍需 manage:mcp
        assertFalse(decisionPoint.decide(request("auditor", "write", "mcp-service")).allowed());
    }

    @Test
    void menuPermissionAloneCoversReadOnSameModule() {
        role("auditor", "[\"menu:mcp\"]");

        assertTrue(decisionPoint.decide(request("auditor", "read", "mcp-service")).allowed());
    }

    @Test
    void unknownResourceIsDeniedWithoutTouchingRepository() {
        AuthorizationDecisionPoint.Decision decision =
                decisionPoint.decide(request("developer", "read", "spaceship"));

        assertFalse(decision.allowed());
        assertTrue(decision.reason().contains("未知动作或资源"));
    }

    @Test
    void permissionPointMapping() {
        assertEquals("use:agent", decisionPoint.permissionPoint("invoke", "agent"));
        assertEquals("manage:mcp", decisionPoint.permissionPoint("delete", "mcp-service"));
        assertEquals("manage:system", decisionPoint.permissionPoint("write", "setting"));
        assertNull(decisionPoint.permissionPoint("fly", "agent"));
        assertNull(decisionPoint.permissionPoint("read", "unknown"));
    }

    @Test
    void brokenPermissionJsonTreatedAsEmpty() {
        role("operator", "not-json");

        assertFalse(decisionPoint.decide(request("operator", "read", "agent")).allowed());
        assertTrue(decisionPoint.readPermissions("not-json").isEmpty());
    }
}

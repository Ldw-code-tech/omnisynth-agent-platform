package com.omnisynth.authz;

import com.fasterxml.jackson.databind.ObjectMapper;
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

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 授权决策路由与降级单测（T-M16-11）。
 *
 * <p>内置决策点用真实实现 + 桩 RoleRepository，保证「降级后仍按 RBAC 真实判定」被覆盖。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AuthorizationRouterTest {

    @Mock
    private OpaDecisionPoint opa;
    @Mock
    private RoleRepository roleRepository;

    private OmniProperties properties;
    private AuthorizationDecisionPoint.Request request;
    private BuiltinRbacDecisionPoint builtin;

    @BeforeEach
    void setUp() {
        properties = new OmniProperties();
        request = new AuthorizationDecisionPoint.Request("u-1", "developer", "t-1", "read", "agent", "");
        builtin = new BuiltinRbacDecisionPoint(roleRepository, new ObjectMapper());
        RoleEntity developer = new RoleEntity();
        developer.setRoleKey("developer");
        developer.setPermissionsJson("[\"use:agent\",\"manage:workflow\"]");
        when(roleRepository.findByRoleKey("developer")).thenReturn(Optional.of(developer));
    }

    /** 授权 developer 读 agent，但不授权删除 */
    private AuthorizationRouter router() {
        return new AuthorizationRouter(properties, builtin, opa);
    }

    @Test
    void unconfiguredOpaGoesStraightToBuiltin() {
        when(opa.configured()).thenReturn(false);

        AuthorizationDecisionPoint.Decision decision = router().decide(request);

        assertTrue(decision.allowed());
        assertEquals("builtin", decision.evaluatedBy());
        assertFalse(decision.degraded());
    }

    @Test
    void opaSuccessIsUsedDirectly() {
        when(opa.configured()).thenReturn(true);
        when(opa.decide(any())).thenReturn(AuthorizationDecisionPoint.Decision.allow("p", "OPA 允许", "opa"));

        AuthorizationDecisionPoint.Decision decision = router().decide(request);

        assertTrue(decision.allowed());
        assertEquals("opa", decision.evaluatedBy());
    }

    @Test
    void opaFailureFallsBackToBuiltinAndCountsDegrade() {
        when(opa.configured()).thenReturn(true);
        when(opa.decide(any())).thenReturn(
                AuthorizationDecisionPoint.Decision.degradedTo(false, "p", "OPA 不可用：timeout", "opa"));
        AuthorizationRouter router = router();

        AuthorizationDecisionPoint.Decision decision = router.decide(request);

        // 默认 fail-open=false：回落内置 RBAC 真实判定，developer 有 use:agent 仍然放行
        assertTrue(decision.allowed());
        assertTrue(decision.degraded());
        assertEquals("builtin", decision.evaluatedBy());
        assertEquals(1, router.degradedCount());
        assertEquals(1, router.consecutiveFailures());
        assertTrue(router.lastDegradeReason().contains("OPA 不可用"));
        assertFalse(router.lastDegradeAt().isBlank());
    }

    @Test
    void degradeStillDeniesWhenBuiltinHasNoPermission() {
        when(opa.configured()).thenReturn(true);
        when(opa.decide(any())).thenReturn(
                AuthorizationDecisionPoint.Decision.degradedTo(true, "p", "OPA 不可用", "opa"));
        AuthorizationDecisionPoint.Request deleteRequest =
                new AuthorizationDecisionPoint.Request("u-1", "developer", "t-1", "delete", "agent", "");

        AuthorizationDecisionPoint.Decision decision = router().decide(deleteRequest);

        // OPA 声称放行但处于降级态，fail-open=false 时以内置判定为准
        assertFalse(decision.allowed());
        assertTrue(decision.degraded());
    }

    @Test
    void failOpenAllowsWhenOpaDown() {
        properties.getOpa().setFailOpen(true);
        when(opa.configured()).thenReturn(true);
        when(opa.decide(any())).thenReturn(
                AuthorizationDecisionPoint.Decision.degradedTo(false, "p", "OPA 不可用", "opa"));

        AuthorizationDecisionPoint.Decision decision = router().decide(request);

        assertTrue(decision.allowed());
        assertTrue(decision.degraded());
        assertEquals("fail-open", decision.policy());
    }

    @Test
    void consecutiveFailuresOpenBreaker() {
        properties.getOpa().setBreakerThreshold(2);
        properties.getOpa().setBreakerOpenSeconds(60);
        when(opa.configured()).thenReturn(true);
        when(opa.decide(any())).thenReturn(
                AuthorizationDecisionPoint.Decision.degradedTo(false, "p", "OPA 不可用", "opa"));
        AuthorizationRouter router = router();

        router.decide(request);
        router.decide(request);

        assertTrue(router.breakerOpen());
        assertEquals("builtin", router.activeDecisionPoint());
        // 熔断期间不再请求 OPA，但降级计数继续累加
        AuthorizationDecisionPoint.Decision decision = router.decide(request);
        assertTrue(decision.degraded());
        assertEquals(3, router.degradedCount());
        assertEquals(3, router.totalCount());
        assertTrue(decision.reason().contains("熔断中"));
    }

    @Test
    void successResetsFailureCounter() {
        when(opa.configured()).thenReturn(true);
        when(opa.decide(any()))
                .thenReturn(AuthorizationDecisionPoint.Decision.degradedTo(false, "p", "超时", "opa"))
                .thenReturn(AuthorizationDecisionPoint.Decision.allow("p", "OPA 允许", "opa"));
        AuthorizationRouter router = router();

        router.decide(request);
        assertEquals(1, router.consecutiveFailures());
        router.decide(request);
        assertEquals(0, router.consecutiveFailures());
        assertFalse(router.breakerOpen());
    }

    @Test
    void requireThrows403WhenDenied() {
        when(opa.configured()).thenReturn(false);
        AuthorizationDecisionPoint.Request deleteRequest =
                new AuthorizationDecisionPoint.Request("u-1", "developer", "t-1", "delete", "agent", "");

        com.omnisynth.common.BizException e = org.junit.jupiter.api.Assertions.assertThrows(
                com.omnisynth.common.BizException.class, () -> router().require(deleteRequest));
        assertEquals(403, e.getCode());
    }
}

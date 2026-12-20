package com.omnisynth.governance.gray;

import com.omnisynth.auth.UserEntity;
import com.omnisynth.auth.UserRepository;
import com.omnisynth.common.TenantScope;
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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * 灰度放量路由单测（T-M15-02 比例分流 / T-M15-03 三级白名单）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class GrayReleaseRouterTest {

    @Mock
    private GrayReleaseRepository releaseRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private TenantScope tenantScope;

    private GrayReleaseRouter router;

    @BeforeEach
    void setUp() {
        when(tenantScope.currentTenantId()).thenReturn("t-1");
        router = new GrayReleaseRouter(releaseRepository, userRepository, tenantScope);
    }

    private GrayReleaseEntity release(String status, int ratio) {
        GrayReleaseEntity entity = new GrayReleaseEntity();
        entity.setId("gray-1");
        entity.setTargetType("AGENT");
        entity.setTargetId("agent-1");
        entity.setStatus(status);
        entity.setRatio(ratio);
        entity.setGrayVersion("v2");
        entity.setBaselineVersion("v1");
        return entity;
    }

    private UserEntity user(String name, String role, String tenantId) {
        UserEntity entity = new UserEntity();
        entity.setName(name);
        entity.setRole(role);
        entity.setTenantId(tenantId);
        return entity;
    }

    @Test
    void noPolicyFallsToCurrentVersion() {
        when(releaseRepository.findByTargetTypeAndTargetId("AGENT", "agent-1")).thenReturn(Optional.empty());

        GrayDtos.RouteDecision decision = router.route("AGENT", "agent-1", "小李");

        // 无策略 = 存量全量对象，不能凭空分流到不存在的基线
        assertFalse(decision.gray());
        assertEquals(100, decision.ratio());
    }

    @Test
    void fullReleaseStatusSkipsRouting() {
        when(releaseRepository.findByTargetTypeAndTargetId("AGENT", "agent-1"))
                .thenReturn(Optional.of(release("已全量", 100)));

        GrayDtos.RouteDecision decision = router.route("AGENT", "agent-1", "小李");

        assertFalse(decision.gray());
        assertEquals("v2", decision.targetVersion());
    }

    @Test
    void pausedRatioRoutessToBaseline() {
        when(releaseRepository.findByTargetTypeAndTargetId("AGENT", "agent-1"))
                .thenReturn(Optional.of(release("灰度中", 0)));

        GrayDtos.RouteDecision decision = router.route("AGENT", "agent-1", "小李");

        assertFalse(decision.gray());
        assertEquals("v1", decision.targetVersion());
    }

    @Test
    void tenantWhitelistHitsFirst() {
        GrayReleaseEntity entity = release("灰度中", 5);
        entity.setWhiteTenants("t-1,t-9");
        entity.setWhiteUsers("别人");
        when(releaseRepository.findByTargetTypeAndTargetId("AGENT", "agent-1")).thenReturn(Optional.of(entity));
        when(userRepository.findFirstByName("小李")).thenReturn(Optional.of(user("小李", "operator", "t-9")));

        GrayDtos.RouteDecision decision = router.route("AGENT", "agent-1", "小李");

        assertTrue(decision.gray());
        assertTrue(decision.reason().contains("租户白名单"));
    }

    @Test
    void roleWhitelistHitsWhenTenantMisses() {
        GrayReleaseEntity entity = release("灰度中", 5);
        entity.setWhiteTenants("t-9");
        entity.setWhiteRoles("operator");
        when(releaseRepository.findByTargetTypeAndTargetId("AGENT", "agent-1")).thenReturn(Optional.of(entity));
        when(userRepository.findFirstByName("小李")).thenReturn(Optional.of(user("小李", "operator", "t-1")));

        GrayDtos.RouteDecision decision = router.route("AGENT", "agent-1", "小李");

        assertTrue(decision.gray());
        assertTrue(decision.reason().contains("角色白名单"));
    }

    @Test
    void userWhitelistHitsWhenTenantAndRoleMiss() {
        GrayReleaseEntity entity = release("灰度中", 5);
        entity.setWhiteUsers("小李");
        when(releaseRepository.findByTargetTypeAndTargetId("AGENT", "agent-1")).thenReturn(Optional.of(entity));
        when(userRepository.findFirstByName("小李")).thenReturn(Optional.of(user("小李", "developer", "t-1")));

        GrayDtos.RouteDecision decision = router.route("AGENT", "agent-1", "小李");

        assertTrue(decision.gray());
        assertTrue(decision.reason().contains("用户白名单"));
    }

    @Test
    void ratioHundredWithoutWhitelistGoesGray() {
        when(releaseRepository.findByTargetTypeAndTargetId("AGENT", "agent-1"))
                .thenReturn(Optional.of(release("灰度中", 100)));

        GrayDtos.RouteDecision decision = router.route("AGENT", "agent-1", "小李");

        assertTrue(decision.gray());
        assertEquals("v2", decision.targetVersion());
    }

    @Test
    void ratioRoutingIsStableForSameUser() {
        when(releaseRepository.findByTargetTypeAndTargetId("AGENT", "agent-1"))
                .thenReturn(Optional.of(release("灰度中", 50)));
        when(userRepository.findFirstByName(anyString())).thenReturn(Optional.empty());

        GrayDtos.RouteDecision first = router.route("AGENT", "agent-1", "小李");
        GrayDtos.RouteDecision second = router.route("AGENT", "agent-1", "小李");

        // 同一用户在同一比例下必须稳定落在同一侧，否则体验会一会新一会旧
        assertEquals(first.gray(), second.gray());
    }

    @Test
    void ratioRoutingSplitsDifferentUsers() {
        when(releaseRepository.findByTargetTypeAndTargetId("AGENT", "agent-1"))
                .thenReturn(Optional.of(release("灰度中", 50)));
        when(userRepository.findFirstByName(anyString())).thenReturn(Optional.empty());

        boolean anyGray = false;
        boolean anyBaseline = false;
        for (int i = 0; i < 60; i++) {
            boolean gray = router.route("AGENT", "agent-1", "用户" + i).gray();
            anyGray |= gray;
            anyBaseline |= !gray;
        }

        // 50% 档位在 60 个用户上应当两侧都有样本
        assertTrue(anyGray);
        assertTrue(anyBaseline);
    }

    @Test
    void bucketOfIsStableAndBounded() {
        int first = router.bucketOf("AGENT:agent-1:小李");
        int second = router.bucketOf("AGENT:agent-1:小李");

        assertEquals(first, second);
        assertTrue(first >= 0 && first < 100);
        assertNotEquals(router.bucketOf("AGENT:agent-1:小李"), router.bucketOf("AGENT:agent-2:小李"));
    }

    @Test
    void splitAndJoinRoundTrip() {
        assertEquals(List.of("a", "b"), GrayReleaseRouter.split("a, b ,, "));
        assertEquals(List.of(), GrayReleaseRouter.split(null));
        assertEquals("a,b", GrayReleaseRouter.join(List.of("a", "b", "a")));
        assertEquals(null, GrayReleaseRouter.join(List.of()));
    }
}

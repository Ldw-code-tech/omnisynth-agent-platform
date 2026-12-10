package com.omnisynth.developer;

import com.omnisynth.audit.AuditService;
import com.omnisynth.auth.UserRepository;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 开发者应用更新回归：状态流转白名单、非法取值与局部更新（空值不修改）。
 *
 * <p>只验证领域规则，不依赖真实数据库。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DeveloperServiceTest {

    @Mock
    private DevAppRepository appRepository;
    @Mock
    private AppKeyRepository keyRepository;
    @Mock
    private DevUsageRepository usageRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private AuditService auditService;

    private DeveloperService developerService;

    @BeforeEach
    void setUp() {
        ActorContext.set("tester");
        developerService = new DeveloperService(appRepository, keyRepository,
                usageRepository, userRepository, auditService);
    }

    @AfterEach
    void tearDown() {
        ActorContext.clear();
    }

    /** 构造归属当前操作人的应用实体 */
    private DevAppEntity app(String status) {
        DevAppEntity entity = new DevAppEntity();
        entity.setId("app-1");
        entity.setName("示例应用");
        entity.setDescription("描述");
        entity.setOwner("tester");
        entity.setEnvironment("沙箱");
        entity.setEndpoint("https://example.com");
        entity.setStatus(status);
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        return entity;
    }

    private void stubApp(DevAppEntity entity) {
        when(appRepository.findById("app-1")).thenReturn(Optional.of(entity));
        when(appRepository.save(any(DevAppEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(keyRepository.findByAppIdOrderByCreatedAtDesc("app-1")).thenReturn(List.of());
    }

    @Test
    void transitionDevToOnlineAppliesStatus() {
        DevAppEntity entity = app("开发中");
        stubApp(entity);
        DeveloperDtos.AppView view = developerService.updateApp("app-1",
                new DeveloperDtos.AppUpdateRequest(null, null, "已上线", null, null, null));
        assertEquals("已上线", entity.getStatus());
        assertEquals("已上线", view.status());
    }

    @Test
    void transitionOnlineToDisabledAppliesStatus() {
        DevAppEntity entity = app("已上线");
        stubApp(entity);
        developerService.updateApp("app-1",
                new DeveloperDtos.AppUpdateRequest(null, null, "已停用", null, null, null));
        assertEquals("已停用", entity.getStatus());
    }

    @Test
    void transitionDisabledToOnlineAppliesStatus() {
        DevAppEntity entity = app("已停用");
        stubApp(entity);
        developerService.updateApp("app-1",
                new DeveloperDtos.AppUpdateRequest(null, null, "已上线", null, null, null));
        assertEquals("已上线", entity.getStatus());
    }

    @Test
    void illegalTransitionThrowsConflict() {
        DevAppEntity entity = app("开发中");
        stubApp(entity);
        BizException ex = assertThrows(BizException.class, () -> developerService.updateApp("app-1",
                new DeveloperDtos.AppUpdateRequest(null, null, "已停用", null, null, null)));
        assertEquals(409, ex.getCode());
        assertEquals("开发中", entity.getStatus());
    }

    @Test
    void sameStatusIsNoOpAndPasses() {
        DevAppEntity entity = app("已上线");
        stubApp(entity);
        assertDoesNotThrow(() -> developerService.updateApp("app-1",
                new DeveloperDtos.AppUpdateRequest(null, null, "已上线", null, null, null)));
        assertEquals("已上线", entity.getStatus());
    }

    @Test
    void invalidStatusValueThrowsBadRequest() {
        DevAppEntity entity = app("开发中");
        stubApp(entity);
        BizException ex = assertThrows(BizException.class, () -> developerService.updateApp("app-1",
                new DeveloperDtos.AppUpdateRequest(null, null, "已删除", null, null, null)));
        assertEquals(400, ex.getCode());
    }

    @Test
    void blankFieldsAreNotModified() {
        DevAppEntity entity = app("开发中");
        stubApp(entity);
        DeveloperDtos.AppView view = developerService.updateApp("app-1",
                new DeveloperDtos.AppUpdateRequest(null, 500L, null, null, null, null));
        assertEquals("示例应用", entity.getName());
        assertEquals("开发中", entity.getStatus());
        assertEquals(500L, entity.getCallQuota());
        assertEquals("示例应用", view.name());
    }
}

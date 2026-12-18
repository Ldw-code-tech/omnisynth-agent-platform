package com.omnisynth.developer;

import com.omnisynth.audit.AuditService;
import com.omnisynth.auth.UserEntity;
import com.omnisynth.auth.UserRepository;
import com.omnisynth.common.ActorContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Token 成本归因回归（T-M10-04）。
 *
 * <p>验收口径：一次模型调用产生四个维度各一条账期行；同一对象同账期重复写是累加而不是新建；
 * 维度之间有独立 dimension 标记，单维度合计等于真实消耗（不重复计量）。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CostAttributionTest {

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
        when(usageRepository.findByAppIdAndKeyIdAndPeriodAndDimension(anyString(), anyString(),
                anyString(), anyString())).thenReturn(Optional.empty());
        when(usageRepository.save(any(DevUsageEntity.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        ActorContext.clear();
    }

    @Test
    void attributesToFourDimensions() {
        developerService.attributeTokens("task-1", "agent-1", "user-1", "t-1", 100, 40);

        ArgumentCaptor<DevUsageEntity> captor = ArgumentCaptor.forClass(DevUsageEntity.class);
        verify(usageRepository, times(4)).save(captor.capture());
        List<DevUsageEntity> rows = captor.getAllValues();

        assertEquals(List.of("task", "agent", "user", "tenant"),
                rows.stream().map(DevUsageEntity::getDimension).toList());
        assertEquals(List.of("task-1", "agent-1", "user-1", "t-1"),
                rows.stream().map(DevUsageEntity::getDimensionId).toList());
        // 每个维度都记满 140 tokens：维度之间是同一批 token 的不同切面，不是叠加
        rows.forEach(row -> assertEquals(140, row.getTokens()));
        rows.forEach(row -> assertEquals("cost-attribution", row.getAppId()));
    }

    @Test
    void accumulatesExistingPeriodRow() {
        DevUsageEntity existing = new DevUsageEntity();
        existing.setId("usage-1");
        existing.setAppId(DeveloperService.ATTRIBUTION_APP_ID);
        existing.setKeyId("user:user-1");
        existing.setPeriod(LocalDate.now().format(DateTimeFormatter.ofPattern("yyyy-MM")));
        existing.setDimension("user");
        existing.setDimensionId("user-1");
        existing.setCalls(2);
        existing.setTokens(50);
        when(usageRepository.findByAppIdAndKeyIdAndPeriodAndDimension(
                eq(DeveloperService.ATTRIBUTION_APP_ID), eq("user:user-1"), anyString(), eq("user")))
                .thenReturn(Optional.of(existing));

        developerService.attributeTokens("task-1", "agent-1", "user-1", "t-1", 10, 10);

        assertEquals(3, existing.getCalls());
        assertEquals(70, existing.getTokens());
        assertNotNull(existing.getUpdatedAt());
    }

    @Test
    void zeroTokensWritesNothing() {
        developerService.attributeTokens("task-1", "agent-1", "user-1", "t-1", 0, 0);
        verify(usageRepository, times(0)).save(any(DevUsageEntity.class));
    }

    @Test
    void resolvesUserIdFromAccount() {
        UserEntity user = new UserEntity();
        user.setId("u-9");
        user.setAccount("tester");
        user.setName("测试员");
        when(userRepository.findByAccount("tester")).thenReturn(Optional.of(user));

        assertEquals("u-9", developerService.userIdOf("tester"));
        // 解析不到时原样返回，避免丢失归因
        assertEquals("unknown", developerService.userIdOf("unknown"));
    }
}

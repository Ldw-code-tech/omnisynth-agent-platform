package com.omnisynth.observe;

import com.omnisynth.auth.UserEntity;
import com.omnisynth.auth.UserRepository;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.notification.NotificationService;
import com.omnisynth.system.TenantEntity;
import com.omnisynth.system.TenantRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 配额告警回归（T-M10-05）：阈值判定、窗口去重、收件人优先级与配额口径。
 *
 * <p>全部依赖以 Mock 替代，不触达数据库与真实通知通道。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class QuotaAlertSchedulerTest {

    @Mock
    private TenantRepository tenantRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private NotificationService notificationService;
    @Mock
    private QuotaAlertLogRepository alertLogRepository;
    @Mock
    private ObserveSubscriptionRepository subscriptionRepository;

    private OmniProperties properties;
    private QuotaAlertScheduler scheduler;

    @BeforeEach
    void setUp() {
        properties = new OmniProperties();
        properties.getObserve().setQuotaAlertPercent(80);
        properties.getObserve().setQuotaAlertIntervalHours(24);
        properties.getObserve().setQuotaAlertEnabled(true);
        scheduler = new QuotaAlertScheduler(tenantRepository, userRepository, notificationService,
                alertLogRepository, subscriptionRepository, properties);
    }

    private TenantEntity tenant(long calls, long callQuota, int seats) {
        TenantEntity entity = new TenantEntity();
        entity.setId("t-1");
        entity.setName("示例租户");
        entity.setCalls(calls);
        entity.setCallQuota(callQuota);
        entity.setSeats(seats);
        return entity;
    }

    private UserEntity user(String name, String role) {
        UserEntity entity = new UserEntity();
        entity.setId("u-" + name);
        entity.setName(name);
        entity.setRole(role);
        return entity;
    }

    private ObserveSubscriptionEntity subscription(String userId, String topic) {
        ObserveSubscriptionEntity entity = new ObserveSubscriptionEntity();
        entity.setId("osub-1");
        entity.setUserId(userId);
        entity.setTopic(topic);
        entity.setCreatedAt(LocalDateTime.now());
        return entity;
    }

    @Test
    void quotaFallsBackToSeatsWhenCallQuotaIsZero() {
        assertEquals(50_000L, scheduler.quotaOf(tenant(0, 0, 5)));
        assertEquals(800L, scheduler.quotaOf(tenant(0, 800, 5)));
        assertEquals(0L, scheduler.quotaOf(tenant(0, 0, 0)));
        assertEquals(0L, scheduler.quotaOf(null));
    }

    @Test
    void shouldAlertRejectsUsageBelowThreshold() {
        assertFalse(scheduler.shouldAlert("t-1", 79, 24));
        // 低于阈值时不应该去查告警日志，避免无谓查询
        verify(alertLogRepository, never())
                .findTopByTenantIdAndCreatedAtAfterOrderByCreatedAtDesc(anyString(), any());
    }

    @Test
    void shouldAlertRejectsWhenAlertedWithinWindow() {
        when(alertLogRepository.findTopByTenantIdAndCreatedAtAfterOrderByCreatedAtDesc(eq("t-1"), any()))
                .thenReturn(Optional.of(new QuotaAlertLogEntity()));
        assertFalse(scheduler.shouldAlert("t-1", 85, 24));
    }

    @Test
    void shouldAlertPassesWhenNoRecentAlert() {
        when(alertLogRepository.findTopByTenantIdAndCreatedAtAfterOrderByCreatedAtDesc(eq("t-1"), any()))
                .thenReturn(Optional.empty());
        assertTrue(scheduler.shouldAlert("t-1", 80, 24));
    }

    @Test
    void scanSendsAlertToAdminsAndWritesLog() {
        when(tenantRepository.findAll()).thenReturn(List.of(tenant(900, 1000, 1)));
        when(subscriptionRepository.findByTopic("quota")).thenReturn(List.of());
        when(userRepository.findAll()).thenReturn(List.of(user("admin1", "admin"), user("dev1", "developer")));
        when(alertLogRepository.findTopByTenantIdAndCreatedAtAfterOrderByCreatedAtDesc(eq("t-1"), any()))
                .thenReturn(Optional.empty());
        when(alertLogRepository.save(any(QuotaAlertLogEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        scheduler.scanQuota();

        // 只通知管理员，开发者不接收默认告警
        verify(notificationService, times(1)).notify(eq("admin1"), eq("租户调用配额即将用尽"),
                anyString(), eq(QuotaAlertScheduler.ALERT_TYPE), eq(QuotaAlertScheduler.LINK_TYPE), eq("t-1"));
        verify(notificationService, never()).notify(eq("dev1"), anyString(), anyString(), anyString(),
                anyString(), anyString());
        ArgumentCaptor<QuotaAlertLogEntity> captor = ArgumentCaptor.forClass(QuotaAlertLogEntity.class);
        verify(alertLogRepository).save(captor.capture());
        assertEquals(90L, captor.getValue().getPercent());
    }

    @Test
    void scanPrefersSubscribersOverAdmins() {
        when(tenantRepository.findAll()).thenReturn(List.of(tenant(1000, 1000, 1)));
        when(subscriptionRepository.findByTopic("quota"))
                .thenReturn(List.of(subscription("alice", "quota"), subscription("bob", "quota")));
        when(alertLogRepository.findTopByTenantIdAndCreatedAtAfterOrderByCreatedAtDesc(eq("t-1"), any()))
                .thenReturn(Optional.empty());
        when(alertLogRepository.save(any(QuotaAlertLogEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        scheduler.scanQuota();

        // 有订阅人时不再退化为管理员兜底，标题切换到「已用尽」口径
        verify(notificationService).notify(eq("alice"), eq("租户调用配额已用尽"), anyString(),
                eq(QuotaAlertScheduler.ALERT_TYPE), eq(QuotaAlertScheduler.LINK_TYPE), eq("t-1"));
        verify(notificationService).notify(eq("bob"), eq("租户调用配额已用尽"), anyString(),
                eq(QuotaAlertScheduler.ALERT_TYPE), eq(QuotaAlertScheduler.LINK_TYPE), eq("t-1"));
        verify(userRepository, never()).findAll();
    }

    @Test
    void scanSkipsTenantBelowThreshold() {
        when(tenantRepository.findAll()).thenReturn(List.of(tenant(100, 1000, 1)));
        when(subscriptionRepository.findByTopic("quota")).thenReturn(List.of(subscription("alice", "quota")));

        scheduler.scanQuota();

        verify(notificationService, never()).notify(anyString(), anyString(), anyString(), anyString(),
                anyString(), anyString());
        verify(alertLogRepository, never()).save(any(QuotaAlertLogEntity.class));
    }

    @Test
    void scanDoesNothingWhenAlertDisabled() {
        properties.getObserve().setQuotaAlertEnabled(false);

        scheduler.scanQuota();

        verify(tenantRepository, never()).findAll();
        verify(notificationService, never()).notify(anyString(), anyString(), anyString(), anyString(),
                anyString(), anyString());
    }
}

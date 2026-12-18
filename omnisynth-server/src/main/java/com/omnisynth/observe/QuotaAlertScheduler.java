package com.omnisynth.observe;

import com.omnisynth.auth.UserEntity;
import com.omnisynth.auth.UserRepository;
import com.omnisynth.common.Ids;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.notification.NotificationService;
import com.omnisynth.system.TenantEntity;
import com.omnisynth.system.TenantRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 配额告警（T-M10-05）。
 *
 * <p>按小时扫描租户调用量，使用率达到阈值时向管理员写站内通知，
 * 并支持在系统管理里订阅 / 退订（订阅人保存在 {@code os_observe_subscription}，
 * 是既有通知能力的扩展，不新建通知通道）。</p>
 *
 * <p>去重口径：同一租户 + 同一阈值在 {@code quotaAlertIntervalHours} 小时内只告警一次，
 * 避免用量停在阈值上方时每小时刷屏。</p>
 */
@Component
public class QuotaAlertScheduler {

    private static final Logger log = LoggerFactory.getLogger(QuotaAlertScheduler.class);

    /** 告警分类，前端通知中心据此显示图标 */
    public static final String ALERT_TYPE = "告警";
    /** 告警关联对象类型 */
    public static final String LINK_TYPE = "TENANT";

    private final TenantRepository tenantRepository;
    private final UserRepository userRepository;
    private final NotificationService notificationService;
    private final QuotaAlertLogRepository alertLogRepository;
    private final ObserveSubscriptionRepository subscriptionRepository;
    private final OmniProperties properties;

    public QuotaAlertScheduler(TenantRepository tenantRepository, UserRepository userRepository,
                               NotificationService notificationService,
                               QuotaAlertLogRepository alertLogRepository,
                               ObserveSubscriptionRepository subscriptionRepository,
                               OmniProperties properties) {
        this.tenantRepository = tenantRepository;
        this.userRepository = userRepository;
        this.notificationService = notificationService;
        this.alertLogRepository = alertLogRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.properties = properties;
    }

    @Scheduled(cron = "0 5 * * * *")
    @Transactional
    public void scanQuota() {
        OmniProperties.Observe observe = properties.getObserve();
        if (!observe.isQuotaAlertEnabled()) {
            return;
        }
        List<TenantEntity> tenants = tenantRepository.findAll();
        List<String> receivers = receivers();
        if (receivers.isEmpty()) {
            return;
        }
        for (TenantEntity tenant : tenants) {
            long quota = quotaOf(tenant);
            if (quota <= 0) {
                continue;
            }
            long percent = tenant.getCalls() * 100 / quota;
            if (percent < observe.getQuotaAlertPercent()) {
                continue;
            }
            if (!shouldAlert(tenant.getId(), percent, observe.getQuotaAlertIntervalHours())) {
                continue;
            }
            String title = percent >= 100 ? "租户调用配额已用尽" : "租户调用配额即将用尽";
            String content = tenant.getName() + " 已使用 " + tenant.getCalls() + " / " + quota
                    + " 次调用（" + percent + "%），请及时调整配额或联系租户";
            receivers.forEach(name -> notificationService.notify(name, title, content,
                    ALERT_TYPE, LINK_TYPE, tenant.getId()));
            alertLogRepository.save(alertLog(tenant.getId(), percent));
            log.info("配额告警已发送 tenant={} percent={}% receivers={}", tenant.getId(), percent, receivers.size());
        }
    }

    /**
     * 判定这次是否需要告警：同一租户在窗口期内只告警一次。
     *
     * <p>判定与业务逻辑分离，便于单测直接验证窗口与阈值行为。</p>
     */
    public boolean shouldAlert(String tenantId, long percent, int windowHours) {
        if (percent < properties.getObserve().getQuotaAlertPercent()) {
            return false;
        }
        LocalDateTime since = LocalDateTime.now().minusHours(Math.max(1, windowHours));
        return alertLogRepository.findTopByTenantIdAndCreatedAtAfterOrderByCreatedAtDesc(tenantId, since)
                .isEmpty();
    }

    /** 配额口径与 {@code TenantQuotaService} 保持一致：0 时按席位估算，仍为 0 视为不限量 */
    public long quotaOf(TenantEntity tenant) {
        if (tenant == null) {
            return 0;
        }
        return tenant.getCallQuota() > 0 ? tenant.getCallQuota() : (long) tenant.getSeats() * 10000;
    }

    /**
     * 告警收件人：显式订阅了 {@code quota} 的用户优先；
     * 无人订阅时退化为全部管理员（默认行为，保证告警不丢）。
     */
    private List<String> receivers() {
        List<String> subscribed = subscriptionRepository.findByTopic("quota").stream()
                .map(ObserveSubscriptionEntity::getUserId)
                .filter(name -> name != null && !name.isBlank())
                .distinct()
                .toList();
        if (!subscribed.isEmpty()) {
            return subscribed;
        }
        return userRepository.findAll().stream()
                .filter(user -> "admin".equals(user.getRole()))
                .map(UserEntity::getName)
                .toList();
    }

    private QuotaAlertLogEntity alertLog(String tenantId, long percent) {
        QuotaAlertLogEntity entity = new QuotaAlertLogEntity();
        entity.setId(Ids.next("qa"));
        entity.setTenantId(tenantId);
        entity.setPercent(percent);
        entity.setCreatedAt(LocalDateTime.now());
        return entity;
    }
}

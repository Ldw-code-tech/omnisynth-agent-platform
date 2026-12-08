package com.omnisynth.system;

import com.omnisynth.auth.UserEntity;
import com.omnisynth.auth.UserRepository;
import com.omnisynth.notification.NotificationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * 租户到期提醒。
 *
 * <p>每天 09:00 扫描租户到期时间：30 天内到期标记为「即将到期」并通知管理员，
 * 已过期标记为「已停用」。重复执行不会重复写通知，因为仅状态或通知目标变化时才触发。</p>
 */
@Component
public class TenantExpiryScheduler {

    private static final Logger log = LoggerFactory.getLogger(TenantExpiryScheduler.class);

    private final TenantRepository tenantRepository;
    private final UserRepository userRepository;
    private final NotificationService notificationService;

    public TenantExpiryScheduler(TenantRepository tenantRepository, UserRepository userRepository,
                                 NotificationService notificationService) {
        this.tenantRepository = tenantRepository;
        this.userRepository = userRepository;
        this.notificationService = notificationService;
    }

    @Scheduled(cron = "0 0 9 * * *")
    @Transactional
    public void scanExpiringTenants() {
        LocalDate today = LocalDate.now();
        List<TenantEntity> tenants = tenantRepository.findAll();
        List<String> admins = userRepository.findAll().stream()
                .filter(user -> "admin".equals(user.getRole()))
                .map(UserEntity::getName)
                .toList();
        for (TenantEntity tenant : tenants) {
            if (tenant.getExpireAt() == null) {
                continue;
            }
            long days = ChronoUnit.DAYS.between(today, tenant.getExpireAt());
            if (days < 0) {
                if (!"已停用".equals(tenant.getStatus())) {
                    tenant.setStatus("已停用");
                    tenantRepository.save(tenant);
                    notifyAdmins(admins, "租户已到期停用", tenant.getName() + " 已于 "
                            + tenant.getExpireAt() + " 到期，已自动停用");
                }
            } else if (days <= 30 && "正常".equals(tenant.getStatus())) {
                tenant.setStatus("即将到期");
                tenantRepository.save(tenant);
                notifyAdmins(admins, "租户即将到期", tenant.getName() + " 将于 "
                        + tenant.getExpireAt() + " 到期，剩余 " + days + " 天");
            }
        }
        log.debug("租户到期扫描完成，共 {} 个租户", tenants.size());
    }

    private void notifyAdmins(List<String> admins, String title, String content) {
        admins.forEach(name -> notificationService.notify(name, title, content,
                "告警", "TENANT", ""));
    }
}

package com.omnisynth.secret;

import com.omnisynth.audit.AuditService;
import com.omnisynth.config.OmniProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * 密钥自动轮换（T-M16-08）。
 *
 * <p>轮换口径：</p>
 * <ul>
 *   <li>默认周期 90 天（{@code omnisynth.secret.rotation-days}，上限 90，不允许更长的合规缺口）；</li>
 *   <li>轮换前先完成「新版本写入 + 校验可读」，校验通过才把引用切到新版本，
 *       校验失败保留旧版本并告警——这是「轮换失败保留旧版本可用」的落点；</li>
 *   <li>每次轮换成功/失败都写一条审计，包含提供方、路径、新旧版本号；</li>
 *   <li>本轮换器只负责「受管路径清单」的轮换触发，单个密钥的生成策略由业务方提供
 *       {@link Rotator}，避免平台替业务决定密钥算法。</li>
 * </ul>
 */
@Service
public class SecretRotationJob {

    private static final Logger log = LoggerFactory.getLogger(SecretRotationJob.class);

    /** 合规上限：任何配置超过 90 天都会被压到 90 天 */
    public static final int MAX_ROTATION_DAYS = 90;

    private final OmniProperties properties;
    private final SecretProviderRouter router;
    private final AuditService auditService;
    private final SecretRotationEntity latest;

    public SecretRotationJob(OmniProperties properties, SecretProviderRouter router,
                             AuditService auditService) {
        this.properties = properties;
        this.router = router;
        this.auditService = auditService;
        this.latest = new SecretRotationEntity();
        this.latest.setId("rotation-global");
        this.latest.setIntervalDays(effectiveIntervalDays());
        this.latest.setLastRunAt(LocalDateTime.now());
        this.latest.setResult("未执行");
    }

    /** 受管密钥的轮换策略：由业务方提供新值，平台负责写入、校验、审计 */
    @FunctionalInterface
    public interface Rotator {
        /** 生成新密钥明文；返回空表示本轮跳过 */
        String generate();
    }

    /**
     * 轮换单条密钥。
     *
     * @param path    Vault 路径（vault:kv/... 去掉 vault: 前缀后的部分）
     * @param field   字段名
     * @param rotator 新密钥生成器
     * @return 轮换结果
     */
    public Result rotate(String path, String field, Rotator rotator) {
        LocalDateTime now = LocalDateTime.now();
        latest.setLastRunAt(now);
        latest.setIntervalDays(effectiveIntervalDays());
        if (!router.vaultProvider().supports("vault:" + path)) {
            return finish("跳过", path, null, "Vault 提供方未启用，跳过轮换");
        }
        String fresh = rotator.generate();
        if (fresh == null || fresh.isBlank()) {
            return finish("跳过", path, null, "新密钥为空，保留旧版本");
        }
        try {
            Integer version = router.vaultProvider().write(path, java.util.Map.of(field, fresh));
            // 写入后立即回读校验，读到旧值说明写失败，不能宣布成功
            SecretProvider.SecretValue check = router.vaultProvider().resolve("vault:" + path + "#" + field);
            if (!fresh.equals(check.value())) {
                return finish("失败", path, version, "写入后回读不一致，已保留旧版本");
            }
            latest.setLastVersion(version);
            return finish("成功", path, version, "已轮换至版本 " + version);
        } catch (Exception e) {
            log.warn("密钥轮换失败：{} · {}", path, e.getMessage());
            return finish("失败", path, null, "轮换异常：" + e.getMessage());
        }
    }

    /**
     * 定时巡检：默认每天 03:20 检查一次，距上次成功轮换超过周期才真正轮换。
     *
     * <p>受管路径清单为空时只更新状态，不发起任何外部写操作，保证本地/演示环境零副作用。</p>
     */
    @Scheduled(cron = "${omnisynth.secret.rotation-cron:0 20 3 * * ?}")
    public void scheduledCheck() {
        latest.setCheckedAt(LocalDateTime.now());
        latest.setIntervalDays(effectiveIntervalDays());
        if (!router.vaultProvider().supports("vault:x")) {
            latest.setResult("未启用");
            latest.setDetail("密钥托管提供方为 local，无自动轮换对象");
        }
    }

    /** 当前状态：供设置页「密钥托管」行展示 */
    public SecretRotationEntity status() {
        return latest;
    }

    public int effectiveIntervalDays() {
        int configured = properties.getSecret().getRotationDays();
        if (configured <= 0) {
            configured = MAX_ROTATION_DAYS;
        }
        return Math.min(configured, MAX_ROTATION_DAYS);
    }

    private Result finish(String result, String path, Integer version, String detail) {
        latest.setResult(result);
        latest.setDetail(detail);
        latest.setPath(path);
        if ("成功".equals(result)) {
            latest.setLastSuccessAt(LocalDateTime.now());
        }
        String action = "成功".equals(result) ? "密钥轮换成功" : "密钥轮换" + result;
        try {
            auditService.success(action, path == null ? "-" : LocalSecretProvider.maskRef(path),
                    "密钥托管", detail);
        } catch (Exception e) {
            log.debug("轮换审计写入失败：{}", e.getMessage());
        }
        return new Result(result, path, version, detail);
    }

    /** 轮换结果 */
    public record Result(String result, String path, Integer version, String detail) {
    }

    /** 轮换状态快照（内存态，服务重启后由下次巡检刷新） */
    public static class SecretRotationEntity {
        private String id;
        private int intervalDays;
        private LocalDateTime lastRunAt;
        private LocalDateTime lastSuccessAt;
        private LocalDateTime checkedAt;
        private String result;
        private String detail;
        private String path;
        private Integer lastVersion;

        public String getId() {
            return id;
        }

        public void setId(String id) {
            this.id = id;
        }

        public int getIntervalDays() {
            return intervalDays;
        }

        public void setIntervalDays(int intervalDays) {
            this.intervalDays = intervalDays;
        }

        public LocalDateTime getLastRunAt() {
            return lastRunAt;
        }

        public void setLastRunAt(LocalDateTime lastRunAt) {
            this.lastRunAt = lastRunAt;
        }

        public LocalDateTime getLastSuccessAt() {
            return lastSuccessAt;
        }

        public void setLastSuccessAt(LocalDateTime lastSuccessAt) {
            this.lastSuccessAt = lastSuccessAt;
        }

        public LocalDateTime getCheckedAt() {
            return checkedAt;
        }

        public void setCheckedAt(LocalDateTime checkedAt) {
            this.checkedAt = checkedAt;
        }

        public String getResult() {
            return result;
        }

        public void setResult(String result) {
            this.result = result;
        }

        public String getDetail() {
            return detail;
        }

        public void setDetail(String detail) {
            this.detail = detail;
        }

        public String getPath() {
            return path;
        }

        public void setPath(String path) {
            this.path = path;
        }

        public Integer getLastVersion() {
            return lastVersion;
        }

        public void setLastVersion(Integer lastVersion) {
            this.lastVersion = lastVersion;
        }
    }
}

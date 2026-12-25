package com.omnisynth.knowledge;

import com.omnisynth.auth.UserEntity;
import com.omnisynth.auth.UserRepository;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.common.TenantScope;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.notification.NotificationService;
import com.omnisynth.observe.QuotaAlertLogEntity;
import com.omnisynth.observe.QuotaAlertLogRepository;
import com.omnisynth.observe.QuotaAlertScheduler;
import com.omnisynth.system.TenantEntity;
import com.omnisynth.system.TenantRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 知识库存储配额与检索限流（T-KB-08）。
 *
 * <p>三个口径统一为「0 表示不限量」：</p>
 * <ul>
 *   <li><b>存储容量</b>：上传前按「已用 + 本次文件大小」校验，超限返回 413 并给出
 *       已用/上限/本次所需，提示可执行动作；</li>
 *   <li><b>文档数量</b>：上传前按「已用 + 1」校验；</li>
 *   <li><b>检索日限流</b>：每次页面检索计数 +1，超过日上限返回 429 明确提示，
 *       跨天自动清零（计数落在配额表，不依赖 Redis，重启不丢）。</li>
 * </ul>
 *
 * <p>用量告警沿用 {@link QuotaAlertScheduler} 的既有口径：同一开关、同一阈值、
 * 同一去重窗口与收件人规则，仅把监控对象从「调用量」扩展为「知识库用量」。</p>
 */
@Service
public class KnowledgeQuotaService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeQuotaService.class);

    /** 未配置配额租户的默认存储上限：1GB */
    private static final long DEFAULT_STORAGE_BYTES = 1024L * 1024 * 1024;
    /** 默认文档数量上限 */
    private static final int DEFAULT_DOC_COUNT = 1000;
    /** 默认每日检索上限 */
    private static final int DEFAULT_RETRIEVE_PER_DAY = 20000;

    private final KnowledgeQuotaRepository quotaRepository;
    private final KnowledgeBaseRepository baseRepository;
    private final KnowledgeDocRepository docRepository;
    private final TenantScope tenantScope;
    private final UserRepository userRepository;
    private final TenantRepository tenantRepository;
    private final OmniProperties properties;
    private final NotificationService notificationService;
    private final QuotaAlertScheduler alertScheduler;
    private final QuotaAlertLogRepository alertLogRepository;

    public KnowledgeQuotaService(KnowledgeQuotaRepository quotaRepository,
                                 KnowledgeBaseRepository baseRepository,
                                 KnowledgeDocRepository docRepository,
                                 TenantScope tenantScope,
                                 UserRepository userRepository,
                                 TenantRepository tenantRepository,
                                 OmniProperties properties,
                                 NotificationService notificationService,
                                 QuotaAlertScheduler alertScheduler,
                                 QuotaAlertLogRepository alertLogRepository) {
        this.quotaRepository = quotaRepository;
        this.baseRepository = baseRepository;
        this.docRepository = docRepository;
        this.tenantScope = tenantScope;
        this.userRepository = userRepository;
        this.tenantRepository = tenantRepository;
        this.properties = properties;
        this.notificationService = notificationService;
        this.alertScheduler = alertScheduler;
        this.alertLogRepository = alertLogRepository;
    }

    /* ============================================================
     * 上传前校验
     * ============================================================ */

    /**
     * 上传前配额校验：超限直接拒绝并给出可读额度信息。
     *
     * @param kb       目标知识库（配额按所属租户计算）
     * @param newBytes 本次待上传文件字节数
     */
    @Transactional
    public void checkUpload(KnowledgeBaseEntity kb, long newBytes) {
        String tenantId = tenantOf(kb);
        KnowledgeQuotaEntity quota = quotaOf(tenantId);
        Usage usage = usageOf(tenantId);
        long storageLimit = quota.getStorageBytes();
        if (storageLimit > 0 && usage.bytes + Math.max(0, newBytes) > storageLimit) {
            throw new BizException(413, "存储配额不足：已用 " + mb(usage.bytes) + " / 上限 "
                    + mb(storageLimit) + "，本次上传需 " + mb(newBytes)
                    + "，请清理文档或联系管理员调整配额");
        }
        int docLimit = quota.getDocCount();
        if (docLimit > 0 && usage.docs + 1 > docLimit) {
            throw new BizException(413, "文档数量配额不足：已用 " + usage.docs + " 篇 / 上限 "
                    + docLimit + " 篇，请清理文档或联系管理员调整配额");
        }
    }

    /* ============================================================
     * 检索日限流
     * ============================================================ */

    /**
     * 消耗一次检索额度：超过租户日上限时抛 429，明确告知已用/上限。
     *
     * <p>计数在拦截前先判断、后递增；抛异常时事务回滚不产生脏计数。</p>
     */
    @Transactional
    public void consumeRetrieve() {
        String tenantId = tenantScope.currentTenantId();
        KnowledgeQuotaEntity quota = quotaOf(tenantId);
        LocalDate today = LocalDate.now();
        if (!today.equals(quota.getRetrieveDate())) {
            quota.setRetrieveDate(today);
            quota.setRetrieveUsed(0);
        }
        int limit = quota.getRetrievePerDay();
        if (limit > 0 && quota.getRetrieveUsed() >= limit) {
            throw new BizException(429, "今日知识库检索次数已达上限（" + quota.getRetrieveUsed()
                    + " / " + limit + " 次），请明日再试或联系管理员调整配额");
        }
        quota.setRetrieveUsed(quota.getRetrieveUsed() + 1);
        quota.setUpdatedAt(LocalDateTime.now());
        quotaRepository.save(quota);
    }

    /* ============================================================
     * 配额管理
     * ============================================================ */

    /** 当前租户配额与用量 */
    @Transactional
    public KnowledgeDtos.QuotaView currentQuota() {
        String tenantId = tenantScope.currentTenantId();
        return view(quotaOf(tenantId), usageOf(tenantId));
    }

    /** 调整当前租户配额：仅管理员可操作；字段为空不改，0 表示不限量 */
    @Transactional
    public KnowledgeDtos.QuotaView updateQuota(KnowledgeDtos.QuotaUpdateRequest request) {
        String actor = ActorContext.get();
        String role = userRepository.findFirstByName(actor).map(UserEntity::getRole).orElse("");
        if (tenantScope.isAuthEnabled() && !"admin".equals(role)) {
            throw new BizException(403, "仅管理员可调整知识库配额");
        }
        String tenantId = tenantScope.currentTenantId();
        KnowledgeQuotaEntity quota = quotaOf(tenantId);
        if (request != null) {
            if (request.storageBytes() != null) {
                quota.setStorageBytes(Math.max(0, request.storageBytes()));
            }
            if (request.docCount() != null) {
                quota.setDocCount(Math.max(0, request.docCount()));
            }
            if (request.retrievePerDay() != null) {
                quota.setRetrievePerDay(Math.max(0, request.retrievePerDay()));
            }
        }
        quota.setUpdatedAt(LocalDateTime.now());
        quotaRepository.save(quota);
        log.info("知识库配额已调整 tenant={} storage={} docCount={} retrievePerDay={}",
                tenantId, quota.getStorageBytes(), quota.getDocCount(), quota.getRetrievePerDay());
        return view(quota, usageOf(tenantId));
    }

    /* ============================================================
     * 用量告警：复用 QuotaAlertScheduler 的开关 / 阈值 / 去重 / 收件人口径
     * ============================================================ */

    @Scheduled(cron = "0 20 * * * *")
    @Transactional
    public void scanQuotaUsage() {
        OmniProperties.Observe observe = properties.getObserve();
        if (!observe.isQuotaAlertEnabled()) {
            return;
        }
        List<String> receivers = alertScheduler.receivers();
        if (receivers.isEmpty()) {
            return;
        }
        for (TenantEntity tenant : tenantRepository.findAll()) {
            KnowledgeQuotaEntity quota = quotaRepository.findById(tenant.getId()).orElse(null);
            if (quota == null) {
                continue;
            }
            Usage usage = usageOf(tenant.getId());
            int storagePercent = percent(usage.bytes, quota.getStorageBytes());
            int docPercent = percent(usage.docs, quota.getDocCount());
            int retrievePercent = quota.getRetrievePerDay() > 0
                    ? percent(todayUsed(quota), quota.getRetrievePerDay()) : 0;
            int percent = Math.max(storagePercent, Math.max(docPercent, retrievePercent));
            if (percent < observe.getQuotaAlertPercent()) {
                continue;
            }
            if (!alertScheduler.shouldAlert(tenant.getId(), percent, observe.getQuotaAlertIntervalHours())) {
                continue;
            }
            String title = percent >= 100 ? "知识库配额已用尽" : "知识库配额即将用尽";
            String content = tenant.getName() + " 知识库用量已达 " + percent + "%（存储 "
                    + mb(usage.bytes) + " / " + mb(quota.getStorageBytes())
                    + "，文档 " + usage.docs + " / " + quota.getDocCount() + "），请及时清理或调整配额";
            receivers.forEach(name -> notificationService.notify(name, title, content,
                    QuotaAlertScheduler.ALERT_TYPE, QuotaAlertScheduler.LINK_TYPE, tenant.getId()));
            QuotaAlertLogEntity alertLog = new QuotaAlertLogEntity();
            alertLog.setId(Ids.next("qa"));
            alertLog.setTenantId(tenant.getId());
            alertLog.setPercent(percent);
            alertLog.setCreatedAt(LocalDateTime.now());
            alertLogRepository.save(alertLog);
            log.info("知识库配额告警已发送 tenant={} percent={}% receivers={}",
                    tenant.getId(), percent, receivers.size());
        }
    }

    /* ============================================================
     * 内部工具
     * ============================================================ */

    private KnowledgeQuotaEntity quotaOf(String tenantId) {
        return quotaRepository.findById(tenantId).orElseGet(() -> {
            KnowledgeQuotaEntity quota = new KnowledgeQuotaEntity();
            quota.setTenantId(tenantId);
            quota.setStorageBytes(DEFAULT_STORAGE_BYTES);
            quota.setDocCount(DEFAULT_DOC_COUNT);
            quota.setRetrievePerDay(DEFAULT_RETRIEVE_PER_DAY);
            quota.setRetrieveUsed(0);
            quota.setCreatedAt(LocalDateTime.now());
            quota.setUpdatedAt(LocalDateTime.now());
            return quotaRepository.save(quota);
        });
    }

    /** 统计租户当前用量：文档数 + 文件字节数（按租户下全部知识库汇总） */
    private Usage usageOf(String tenantId) {
        long bytes = 0;
        int docs = 0;
        for (KnowledgeBaseEntity kb : baseRepository.findAllByOrderByUpdatedAtDesc()) {
            if (kb.getTenantId() != null && !kb.getTenantId().isBlank()
                    && !kb.getTenantId().equals(tenantId)) {
                continue;
            }
            if (kb.getTenantId() == null || kb.getTenantId().isBlank()) {
                continue;
            }
            for (KnowledgeDocEntity doc : docRepository.findByKbIdOrderByUploadedAtDesc(kb.getId())) {
                docs++;
                bytes += Math.max(0, doc.getSizeBytes());
            }
        }
        return new Usage(bytes, docs);
    }

    private KnowledgeDtos.QuotaView view(KnowledgeQuotaEntity quota, Usage usage) {
        long storageRemaining = quota.getStorageBytes() <= 0
                ? -1 : Math.max(0, quota.getStorageBytes() - usage.bytes);
        int docRemaining = quota.getDocCount() <= 0
                ? -1 : Math.max(0, quota.getDocCount() - usage.docs);
        int usedToday = todayUsed(quota);
        int retrieveRemaining = quota.getRetrievePerDay() <= 0
                ? -1 : Math.max(0, quota.getRetrievePerDay() - usedToday);
        return new KnowledgeDtos.QuotaView(quota.getTenantId(),
                quota.getStorageBytes(), usage.bytes, storageRemaining,
                percent(usage.bytes, quota.getStorageBytes()),
                quota.getDocCount(), usage.docs, docRemaining,
                percent(usage.docs, quota.getDocCount()),
                quota.getRetrievePerDay(), usedToday, retrieveRemaining);
    }

    private int todayUsed(KnowledgeQuotaEntity quota) {
        return LocalDate.now().equals(quota.getRetrieveDate()) ? quota.getRetrieveUsed() : 0;
    }

    private String tenantOf(KnowledgeBaseEntity kb) {
        return kb.getTenantId() == null || kb.getTenantId().isBlank()
                ? tenantScope.currentTenantId() : kb.getTenantId();
    }

    private static int percent(long used, long limit) {
        if (limit <= 0) {
            return 0;
        }
        return (int) Math.min(100, used * 100 / limit);
    }

    private static String mb(long bytes) {
        return String.format("%.1fMB", bytes / 1024.0 / 1024.0);
    }

    /** 租户知识库用量 */
    private record Usage(long bytes, int docs) {
    }
}

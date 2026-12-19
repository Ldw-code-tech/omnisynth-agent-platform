package com.omnisynth.developer;

import com.omnisynth.audit.AuditService;
import com.omnisynth.auth.UserEntity;
import com.omnisynth.auth.UserRepository;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

/**
 * 开发者平台服务：应用、AppKey、沙箱、安全扫描与计量账单。
 */
@Service
public class DeveloperService {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(DeveloperService.class);

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final DateTimeFormatter PERIOD_FMT = DateTimeFormatter.ofPattern("yyyy-MM");

    private final DevAppRepository appRepository;
    private final AppKeyRepository keyRepository;
    private final DevUsageRepository usageRepository;
    private final UserRepository userRepository;
    private final AuditService auditService;
    private final SecureRandom random = new SecureRandom();

    @Value("${omnisynth.developer.call-unit-price:0.02}")
    private double callUnitPrice;
    @Value("${omnisynth.developer.token-unit-price:0.0001}")
    private double tokenUnitPrice;
    @Value("${omnisynth.developer.revenue-share-rate:0.7}")
    private double revenueShareRate;

    public DeveloperService(DevAppRepository appRepository, AppKeyRepository keyRepository,
                            DevUsageRepository usageRepository, UserRepository userRepository,
                            AuditService auditService) {
        this.appRepository = appRepository;
        this.keyRepository = keyRepository;
        this.usageRepository = usageRepository;
        this.userRepository = userRepository;
        this.auditService = auditService;
    }

    /* ============================ 应用 ============================ */

    @Transactional(readOnly = true)
    public List<DeveloperDtos.AppView> listApps(String scope) {
        List<DevAppEntity> rows = "all".equalsIgnoreCase(scope) && isAdmin()
                ? appRepository.findAll()
                : appRepository.findByOwnerOrderByUpdatedAtDesc(ActorContext.get());
        return rows.stream().map(this::toAppView).toList();
    }

    @Transactional
    public DeveloperDtos.AppView createApp(DeveloperDtos.AppRequest request) {
        DevAppEntity entity = new DevAppEntity();
        entity.setId(Ids.next("app"));
        entity.setName(request.name().trim());
        entity.setDescription(request.description() == null ? "" : request.description().trim());
        entity.setOwner(ActorContext.get());
        entity.setEnvironment(normalizeEnvironment(request.environment()));
        entity.setEndpoint(normalizeEndpoint(request.endpoint()));
        entity.setStatus("开发中");
        entity.setTrialCalls(request.trialCalls() == null ? 0 : Math.max(0, request.trialCalls()));
        entity.setTrialTokens(request.trialTokens() == null ? 0 : Math.max(0, request.trialTokens()));
        entity.setTenantId("t-1");
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        appRepository.save(entity);
        auditService.success("创建开发者应用", entity.getName(), "开发者应用", entity.getEnvironment());
        return toAppView(entity);
    }

    /** 更新应用：局部更新（空值字段不修改），status 走状态流转白名单校验 */
    @Transactional
    public DeveloperDtos.AppView updateApp(String id, DeveloperDtos.AppUpdateRequest request) {
        DevAppEntity entity = requireOwnedApp(id);
        if (request.name() != null && !request.name().isBlank()) {
            entity.setName(request.name().trim());
        }
        if (request.description() != null) {
            entity.setDescription(request.description().trim());
        }
        if (request.endpoint() != null) {
            entity.setEndpoint(normalizeEndpoint(request.endpoint()));
        }
        if (request.environment() != null) {
            entity.setEnvironment(normalizeEnvironment(request.environment()));
        }
        if (request.callQuota() != null) {
            entity.setCallQuota(Math.max(0, request.callQuota()));
        }
        if (request.trialCalls() != null) {
            entity.setTrialCalls(Math.max(0, request.trialCalls()));
        }
        if (request.trialTokens() != null) {
            entity.setTrialTokens(Math.max(0, request.trialTokens()));
        }
        if (request.status() != null && !request.status().isBlank()) {
            applyStatusTransition(entity, request.status().trim());
        }
        entity.setUpdatedAt(LocalDateTime.now());
        appRepository.save(entity);
        auditService.success("更新开发者应用", entity.getName(), "开发者应用", entity.getStatus());
        return toAppView(entity);
    }

    /**
     * 状态流转校验：仅允许 开发中→已上线、已上线→已停用、已停用→已上线；
     * 改成相同状态视为无变更，其余非法跳转一律拒绝。
     */
    private void applyStatusTransition(DevAppEntity entity, String to) {
        if (!"开发中".equals(to) && !"已上线".equals(to) && !"已停用".equals(to)) {
            throw BizException.badRequest("应用状态取值不合法：" + to);
        }
        String from = entity.getStatus();
        if (from.equals(to)) {
            return;
        }
        boolean allowed = ("开发中".equals(from) && "已上线".equals(to))
                || ("已上线".equals(from) && "已停用".equals(to))
                || ("已停用".equals(from) && "已上线".equals(to));
        if (!allowed) {
            throw BizException.conflict("不允许从「" + from + "」流转到「" + to + "」");
        }
        entity.setStatus(to);
    }

    @Transactional
    public void deleteApp(String id) {
        DevAppEntity entity = requireOwnedApp(id);
        keyRepository.deleteByAppId(id);
        usageRepository.deleteByAppId(id);
        appRepository.delete(entity);
        auditService.success("删除开发者应用", entity.getName(), "开发者应用", id);
    }

    /* ============================ 密钥 ============================ */

    @Transactional(readOnly = true)
    public List<DeveloperDtos.KeyView> listKeys(String appId) {
        requireOwnedApp(appId);
        return keyRepository.findByAppIdOrderByCreatedAtDesc(appId).stream().map(this::toKeyView).toList();
    }

    /** 创建 AppKey：明文只返回一次，服务端仅保存 SHA-256 */
    @Transactional
    public DeveloperDtos.KeyCreated createKey(String appId, DeveloperDtos.KeyRequest request) {
        DevAppEntity app = requireOwnedApp(appId);
        byte[] seed = new byte[24];
        random.nextBytes(seed);
        String prefix = "osk_" + HexFormat.of().formatHex(seed).substring(0, 8);
        String secret = Base64.getUrlEncoder().withoutPadding().encodeToString(seed);
        AppKeyEntity entity = new AppKeyEntity();
        entity.setId(Ids.next("key"));
        entity.setAppId(appId);
        entity.setName(request != null && request.name() != null && !request.name().isBlank()
                ? request.name().trim() : "默认密钥");
        entity.setPrefix(prefix);
        entity.setSecretHash(sha256(secret));
        entity.setEnvironment(app.getEnvironment());
        entity.setStatus("启用");
        entity.setCallQuota(request == null || request.callQuota() == null
                ? 0 : Math.max(0, request.callQuota()));
        entity.setCreatedAt(LocalDateTime.now());
        keyRepository.save(entity);
        auditService.success("创建 AppKey", app.getName(), "开发者应用", prefix);
        return new DeveloperDtos.KeyCreated(toKeyView(entity), prefix + "." + secret);
    }

    @Transactional
    public void revokeKey(String appId, String keyId) {
        DevAppEntity app = requireOwnedApp(appId);
        AppKeyEntity key = keyRepository.findById(keyId)
                .filter(item -> appId.equals(item.getAppId()))
                .orElseThrow(() -> BizException.notFound("密钥不存在：" + keyId));
        key.setStatus("已吊销");
        keyRepository.save(key);
        auditService.success("吊销 AppKey", app.getName(), "开发者应用", key.getPrefix());
    }

    /** 校验 AppKey：供网关或外部调用方使用，返回应用与密钥 */
    @Transactional
    public DeveloperDtos.VerifiedApp verify(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            throw new BizException(401, "缺少 AppKey");
        }
        int dot = rawKey.indexOf('.');
        if (dot <= 0 || dot >= rawKey.length() - 1) {
            throw new BizException(401, "AppKey 格式不正确");
        }
        String prefix = rawKey.substring(0, dot);
        String secret = rawKey.substring(dot + 1);
        AppKeyEntity key = keyRepository.findByPrefix(prefix)
                .orElseThrow(() -> new BizException(401, "AppKey 无效"));
        if (!"启用".equals(key.getStatus())) {
            throw new BizException(401, "AppKey 已吊销");
        }
        if (!MessageDigest.isEqual(sha256(secret).getBytes(StandardCharsets.UTF_8),
                key.getSecretHash().getBytes(StandardCharsets.UTF_8))) {
            throw new BizException(401, "AppKey 无效");
        }
        if (key.getCallQuota() > 0 && key.getCalls() >= key.getCallQuota()) {
            throw new BizException(429, "AppKey 调用配额已用尽");
        }
        DevAppEntity app = appRepository.findById(key.getAppId())
                .orElseThrow(() -> new BizException(401, "应用不存在或已删除"));
        if (!"启用".equals(key.getStatus()) || "已停用".equals(app.getStatus())) {
            throw new BizException(403, "应用已停用");
        }
        key.setCalls(key.getCalls() + 1);
        key.setLastUsedAt(LocalDateTime.now());
        keyRepository.save(key);
        return new DeveloperDtos.VerifiedApp(app, key);
    }

    /** 记录一次外部调用：累加应用与月度账期用量 */
    @Transactional
    public void recordUsage(String appId, String keyId, long tokens) {
        appRepository.findById(appId).ifPresent(app -> {
            app.setCalls(app.getCalls() + 1);
            app.setUpdatedAt(LocalDateTime.now());
            appRepository.save(app);
        });
        String period = LocalDate.now().format(PERIOD_FMT);
        DevUsageEntity usage = usageRepository.findByAppIdAndKeyIdAndPeriod(appId, keyId, period)
                .orElseGet(() -> {
                    DevUsageEntity entity = new DevUsageEntity();
                    entity.setId(Ids.next("usage"));
                    entity.setAppId(appId);
                    entity.setKeyId(keyId);
                    entity.setPeriod(period);
                    return entity;
                });
        usage.setCalls(usage.getCalls() + 1);
        usage.setTokens(usage.getTokens() + Math.max(0, tokens));
        usage.setUpdatedAt(LocalDateTime.now());
        usageRepository.save(usage);
    }

    /**
     * 渠道调用计量（T-M11-03）：复用月度账期表，keyId 用 {@code channel:<渠道 ID>}，
     * 与 AppKey 调用、调度计量共用同一张表，账单直接按应用汇总即可看到渠道用量。
     */
    @Transactional
    public void recordChannelUsage(String appId, String channelKeyId, long tokens) {
        recordUsage(appId, channelKeyId, tokens);
    }

    /**
     * 调度执行计量（T-M7-10）：定时调度既不是 AppKey 调用也没有密钥，
     * 直接写入同一个月度账期表（appId = dispatch-center，keyId = 租户 ID），
     * 与外部调用共用同一张 DevUsageEntity，不新建并发表。
     *
     * <p>按 appId + keyId + period 唯一命中，重复触发是同一条账期记录累加，
     * 不会产生重复计量行；超额时返回 false 由调用方拦截。</p>
     *
     * @return true 表示已计量；false 表示租户当月调度次数已超配额
     */
    @Transactional
    public boolean recordScheduleUsage(String tenantId, long dayQuota) {
        String period = LocalDate.now().format(PERIOD_FMT);
        DevUsageEntity usage = usageRepository
                .findByAppIdAndKeyIdAndPeriod(SCHEDULE_APP_ID, tenantId, period)
                .orElseGet(() -> {
                    DevUsageEntity entity = new DevUsageEntity();
                    entity.setId(Ids.next("usage"));
                    entity.setAppId(SCHEDULE_APP_ID);
                    entity.setKeyId(tenantId);
                    entity.setPeriod(period);
                    return entity;
                });
        if (dayQuota > 0 && usage.getCalls() >= dayQuota) {
            return false;
        }
        usage.setCalls(usage.getCalls() + 1);
        usage.setUpdatedAt(LocalDateTime.now());
        usageRepository.save(usage);
        return true;
    }

    /**
     * 把登录账号解析为用户 ID，用于成本归因。
     *
     * <p>{@code ActorContext} 里存的是登录账号（展示用姓名亦可），而归因维度
     * 需要稳定的用户主键；解析不到时原样返回，保证「名字不同但同一人」不会丢账。</p>
     */
    public String userIdOf(String actor) {
        if (actor == null || actor.isBlank()) {
            return null;
        }
        return userRepository.findByAccount(actor)
                .or(() -> userRepository.findFirstByName(actor))
                .map(UserEntity::getId)
                .orElse(actor);
    }

    /**
     * Token 成本归因（T-M10-04）。
     *
     * <p><b>不重复计量</b>：一次执行产生的 Token 在「任务」维度只记一行，
     * 其余维度（租户 / 用户 / 智能体）是对同一批 Token 的分摊视图，用独立的
     * {@code dimension} 区分账期行；对账口径 = 所有维度 tokens 之和 / 维度数，
     * 而不是把四行加起来当总量。具体规则：调用方只传本次真实消耗，
     * 每个维度各累加一次，因此「单个维度的合计」就等于真实消耗。</p>
     *
     * <p>归因失败只记日志：成本统计不能影响业务结果。</p>
     *
     * <p>用户维度按 {@code os_user.id} 归集，因此入参需要的是用户 ID；调用方拿到的是
     * 用户名（{@code ActorContext} 携带的登录账号）时用 {@link #userIdOf(String)} 转换。</p>
     *
     * @param taskId  任务 ID，可为空
     * @param agentId 智能体 ID，可为空
     * @param userId  用户 ID，可为空
     * @param tenantId 租户 ID，可为空
     * @param promptTokens     输入 tokens
     * @param completionTokens 输出 tokens
     */
    @Transactional
    public void attributeTokens(String taskId, String agentId, String userId, String tenantId,
                                long promptTokens, long completionTokens) {
        long total = Math.max(0, promptTokens) + Math.max(0, completionTokens);
        if (total <= 0) {
            return;
        }
        String period = LocalDate.now().format(PERIOD_FMT);
        addAttribution(DIMENSION_TASK, taskId, agentId, userId, period, 1, total);
        addAttribution(DIMENSION_AGENT, agentId, agentId, userId, period, 1, total);
        addAttribution(DIMENSION_USER, userId, agentId, userId, period, 1, total);
        addAttribution(DIMENSION_TENANT, tenantId, agentId, userId, period, 1, total);
    }

    /** 累加一条归因账期行：同 dimension + id + 账期命中原行，不新建并发表 */
    private void addAttribution(String dimension, String dimensionId, String agentId, String userId,
                                String period, long calls, long tokens) {
        if (dimension == null || dimensionId == null || dimensionId.isBlank()) {
            return;
        }
        try {
            String appId = ATTRIBUTION_APP_ID;
            String keyId = dimension + ":" + dimensionId;
            DevUsageEntity usage = usageRepository
                    .findByAppIdAndKeyIdAndPeriodAndDimension(appId, keyId, period, dimension)
                    .orElseGet(() -> {
                        DevUsageEntity entity = new DevUsageEntity();
                        entity.setId(Ids.next("usage"));
                        entity.setAppId(appId);
                        entity.setKeyId(keyId);
                        entity.setPeriod(period);
                        entity.setDimension(dimension);
                        entity.setDimensionId(dimensionId);
                        return entity;
                    });
            usage.setCalls(usage.getCalls() + calls);
            usage.setTokens(usage.getTokens() + tokens);
            if (usage.getAgentId() == null) {
                usage.setAgentId(agentId);
            }
            if (usage.getUserId() == null) {
                usage.setUserId(userId);
            }
            usage.setUpdatedAt(LocalDateTime.now());
            usageRepository.save(usage);
        } catch (Exception e) {
            log.warn("成本归因写入失败（不影响业务）：dimension={} id={} 原因：{}",
                    dimension, dimensionId, e.getMessage());
        }
    }

    /** 归因维度：任务 */
    public static final String DIMENSION_TASK = "task";
    /** 归因维度：智能体 */
    public static final String DIMENSION_AGENT = "agent";
    /** 归因维度：用户 */
    public static final String DIMENSION_USER = "user";
    /** 归因维度：租户 */
    public static final String DIMENSION_TENANT = "tenant";
    /** 成本归因专用 appId，与开发者应用、调度中心隔离 */
    public static final String ATTRIBUTION_APP_ID = "cost-attribution";

    /** 调度中心计量专用 appId，与开发者应用列表隔离 */
    public static final String SCHEDULE_APP_ID = "dispatch-center";

    /** 读取租户当月调度执行次数（供配额拦截与对账） */
    @Transactional(readOnly = true)
    public long scheduleCalls(String tenantId) {
        String period = LocalDate.now().format(PERIOD_FMT);
        return usageRepository.findByAppIdAndKeyIdAndPeriod(SCHEDULE_APP_ID, tenantId, period)
                .map(DevUsageEntity::getCalls).orElse(0L);
    }

    /* ============================ 安全扫描 ============================ */

    /** 应用体检：端点协议、密钥、环境与配额，输出评分与整改建议 */
    @Transactional(readOnly = true)
    public DeveloperDtos.ScanResult scan(String appId) {
        DevAppEntity app = requireOwnedApp(appId);
        List<DeveloperDtos.ScanFinding> findings = new ArrayList<>();
        int score = 100;
        if (app.getEndpoint() == null || app.getEndpoint().isBlank()) {
            score -= 20;
            findings.add(new DeveloperDtos.ScanFinding("中", "未配置回调端点", "补齐 HTTPS 端点后再上架"));
        } else if (!app.getEndpoint().startsWith("https://")) {
            score -= 25;
            findings.add(new DeveloperDtos.ScanFinding("高", "回调端点未使用 HTTPS", "生产应用必须启用 TLS"));
        }
        if (app.getEndpoint() != null && (app.getEndpoint().contains("localhost")
                || app.getEndpoint().contains("127.0.0.1"))) {
            score -= 15;
            findings.add(new DeveloperDtos.ScanFinding("中", "端点指向本机地址", "仅沙箱允许，生产需改为公网域名"));
        }
        List<AppKeyEntity> keys = keyRepository.findByAppIdOrderByCreatedAtDesc(appId);
        long active = keys.stream().filter(key -> "启用".equals(key.getStatus())).count();
        if (active == 0) {
            score -= 20;
            findings.add(new DeveloperDtos.ScanFinding("高", "没有可用的 AppKey", "创建密钥后再接入"));
        }
        if (keys.stream().anyMatch(key -> key.getCallQuota() == 0)) {
            score -= 5;
            findings.add(new DeveloperDtos.ScanFinding("低", "存在未设置调用配额的密钥", "建议设置配额防止超额调用"));
        }
        if ("生产".equals(app.getEnvironment()) && active == 0) {
            score -= 10;
            findings.add(new DeveloperDtos.ScanFinding("中", "生产环境缺少密钥", "沙箱验证通过后再切换生产"));
        }
        return new DeveloperDtos.ScanResult(Math.max(0, score), findings,
                LocalDateTime.now().format(TIME_FMT));
    }

    /* ============================ 计量与账单 ============================ */

    @Transactional(readOnly = true)
    public DeveloperDtos.BillingView billing(String appId, String period) {
        DevAppEntity app = requireOwnedApp(appId);
        String target = period == null || period.isBlank()
                ? LocalDate.now().format(PERIOD_FMT) : period.trim();
        List<DevUsageEntity> rows = usageRepository.findByAppIdOrderByPeriodDesc(appId).stream()
                .filter(row -> target.equals(row.getPeriod())).toList();
        long calls = rows.stream().mapToLong(DevUsageEntity::getCalls).sum();
        long tokens = rows.stream().mapToLong(DevUsageEntity::getTokens).sum();
        double amount = Math.round((calls * callUnitPrice + tokens * tokenUnitPrice) * 100) / 100.0;
        double share = Math.round(amount * revenueShareRate * 100) / 100.0;
        long quota = keyRepository.findByAppIdOrderByCreatedAtDesc(appId).stream()
                .mapToLong(AppKeyEntity::getCallQuota).sum();
        return new DeveloperDtos.BillingView(appId, app.getName(), target, calls, tokens,
                callUnitPrice, tokenUnitPrice, amount, revenueShareRate, share, quota);
    }

    /* ============================ 内部工具 ============================ */

    private DevAppEntity requireOwnedApp(String id) {
        DevAppEntity entity = appRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("应用不存在：" + id));
        if (!entity.getOwner().equals(ActorContext.get()) && !isAdmin()) {
            throw new BizException(403, "只能操作自己创建的应用");
        }
        return entity;
    }

    private boolean isAdmin() {
        return userRepository.findFirstByName(ActorContext.get())
                .map(UserEntity::getRole).map("admin"::equals).orElse(false);
    }

    /** 供渠道等扩展模块复用「只能操作自己的应用」判定 */
    public void assertOwnedApp(String appId) {
        requireOwnedApp(appId);
    }

    /** 供渠道等扩展模块复用管理员判定 */
    public boolean isAdminUser() {
        return isAdmin();
    }


    private String normalizeEnvironment(String value) {
        return "生产".equals(value) ? "生产" : "沙箱";
    }

    private String normalizeEndpoint(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        String endpoint = value.trim();
        if (!endpoint.startsWith("http://") && !endpoint.startsWith("https://")) {
            throw BizException.badRequest("回调端点必须以 http:// 或 https:// 开头");
        }
        return endpoint;
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("密钥摘要失败", e);
        }
    }

    private DeveloperDtos.AppView toAppView(DevAppEntity entity) {
        int keys = keyRepository.findByAppIdOrderByCreatedAtDesc(entity.getId()).size();
        return new DeveloperDtos.AppView(entity.getId(), entity.getName(), entity.getDescription(),
                entity.getOwner(), entity.getEnvironment(), entity.getEndpoint(), entity.getStatus(),
                entity.getCalls(), keys,
                entity.getCreatedAt() == null ? "" : entity.getCreatedAt().format(TIME_FMT),
                entity.getUpdatedAt() == null ? "" : entity.getUpdatedAt().format(TIME_FMT),
                entity.getTrialCalls(), entity.getTrialTokens());
    }

    private DeveloperDtos.KeyView toKeyView(AppKeyEntity entity) {
        return new DeveloperDtos.KeyView(entity.getId(), entity.getAppId(), entity.getName(),
                entity.getPrefix(), entity.getEnvironment(), entity.getStatus(), entity.getCallQuota(),
                entity.getCalls(),
                entity.getCreatedAt() == null ? "" : entity.getCreatedAt().format(TIME_FMT),
                entity.getLastUsedAt() == null ? "" : entity.getLastUsedAt().format(TIME_FMT));
    }
}

package com.omnisynth.governance;

import com.omnisynth.audit.AuditEntity;
import com.omnisynth.audit.AuditRepository;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.common.SecretResolver;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.mcp.McpServiceEntity;
import com.omnisynth.mcp.McpServiceRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 治理中心服务：审计检索、敏感词管控、数据分级策略、风险事件与密钥台账。
 *
 * <p>治理动作本身也会写入审计，形成「治理的治理」闭环。
 * 密钥只展示引用与配置状态，绝不返回明文。</p>
 */
@Service
public class GovernanceService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final AuditService auditService;
    private final AuditRepository auditRepository;
    private final SensitiveWordRepository sensitiveWordRepository;
    private final DataPolicyRepository dataPolicyRepository;
    private final RiskEventRepository riskEventRepository;
    private final McpServiceRepository mcpServiceRepository;
    private final SecretResolver secretResolver;
    private final OmniProperties properties;

    public GovernanceService(AuditService auditService, AuditRepository auditRepository,
                             SensitiveWordRepository sensitiveWordRepository,
                             DataPolicyRepository dataPolicyRepository,
                             RiskEventRepository riskEventRepository,
                             McpServiceRepository mcpServiceRepository,
                             SecretResolver secretResolver, OmniProperties properties) {
        this.auditService = auditService;
        this.auditRepository = auditRepository;
        this.sensitiveWordRepository = sensitiveWordRepository;
        this.dataPolicyRepository = dataPolicyRepository;
        this.riskEventRepository = riskEventRepository;
        this.mcpServiceRepository = mcpServiceRepository;
        this.secretResolver = secretResolver;
        this.properties = properties;
    }

    /* ============================================================
     * 审计
     * ============================================================ */

    @Transactional(readOnly = true)
    public List<GovernanceDtos.AuditView> listAudits(int limit, String actor, String action,
                                                     String result, String keyword) {
        int safeLimit = Math.max(1, Math.min(limit <= 0 ? 200 : limit, 1000));
        String kw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        return auditRepository.findAllByOrderByTimeDesc().stream()
                .filter(a -> actor == null || actor.isBlank() || actor.equals(a.getActor()))
                .filter(a -> action == null || action.isBlank() || a.getAction().contains(action))
                .filter(a -> result == null || result.isBlank() || result.equals(a.getResult()))
                .filter(a -> kw.isEmpty()
                        || contains(a.getAction(), kw)
                        || contains(a.getResource(), kw)
                        || contains(a.getDetail(), kw))
                .limit(safeLimit)
                .map(this::toAuditView)
                .toList();
    }

    /* ============================================================
     * 敏感词
     * ============================================================ */

    @Transactional(readOnly = true)
    public List<GovernanceDtos.SensitiveWordView> listSensitiveWords() {
        return sensitiveWordRepository.findAllByOrderByCreatedAtDesc().stream()
                .map(this::toWordView).toList();
    }

    @Transactional
    public GovernanceDtos.SensitiveWordView createSensitiveWord(GovernanceDtos.SensitiveWordRequest request) {
        String word = request.word().trim();
        if (sensitiveWordRepository.existsByWord(word)) {
            throw BizException.conflict("敏感词已存在：" + word);
        }
        SensitiveWordEntity entity = new SensitiveWordEntity();
        entity.setId(Ids.next("sw"));
        entity.setWord(word);
        entity.setCategory(defaultIfBlank(request.category(), "自定义"));
        entity.setLevel(defaultIfBlank(request.level(), "中"));
        entity.setAction(defaultIfBlank(request.action(), "告警"));
        entity.setReplacement(defaultIfBlank(request.replacement(), "***"));
        entity.setStatus(defaultIfBlank(request.status(), "启用"));
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        sensitiveWordRepository.save(entity);
        auditService.success("新增敏感词", word, "治理", entity.getAction() + " · " + entity.getLevel());
        return toWordView(entity);
    }

    @Transactional
    public GovernanceDtos.SensitiveWordView updateSensitiveWord(String id,
                                                               GovernanceDtos.SensitiveWordRequest request) {
        SensitiveWordEntity entity = requireWord(id);
        String word = request.word().trim();
        if (!entity.getWord().equals(word) && sensitiveWordRepository.existsByWord(word)) {
            throw BizException.conflict("敏感词已存在：" + word);
        }
        entity.setWord(word);
        entity.setCategory(defaultIfBlank(request.category(), entity.getCategory()));
        entity.setLevel(defaultIfBlank(request.level(), entity.getLevel()));
        entity.setAction(defaultIfBlank(request.action(), entity.getAction()));
        entity.setReplacement(defaultIfBlank(request.replacement(), entity.getReplacement()));
        entity.setStatus(defaultIfBlank(request.status(), entity.getStatus()));
        entity.setUpdatedAt(LocalDateTime.now());
        sensitiveWordRepository.save(entity);
        auditService.success("更新敏感词", word, "治理", entity.getAction());
        return toWordView(entity);
    }

    @Transactional
    public void deleteSensitiveWord(String id) {
        SensitiveWordEntity entity = requireWord(id);
        sensitiveWordRepository.delete(entity);
        auditService.success("删除敏感词", entity.getWord(), "治理", "删除词条");
    }

    /**
     * 文本合规检查。
     *
     * <p>返回命中明细与脱敏文本；命中「高」风险词时自动生成风险事件，供安全人员处置。</p>
     */
    @Transactional
    public GovernanceDtos.CheckResult checkText(String text) {
        String content = text == null ? "" : text;
        String lower = content.toLowerCase(Locale.ROOT);
        String sanitized = content;
        List<GovernanceDtos.Hit> hits = new ArrayList<>();
        boolean highRisk = false;
        for (SensitiveWordEntity word : sensitiveWordRepository.findAll()) {
            if (!"启用".equals(word.getStatus())) {
                continue;
            }
            String key = word.getWord().toLowerCase(Locale.ROOT);
            int count = countOccurrences(lower, key);
            if (count <= 0) {
                continue;
            }
            hits.add(new GovernanceDtos.Hit(word.getWord(), word.getLevel(), word.getAction(),
                    word.getReplacement(), count));
            if ("脱敏".equals(word.getAction())) {
                sanitized = sanitized.replaceAll("(?i)" + java.util.regex.Pattern.quote(word.getWord()),
                        word.getReplacement() == null ? "***" : word.getReplacement());
            }
            if ("高".equals(word.getLevel())) {
                highRisk = true;
            }
        }
        if (highRisk) {
            RiskEventEntity risk = new RiskEventEntity();
            risk.setId(Ids.next("risk"));
            risk.setTitle("内容命中高风险敏感词");
            risk.setLevel("高");
            risk.setType("敏感内容");
            risk.setTarget("内容检查");
            risk.setDetail("命中词：" + hits.stream().map(GovernanceDtos.Hit::word).toList());
            risk.setReporter(ActorContext.get());
            risk.setCreatedAt(LocalDateTime.now());
            riskEventRepository.save(risk);
        }
        return new GovernanceDtos.CheckResult(!hits.isEmpty(), hits, sanitized);
    }

    /* ============================================================
     * 数据分级策略
     * ============================================================ */

    @Transactional(readOnly = true)
    public List<GovernanceDtos.PolicyView> listPolicies() {
        return dataPolicyRepository.findAllByOrderByLevelAscCreatedAtDesc().stream()
                .map(this::toPolicyView).toList();
    }

    @Transactional
    public GovernanceDtos.PolicyView createPolicy(GovernanceDtos.PolicyRequest request) {
        DataPolicyEntity entity = new DataPolicyEntity();
        entity.setId(Ids.next("policy"));
        applyPolicy(entity, request);
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        dataPolicyRepository.save(entity);
        auditService.success("新增数据分级策略", entity.getName(), "治理", entity.getLevel());
        return toPolicyView(entity);
    }

    @Transactional
    public GovernanceDtos.PolicyView updatePolicy(String id, GovernanceDtos.PolicyRequest request) {
        DataPolicyEntity entity = dataPolicyRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("策略不存在：" + id));
        applyPolicy(entity, request);
        entity.setUpdatedAt(LocalDateTime.now());
        dataPolicyRepository.save(entity);
        auditService.success("更新数据分级策略", entity.getName(), "治理", entity.getLevel());
        return toPolicyView(entity);
    }

    /* ============================================================
     * 风险事件
     * ============================================================ */

    @Transactional(readOnly = true)
    public List<GovernanceDtos.RiskView> listRisks(String status) {
        return riskEventRepository.findAllByOrderByCreatedAtDesc().stream()
                .filter(r -> status == null || status.isBlank() || status.equals(r.getStatus()))
                .map(this::toRiskView).toList();
    }

    @Transactional
    public GovernanceDtos.RiskView createRisk(GovernanceDtos.RiskRequest request) {
        RiskEventEntity entity = new RiskEventEntity();
        entity.setId(Ids.next("risk"));
        entity.setTitle(request.title().trim());
        entity.setLevel(defaultIfBlank(request.level(), "中"));
        entity.setType(defaultIfBlank(request.type(), "其他"));
        entity.setTarget(request.target());
        entity.setDetail(request.detail());
        entity.setReporter(ActorContext.get());
        entity.setCreatedAt(LocalDateTime.now());
        riskEventRepository.save(entity);
        auditService.success("登记风险事件", entity.getTitle(), "治理", entity.getLevel());
        return toRiskView(entity);
    }

    @Transactional
    public GovernanceDtos.RiskView resolveRisk(String id, String resolution) {
        RiskEventEntity entity = riskEventRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("风险事件不存在：" + id));
        entity.setStatus("已关闭");
        entity.setResolution(resolution);
        entity.setHandler(ActorContext.get());
        entity.setHandledAt(LocalDateTime.now());
        riskEventRepository.save(entity);
        auditService.success("关闭风险事件", entity.getTitle(), "治理", resolution);
        return toRiskView(entity);
    }

    /* ============================================================
     * 密钥台账与总览
     * ============================================================ */

    @Transactional(readOnly = true)
    public List<GovernanceDtos.SecretView> listSecrets() {
        List<GovernanceDtos.SecretView> result = new ArrayList<>();
        String llmRef = properties.getLlm().getApiKeyRef();
        result.add(new GovernanceDtos.SecretView("大模型网关密钥", llmRef,
                providerOf(llmRef), isConfigured(llmRef)));
        for (McpServiceEntity service : mcpServiceRepository.findAllByOrderByUpdatedAtDesc()) {
            String ref = service.getSecretRef();
            result.add(new GovernanceDtos.SecretView("MCP · " + service.getName(), ref,
                    providerOf(ref), isConfigured(ref)));
        }
        return result;
    }

    @Transactional(readOnly = true)
    public GovernanceDtos.StatsView stats() {
        List<GovernanceDtos.SecretView> secrets = listSecrets();
        long configured = secrets.stream().filter(GovernanceDtos.SecretView::configured).count();
        long openRisks = riskEventRepository.findAll().stream()
                .filter(r -> !"已关闭".equals(r.getStatus())).count();
        return new GovernanceDtos.StatsView(
                auditRepository.count(),
                sensitiveWordRepository.count(),
                openRisks,
                dataPolicyRepository.count(),
                secrets.size(),
                configured);
    }

    /* ============================================================
     * 内部工具
     * ============================================================ */

    private SensitiveWordEntity requireWord(String id) {
        return sensitiveWordRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("敏感词不存在：" + id));
    }

    private void applyPolicy(DataPolicyEntity entity, GovernanceDtos.PolicyRequest request) {
        entity.setName(request.name().trim());
        entity.setLevel(defaultIfBlank(request.level(), "内部"));
        entity.setScope(defaultIfBlank(request.scope(), "知识库"));
        entity.setRule(request.rule());
        entity.setEnabled(request.enabled() == null || request.enabled());
    }

    private GovernanceDtos.AuditView toAuditView(AuditEntity entity) {
        return new GovernanceDtos.AuditView(entity.getId(),
                entity.getTime() == null ? "" : entity.getTime().format(TIME_FMT),
                entity.getActor(), entity.getAction(), entity.getResource(), entity.getResourceType(),
                entity.getResult(), entity.getIp(), entity.getDetail());
    }

    private GovernanceDtos.SensitiveWordView toWordView(SensitiveWordEntity entity) {
        return new GovernanceDtos.SensitiveWordView(entity.getId(), entity.getWord(), entity.getCategory(),
                entity.getLevel(), entity.getAction(), entity.getReplacement(), entity.getStatus(),
                entity.getCreatedAt() == null ? "" : entity.getCreatedAt().format(TIME_FMT));
    }

    private GovernanceDtos.PolicyView toPolicyView(DataPolicyEntity entity) {
        return new GovernanceDtos.PolicyView(entity.getId(), entity.getName(), entity.getLevel(),
                entity.getScope(), entity.getRule(), entity.isEnabled(),
                entity.getCreatedAt() == null ? "" : entity.getCreatedAt().format(TIME_FMT));
    }

    private GovernanceDtos.RiskView toRiskView(RiskEventEntity entity) {
        return new GovernanceDtos.RiskView(entity.getId(), entity.getTitle(), entity.getLevel(),
                entity.getType(), entity.getTarget(), entity.getDetail(), entity.getStatus(),
                entity.getReporter(), entity.getHandler(), entity.getResolution(),
                entity.getCreatedAt() == null ? "" : entity.getCreatedAt().format(TIME_FMT),
                entity.getHandledAt() == null ? "" : entity.getHandledAt().format(TIME_FMT));
    }

    private int countOccurrences(String text, String keyword) {
        if (keyword.isEmpty()) {
            return 0;
        }
        int count = 0;
        int index = 0;
        while ((index = text.indexOf(keyword, index)) >= 0) {
            count++;
            index += keyword.length();
        }
        return count;
    }

    private String providerOf(String ref) {
        if (ref == null || ref.isBlank()) {
            return "未配置";
        }
        int idx = ref.indexOf(':');
        return idx > 0 ? ref.substring(0, idx) : "unknown";
    }

    private boolean isConfigured(String ref) {
        return ref != null && !ref.isBlank() && !secretResolver.resolve(ref).isBlank();
    }

    private boolean contains(String text, String keyword) {
        return text != null && text.toLowerCase(Locale.ROOT).contains(keyword);
    }

    private String defaultIfBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }
}

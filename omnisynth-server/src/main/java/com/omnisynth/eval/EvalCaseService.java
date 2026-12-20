package com.omnisynth.eval;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.common.TenantScope;
import com.omnisynth.eval.entity.EvalCaseEntity;
import com.omnisynth.eval.entity.EvalCaseRepository;
import com.omnisynth.mcp.McpBuilderDtos;
import com.omnisynth.mcp.McpBuilderService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * 评测用例服务（T-M9-02 / T-M9-03）。
 *
 * <p>用例来源不另造入口：MCP Builder 已能按工具定义生成评估集
 * （{@code McpBuilderArtifacts.evaluation}），本服务直接把它导入为评测用例，
 * 并保留 sourceType=mcp + sourceId=项目 ID，导入幂等（同项目同题面只导一次）。</p>
 *
 * <p>评分标准四档：精确（全等）/ 包含（期望片段出现在实际输出）/ 正则（期望文本当作正则）/
 * LLM（交由评委模型判定）。前三种是规则评分，无需模型即可跑；LLM 档在没有可用模型时
 * 由 {@link EvalRunner} 降级为包含匹配并标注 degraded。</p>
 */
@Service
public class EvalCaseService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /** MCP 评估集里未填写的期望输出占位，导入时应识别为「待补充」而非有效期望 */
    static final String PLACEHOLDER_ANSWER = "TODO_VERIFY";
    static final Set<String> SCORINGS = Set.of("精确", "包含", "正则", "LLM");
    static final String STATUS_ENABLED = "启用";
    static final String STATUS_DISABLED = "停用";

    private final EvalCaseRepository caseRepository;
    private final AgentRepository agentRepository;
    private final McpBuilderService mcpBuilderService;
    private final AuditService auditService;
    private final TenantScope tenantScope;
    private final ObjectMapper objectMapper;

    public EvalCaseService(EvalCaseRepository caseRepository,
                           AgentRepository agentRepository,
                           McpBuilderService mcpBuilderService,
                           AuditService auditService,
                           TenantScope tenantScope,
                           ObjectMapper objectMapper) {
        this.caseRepository = caseRepository;
        this.agentRepository = agentRepository;
        this.mcpBuilderService = mcpBuilderService;
        this.auditService = auditService;
        this.tenantScope = tenantScope;
        this.objectMapper = objectMapper;
    }

    /* ============================================================
     * 查询与维护
     * ============================================================ */

    @Transactional(readOnly = true)
    public List<EvalDtos.CaseView> cases(String agentId, String status, String keyword) {
        String kw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        List<EvalCaseEntity> rows;
        if (agentId != null && !agentId.isBlank()) {
            rows = caseRepository.findByAgentIdOrderByCreatedAtDesc(agentId);
        } else if (status != null && !status.isBlank()) {
            rows = caseRepository.findByStatusOrderByCreatedAtDesc(status);
        } else {
            rows = caseRepository.findAllByOrderByCreatedAtDesc();
        }
        return rows.stream()
                .filter(row -> tenantScope.canAccess(row.getTenantId()))
                .filter(row -> status == null || status.isBlank() || status.equals(row.getStatus()))
                .filter(row -> kw.isEmpty()
                        || contains(row.getName(), kw) || contains(row.getInputText(), kw))
                .map(this::toView)
                .toList();
    }

    @Transactional(readOnly = true)
    public EvalDtos.CaseView detail(String id) {
        return toView(require(id));
    }

    @Transactional
    public EvalDtos.CaseView create(EvalDtos.CaseRequest request) {
        String name = request.name().trim();
        String dedupKey = "manual:" + name + ":" + hash(request.inputText());
        if (caseRepository.existsByDedupKey(dedupKey)) {
            throw BizException.conflict("同名同输入的用例已存在：" + name);
        }
        EvalCaseEntity entity = new EvalCaseEntity();
        entity.setId(Ids.next("evalcase"));
        entity.setDedupKey(dedupKey);
        entity.setSourceType("manual");
        entity.setOwner(ActorContext.get());
        entity.setTenantId(tenantScope.currentTenantId());
        entity.setCreatedAt(LocalDateTime.now());
        apply(entity, request);
        caseRepository.save(entity);
        auditService.success("新建评测用例", entity.getName(), "评测", "评分标准 " + entity.getScoring());
        return toView(entity);
    }

    @Transactional
    public EvalDtos.CaseView update(String id, EvalDtos.CaseRequest request) {
        EvalCaseEntity entity = require(id);
        apply(entity, request);
        caseRepository.save(entity);
        auditService.success("更新评测用例", entity.getName(), "评测", "评分标准 " + entity.getScoring());
        return toView(entity);
    }

    @Transactional
    public void delete(String id) {
        EvalCaseEntity entity = require(id);
        caseRepository.delete(entity);
        // 历史结果保留：用例删除后仍可从 os_eval_result 的 caseName 快照复盘
        auditService.success("删除评测用例", entity.getName(), "评测", "历史结果保留用于追溯");
    }

    /* ============================================================
     * T-M9-02：MCP Builder 评估集导入
     * ============================================================ */

    /**
     * 从 MCP Builder 项目评估集导入用例。
     *
     * <p>幂等：去重键 = mcp:项目ID:题面摘要，重复导入只跳过不报错。
     * 评估集里 answer 为 {@code TODO_VERIFY_WITH_READONLY_CALL} 的条目视为「期望输出待补充」，
     * 仍会导入（题面本身有价值），但评分标准退化为「包含」并在返回中提示补充期望输出。</p>
     */
    @Transactional
    public EvalDtos.ImportResult importFromMcp(EvalDtos.ImportFromMcpRequest request) {
        McpBuilderDtos.EvaluationResult evaluation = mcpBuilderService.evaluation(request.projectId());
        String agentId = blankToNull(request.agentId());
        if (agentId != null && !agentRepository.existsById(agentId)) {
            throw BizException.notFound("智能体不存在：" + agentId);
        }
        int imported = 0;
        int skipped = 0;
        int placeholder = 0;
        for (McpBuilderDtos.EvaluationPair pair : evaluation.pairs()) {
            String question = pair.question() == null ? "" : pair.question().trim();
            if (question.isEmpty()) {
                skipped++;
                continue;
            }
            String dedupKey = "mcp:" + request.projectId() + ":" + hash(question);
            if (caseRepository.existsByDedupKey(dedupKey)) {
                skipped++;
                continue;
            }
            String answer = pair.answer() == null ? "" : pair.answer().trim();
            boolean pending = answer.isEmpty() || answer.contains(PLACEHOLDER_ANSWER);
            if (pending) {
                placeholder++;
            }
            EvalCaseEntity entity = new EvalCaseEntity();
            entity.setId(Ids.next("evalcase"));
            entity.setName(limit(question, 200));
            entity.setAgentId(agentId);
            entity.setCategory("MCP 工具验证");
            entity.setInputText(question);
            entity.setExpectText(pending ? null : answer);
            // 期望输出未填写时无法做精确断言，退化为「包含」并靠人工补充期望
            entity.setScoring(pending ? "包含" : "精确");
            entity.setWeight(1);
            entity.setDifficulty("中等");
            entity.setSourceType("mcp");
            entity.setSourceId(request.projectId());
            entity.setStatus(STATUS_ENABLED);
            entity.setDedupKey(dedupKey);
            entity.setOwner(ActorContext.get());
            entity.setTenantId(tenantScope.currentTenantId());
            entity.setCreatedAt(LocalDateTime.now());
            entity.setUpdatedAt(LocalDateTime.now());
            caseRepository.save(entity);
            imported++;
        }
        String notice = "从 MCP 项目「" + request.projectId() + "」导入 " + imported + " 条用例，跳过 "
                + skipped + " 条（已存在或题面为空）";
        if (placeholder > 0) {
            notice += "；其中 " + placeholder + " 条期望输出待补充（评估集占位），建议在用例详情里补全后再做精确断言";
        }
        auditService.success("导入 MCP 评估集", request.projectId(), "评测", notice);
        return new EvalDtos.ImportResult(imported, skipped, notice);
    }

    /* ============================================================
     * T-M9-03：导入导出
     * ============================================================ */

    /** 导出：JSON 数组，字段与 CaseView 对齐，可原样回读导入 */
    @Transactional(readOnly = true)
    public String export(List<String> caseIds) {
        List<EvalCaseEntity> rows = (caseIds == null || caseIds.isEmpty())
                ? caseRepository.findAllByOrderByCreatedAtDesc()
                : caseRepository.findAllById(caseIds);
        List<EvalDtos.CaseView> views = rows.stream().map(this::toView).toList();
        try {
            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(views);
        } catch (Exception e) {
            throw new BizException(500, "导出评测用例失败：" + e.getMessage());
        }
    }

    /**
     * 导入 JSON：接受 {@link EvalDtos.CaseView} 数组（导出的原样格式），
     * 也接受仅含 name/inputText/expectText/scoring 的最小数组。
     * 幂等：以 name + 输入摘要为去重键，重复条目跳过。
     */
    @Transactional
    public EvalDtos.ImportResult importJson(String json, String agentId) {
        if (json == null || json.isBlank()) {
            throw BizException.badRequest("导入内容不能为空");
        }
        List<EvalDtos.CaseView> items;
        try {
            items = objectMapper.readValue(json, new TypeReference<List<EvalDtos.CaseView>>() {
            });
        } catch (Exception e) {
            throw BizException.badRequest("导入内容不是合法的用例 JSON 数组：" + e.getMessage());
        }
        int imported = 0;
        int skipped = 0;
        for (EvalDtos.CaseView item : items) {
            String name = item.name() == null ? "" : item.name().trim();
            if (name.isEmpty()) {
                skipped++;
                continue;
            }
            String dedupKey = "manual:" + name + ":" + hash(item.inputText());
            if (caseRepository.existsByDedupKey(dedupKey)) {
                skipped++;
                continue;
            }
            EvalCaseEntity entity = new EvalCaseEntity();
            entity.setId(Ids.next("evalcase"));
            entity.setName(limit(name, 200));
            entity.setSuiteId(blankToNull(item.suiteId()));
            entity.setAgentId(blankToNull(agentId) == null ? blankToNull(item.agentId()) : agentId);
            entity.setCategory(item.category());
            entity.setInputText(item.inputText());
            entity.setExpectText(item.expectText());
            entity.setScoring(normalizeScoring(item.scoring()));
            entity.setWeight(item.weight() <= 0 ? 1 : item.weight());
            entity.setDifficulty(item.difficulty());
            entity.setSourceType("manual");
            entity.setStatus(STATUS_ENABLED);
            entity.setDedupKey(dedupKey);
            entity.setOwner(ActorContext.get());
            entity.setTenantId(tenantScope.currentTenantId());
            entity.setCreatedAt(LocalDateTime.now());
            entity.setUpdatedAt(LocalDateTime.now());
            caseRepository.save(entity);
            imported++;
        }
        String notice = "导入 " + imported + " 条用例，跳过 " + skipped + " 条（已存在或名称为空）";
        auditService.success("导入评测用例", "JSON", "评测", notice);
        return new EvalDtos.ImportResult(imported, skipped, notice);
    }

    /* ============================================================
     * 供 EvalRunner / RegressionGate 复用的内部查询
     * ============================================================ */

    /** 待评测用例：显式指定则按 ID，否则取该智能体的启用用例（通用用例也纳入） */
    @Transactional(readOnly = true)
    List<EvalCaseEntity> resolveCases(String agentId, List<String> caseIds) {
        if (caseIds != null && !caseIds.isEmpty()) {
            return caseRepository.findAllById(caseIds).stream()
                    .filter(row -> STATUS_ENABLED.equals(row.getStatus()))
                    .toList();
        }
        List<EvalCaseEntity> all = new ArrayList<>(caseRepository.findByStatus(STATUS_ENABLED));
        return all.stream()
                .filter(row -> row.getAgentId() == null || row.getAgentId().isBlank()
                        || row.getAgentId().equals(agentId))
                .toList();
    }

    EvalCaseEntity require(String id) {
        return caseRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("评测用例不存在：" + id));
    }

    // ---------------- 内部工具 ----------------

    private void apply(EvalCaseEntity entity, EvalDtos.CaseRequest request) {
        entity.setName(request.name().trim());
        entity.setSuiteId(blankToNull(request.suiteId()));
        entity.setAgentId(blankToNull(request.agentId()));
        entity.setCategory(request.category());
        entity.setInputText(request.inputText());
        entity.setExpectText(request.expectText());
        entity.setScoring(normalizeScoring(request.scoring()));
        entity.setWeight(request.weight() == null || request.weight() <= 0 ? 1 : request.weight());
        entity.setDifficulty(request.difficulty());
        entity.setStatus(request.status() == null || request.status().isBlank()
                ? STATUS_ENABLED : request.status());
        entity.setUpdatedAt(LocalDateTime.now());
    }

    private String normalizeScoring(String raw) {
        if (raw == null || raw.isBlank()) {
            return "包含";
        }
        String value = raw.trim();
        if (!SCORINGS.contains(value)) {
            throw BizException.badRequest("评分标准仅支持：精确 / 包含 / 正则 / LLM");
        }
        return value;
    }

    EvalDtos.CaseView toView(EvalCaseEntity entity) {
        String agentName = null;
        if (entity.getAgentId() != null && !entity.getAgentId().isBlank()) {
            Optional<AgentEntity> agent = agentRepository.findById(entity.getAgentId());
            agentName = agent.map(AgentEntity::getName).orElse(null);
        }
        return new EvalDtos.CaseView(entity.getId(), entity.getSuiteId(), entity.getName(),
                entity.getAgentId(), agentName, entity.getCategory(), entity.getInputText(),
                entity.getExpectText(), entity.getScoring(), entity.getWeight(), entity.getDifficulty(),
                entity.getSourceType(), entity.getSourceId(), entity.getStatus(), entity.getOwner(),
                entity.getCreatedAt() == null ? "" : entity.getCreatedAt().format(TIME_FMT));
    }

    private String hash(String text) {
        if (text == null) {
            return "0";
        }
        return Integer.toHexString(text.trim().hashCode());
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private String limit(String text, int max) {
        if (text == null) {
            return null;
        }
        return text.length() <= max ? text : text.substring(0, max);
    }

    private boolean contains(String value, String keyword) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(keyword);
    }
}

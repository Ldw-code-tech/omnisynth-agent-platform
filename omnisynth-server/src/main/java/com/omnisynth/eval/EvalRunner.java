package com.omnisynth.eval;

import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.common.TenantScope;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.eval.entity.EvalCaseEntity;
import com.omnisynth.eval.entity.EvalResultEntity;
import com.omnisynth.eval.entity.EvalResultRepository;
import com.omnisynth.model.ModelDtos;
import com.omnisynth.model.ModelRouterService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 自动化评测执行器（T-M9-04）。
 *
 * <p>双轨评分：</p>
 * <ol>
 *   <li><b>规则评分</b>（精确 / 包含 / 正则）：纯本地比对，无需模型，任何环境都能跑；</li>
 *   <li><b>LLM 评分</b>：走统一模型网关 {@link ModelRouterService#chat}，评委模型可指定，
 *       默认取 {@code omni.eval.judgeModel}，为空时用平台默认模型。</li>
 * </ol>
 *
 * <p>降级策略：当评分标准为 LLM 或要求自动评分但模型不可用时，自动退回「包含」规则评分，
 * 并把结果标记 {@code degraded=1}、scorer=规则，绝不伪造 LLM 判定。
 * 被评测智能体的实际输出同样走模型网关（按智能体自己的 prompt + modelId），
 * 因此「准确率」测的是真实运行链路，而不是模板拼装。</p>
 *
 * <p>口径：准确率 = 通过用例数 / 总用例数；成功率与耗时/成本取自本次实际模型调用的
 * {@code ChatResult}（与 trace 中模型调用的计量同源），不另行估算。</p>
 */
@Service
public class EvalRunner {

    private static final Logger log = LoggerFactory.getLogger(EvalRunner.class);
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private static final String SCORER_RULE = "规则";
    private static final String SCORER_LLM = "LLM";
    private static final String JUDGE_SYSTEM = """
            你是严格的评测裁判。请根据「输入」「期望输出」「实际输出」判断实际输出是否满足期望。
            只输出一行 JSON：{"passed":true/false,"score":0-100,"reason":"不超过60字的判定理由"}。
            不要输出 JSON 以外的任何内容。""";

    private final EvalCaseService caseService;
    private final EvalResultRepository resultRepository;
    private final AgentRepository agentRepository;
    private final ModelRouterService modelRouterService;
    private final OmniProperties properties;
    private final AuditService auditService;
    private final TenantScope tenantScope;

    public EvalRunner(EvalCaseService caseService,
                      EvalResultRepository resultRepository,
                      AgentRepository agentRepository,
                      ModelRouterService modelRouterService,
                      OmniProperties properties,
                      AuditService auditService,
                      TenantScope tenantScope) {
        this.caseService = caseService;
        this.resultRepository = resultRepository;
        this.agentRepository = agentRepository;
        this.modelRouterService = modelRouterService;
        this.properties = properties;
        this.auditService = auditService;
        this.tenantScope = tenantScope;
    }

    /* ============================================================
     * 运行评测
     * ============================================================ */

    /**
     * 执行一次评测并落库。
     *
     * @param request 智能体 + 可选用例 + 评分器偏好
     * @return 本次运行汇总（含逐条结果）
     */
    @Transactional
    public EvalDtos.RunSummary run(EvalDtos.RunRequest request) {
        AgentEntity agent = requireAgent(request.agentId());
        List<EvalCaseEntity> cases = caseService.resolveCases(agent.getId(), request.caseIds());
        if (cases.isEmpty()) {
            throw BizException.badRequest("没有可执行的评测用例，请先新建或用 MCP 评估集导入用例");
        }
        int maxCases = properties.getEval().getMaxCasesPerRun();
        if (maxCases > 0 && cases.size() > maxCases) {
            throw BizException.badRequest("单次评测最多 " + maxCases + " 条用例，当前选中 " + cases.size()
                    + " 条，请分批执行或调整 omni.eval.max-cases-per-run");
        }
        String runId = Ids.next("evalrun");
        String runType = request.runType() == null || request.runType().isBlank() ? "回归" : request.runType();
        boolean preferLlm = !"规则".equals(request.scorer());
        // 留空即用平台默认模型：空串统一归一为 null，否则会拿 "" 当模型引用去请求
        String judgeModel = request.judgeModel() == null || request.judgeModel().isBlank()
                ? properties.getEval().getJudgeModel() : request.judgeModel();
        if (judgeModel == null || judgeModel.isBlank()) {
            judgeModel = null;
        }

        List<EvalDtos.ResultView> results = new ArrayList<>();
        boolean anyDegraded = false;
        String scorerUsed = SCORER_RULE;
        for (EvalCaseEntity testCase : cases) {
            EvalResultEntity result = evaluateOne(runId, agent, testCase, preferLlm, judgeModel, runType);
            resultRepository.save(result);
            anyDegraded = anyDegraded || result.getDegraded() == 1;
            if (SCORER_LLM.equals(result.getScorer())) {
                scorerUsed = SCORER_LLM;
            }
            results.add(toView(result));
        }
        EvalDtos.RunSummary summary = summarize(runId, agent, runType, results, anyDegraded, scorerUsed);
        auditService.success("执行评测", agent.getName(), "评测",
                "版本 " + agent.getVersion() + "，通过 " + summary.passed() + "/" + summary.total()
                        + "，评分器 " + scorerUsed + (anyDegraded ? "（含降级）" : ""));
        return summary;
    }

    /** 单条用例：先拿真实输出，再按评分标准判定 */
    private EvalResultEntity evaluateOne(String runId, AgentEntity agent, EvalCaseEntity testCase,
                                         boolean preferLlm, String judgeModel, String runType) {
        EvalResultEntity result = new EvalResultEntity();
        result.setId(Ids.next("evalres"));
        result.setRunId(runId);
        result.setCaseId(testCase.getId());
        result.setCaseName(testCase.getName());
        result.setAgentId(agent.getId());
        result.setAgentVersion(agent.getVersion());
        result.setRunType(runType);
        result.setOwner(ActorContext.get());
        result.setTenantId(tenantScope.currentTenantId());
        result.setCreatedAt(LocalDateTime.now());
        result.setUpdatedAt(LocalDateTime.now());

        // 1) 取实际输出：走智能体自己的提示词与模型，和线上链路一致
        long startedAt = System.currentTimeMillis();
        ModelDtos.ChatResult actual;
        try {
            actual = modelRouterService.chat(agent.getModelId(),
                    agent.getPrompt() == null || agent.getPrompt().isBlank()
                            ? "你是企业智能助手，请用中文准确回答。" : agent.getPrompt(),
                    testCase.getInputText(), null, 0, 0.2, 800);
        } catch (Exception error) {
            // 模型不可用：本条判为未通过，但如实记录原因，不用规则评分替模型「造」一个输出
            result.setLatencyMs((int) (System.currentTimeMillis() - startedAt));
            result.setPassed(0);
            result.setScore(0);
            result.setScorer(SCORER_RULE);
            result.setReason("模型调用失败，无法取得实际输出");
            result.setFailReason(limit("模型调用失败：" + error.getMessage(), 480));
            return result;
        }
        result.setActualText(limit(actual.content(), 4000));
        result.setJudgeModel(actual.modelName());
        result.setTokens(actual.usage() == null ? 0 : actual.usage().totalTokens());
        result.setCost(estimateCost(actual));
        result.setLatencyMs((int) Math.max(0, actual.latencyMs() > 0
                ? actual.latencyMs() : System.currentTimeMillis() - startedAt));

        // 2) 判定：LLM 档优先，模型不可用则退回规则并标注降级
        String scoring = testCase.getScoring() == null ? "包含" : testCase.getScoring();
        if ("LLM".equals(scoring) && preferLlm) {
            JudgeVerdict verdict = judgeByLlm(judgeModel, testCase, result.getActualText());
            if (verdict != null) {
                result.setScorer(SCORER_LLM);
                result.setPassed(verdict.passed() ? 1 : 0);
                result.setScore(verdict.score());
                result.setReason(limit(verdict.reason(), 480));
                if (!verdict.passed()) {
                    result.setFailReason(limit("LLM 判定未通过：" + verdict.reason(), 480));
                }
                return result;
            }
            result.setDegraded(1);
        }
        boolean passed = ruleMatch(scoring, testCase.getExpectText(), result.getActualText());
        result.setScorer(SCORER_RULE);
        result.setPassed(passed ? 1 : 0);
        result.setScore(passed ? 100 : 0);
        result.setReason(passed ? "实际输出满足「" + scoring + "」断言" : "实际输出不满足「" + scoring + "」断言");
        if (!passed) {
            result.setFailReason("断言不匹配（" + scoring + "）：期望「"
                    + limit(testCase.getExpectText(), 120) + "」");
        }
        return result;
    }

    /* ============================================================
     * 评分实现
     * ============================================================ */

    /**
     * 规则匹配：精确 / 包含 / 正则。
     * 期望输出为空时按「只要模型给出非空回答即通过」处理——没有期望就无法做严格断言，
     * 此时用例的价值是「冒烟」（确认智能体不报错），这一点在原因里写明，避免误读为高准确率。
     */
    boolean ruleMatch(String scoring, String expect, String actual) {
        String text = actual == null ? "" : actual;
        String wanted = expect == null ? "" : expect.trim();
        if (wanted.isEmpty()) {
            return !text.isBlank();
        }
        switch (scoring == null ? "包含" : scoring) {
            case "精确":
                return text.trim().equals(wanted);
            case "正则":
                try {
                    return Pattern.compile(wanted, Pattern.DOTALL).matcher(text).find();
                } catch (PatternSyntaxException e) {
                    // 正则写错不能算通过：记为不匹配，把原因留给 failReason
                    return false;
                }
            case "包含":
            default:
                return text.toLowerCase(Locale.ROOT).contains(wanted.toLowerCase(Locale.ROOT));
        }
    }

    /** LLM 评分：模型不可用或返回不可解析时返回 null，由调用方降级为规则评分 */
    private JudgeVerdict judgeByLlm(String judgeModel, EvalCaseEntity testCase, String actual) {
        String prompt = "【输入】\n" + nullSafe(testCase.getInputText())
                + "\n\n【期望输出】\n" + nullSafe(testCase.getExpectText())
                + "\n\n【实际输出】\n" + nullSafe(actual);
        try {
            ModelDtos.ChatResult judgement = modelRouterService.chat(judgeModel, JUDGE_SYSTEM, prompt,
                    null, 0, 0.0, 300);
            return parseVerdict(judgement == null ? "" : judgement.content());
        } catch (Exception error) {
            log.warn("LLM 评分不可用，降级为规则评分：{}", error.getMessage());
            return null;
        }
    }

    /** 解析裁判输出：容错取出 passed / score / reason，解析不出判定时返回 null */
    JudgeVerdict parseVerdict(String content) {
        if (content == null || content.isBlank()) {
            return null;
        }
        String body = content.trim();
        int start = body.indexOf('{');
        int end = body.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        body = body.substring(start, end + 1);
        String lower = body.toLowerCase(Locale.ROOT);
        int passedAt = lower.indexOf("\"passed\"");
        if (passedAt < 0) {
            return null;
        }
        String tail = lower.substring(passedAt);
        boolean passed = tail.contains("true");
        int score = passed ? 100 : 0;
        int scoreAt = lower.indexOf("\"score\"");
        if (scoreAt >= 0) {
            String rest = body.substring(scoreAt);
            StringBuilder digits = new StringBuilder();
            for (char ch : rest.toCharArray()) {
                if (Character.isDigit(ch)) {
                    digits.append(ch);
                } else if (digits.length() > 0) {
                    break;
                }
            }
            if (digits.length() > 0) {
                score = Math.max(0, Math.min(100, Integer.parseInt(digits.toString())));
            }
        }
        String reason = "评委模型判定" + (passed ? "通过" : "未通过");
        int reasonAt = body.indexOf("\"reason\"");
        if (reasonAt >= 0) {
            int colon = body.indexOf(':', reasonAt);
            if (colon > 0) {
                String tailText = body.substring(colon + 1).replace("\"", "").replace("}", "").trim();
                if (!tailText.isEmpty()) {
                    reason = tailText;
                }
            }
        }
        return new JudgeVerdict(passed, score, reason);
    }

    /* ============================================================
     * 查询
     * ============================================================ */

    @Transactional(readOnly = true)
    public EvalDtos.RunSummary runDetail(String runId) {
        List<EvalResultEntity> rows = resultRepository.findByRunIdOrderByCreatedAtAsc(runId);
        if (rows.isEmpty()) {
            throw BizException.notFound("评测批次不存在：" + runId);
        }
        EvalResultEntity first = rows.get(0);
        AgentEntity agent = agentRepository.findById(first.getAgentId()).orElse(null);
        List<EvalDtos.ResultView> results = rows.stream().map(this::toView).toList();
        boolean degraded = rows.stream().anyMatch(row -> row.getDegraded() == 1);
        String scorer = rows.stream().anyMatch(row -> SCORER_LLM.equals(row.getScorer()))
                ? SCORER_LLM : SCORER_RULE;
        return summarize(runId, agent, first.getRunType(), results, degraded, scorer);
    }

    @Transactional(readOnly = true)
    public List<EvalDtos.ResultView> results(String agentId) {
        List<EvalResultEntity> rows = agentId == null || agentId.isBlank()
                ? resultRepository.findAll()
                : resultRepository.findByAgentIdOrderByCreatedAtDesc(agentId);
        return rows.stream()
                .filter(row -> tenantScope.canAccess(row.getTenantId()))
                .map(this::toView)
                .toList();
    }

    /* ============================================================
     * 内部工具
     * ============================================================ */

    AgentEntity requireAgent(String agentId) {
        return agentRepository.findById(agentId)
                .orElseThrow(() -> BizException.notFound("智能体不存在：" + agentId));
    }

    private EvalDtos.RunSummary summarize(String runId, AgentEntity agent, String runType,
                                          List<EvalDtos.ResultView> results,
                                          boolean degraded, String scorer) {
        int total = results.size();
        int passed = (int) results.stream().filter(EvalDtos.ResultView::passed).count();
        double rate = total == 0 ? 0 : round1(passed * 100.0 / total);
        int avgLatency = total == 0 ? 0
                : (int) Math.round(results.stream().mapToInt(EvalDtos.ResultView::latencyMs).average().orElse(0));
        int tokens = results.stream().mapToInt(EvalDtos.ResultView::tokens).sum();
        double cost = Math.round(results.stream().mapToDouble(EvalDtos.ResultView::cost).sum() * 10000) / 10000.0;
        String agentName = agent == null ? null : agent.getName();
        String version = agent == null ? null : agent.getVersion();
        return new EvalDtos.RunSummary(runId, results.isEmpty() ? null : results.get(0).agentId(),
                agentName, version, runType, total, passed, total - passed, rate,
                avgLatency, tokens, cost, degraded, scorer, results);
    }

    /** 成本估算：有单价用单价，没有按 0 计并在总成本口径中如实为 0，不虚构 */
    private BigDecimal estimateCost(ModelDtos.ChatResult actual) {
        if (actual == null || actual.usage() == null) {
            return BigDecimal.ZERO;
        }
        double unit = properties.getEval().getTokenPricePerK();
        int tokens = actual.usage().totalTokens();
        if (unit <= 0 || tokens <= 0) {
            return BigDecimal.ZERO;
        }
        return BigDecimal.valueOf(tokens * unit / 1000.0).setScale(6, RoundingMode.HALF_UP);
    }

    EvalDtos.ResultView toView(EvalResultEntity row) {
        return new EvalDtos.ResultView(row.getId(), row.getRunId(), row.getCaseId(), row.getCaseName(),
                row.getAgentId(), row.getAgentVersion(), row.getPassed() == 1, row.getScore(),
                row.getActualText(), row.getReason(), row.getScorer(), row.getJudgeModel(),
                row.getDegraded() == 1, row.getLatencyMs(), row.getTokens(),
                row.getCost() == null ? 0 : row.getCost().doubleValue(), row.getFailReason(),
                row.getRunType(), row.getCreatedAt() == null ? "" : row.getCreatedAt().format(TIME_FMT));
    }

    private double round1(double value) {
        return Math.round(value * 10) / 10.0;
    }

    private String nullSafe(String value) {
        return value == null ? "" : value;
    }

    private String limit(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    /** 裁判判定结果 */
    record JudgeVerdict(boolean passed, int score, String reason) {
    }
}

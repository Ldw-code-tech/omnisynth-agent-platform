package com.omnisynth.eval;

import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.BizException;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.eval.entity.EvalCaseEntity;
import com.omnisynth.eval.entity.EvalCaseRepository;
import com.omnisynth.eval.entity.EvalResultEntity;
import com.omnisynth.eval.entity.EvalResultRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * 回归门禁（T-M9-06）。
 *
 * <p>发布前强制回归：以「智能体当前版本 + 启用用例」为口径，取该版本下最近一次回归运行的
 * 逐条结果做判定；通过率低于 {@code omni.eval.passThreshold} 一律拦截进入灰度。</p>
 *
 * <p>为什么看「最近一次回归运行」而不是历史全部结果：门禁要回答的是
 * 「现在这个版本能不能放」，历史多次运行混在一起会让一次失败被旧的成功稀释。
 * 因此按 runId 取最新一次回归运行（runType=回归），并把未通过用例逐条列出，方便修复。</p>
 *
 * <p>用例数为 0 时按 {@code omni.eval.requireCoverage} 决定：默认不拦截（存量智能体没有用例
 * 不应被一次性全部阻塞），但结果标记 covered=false 并明确提示「未覆盖」。</p>
 */
@Service
public class RegressionGate {

    private static final Logger log = LoggerFactory.getLogger(RegressionGate.class);

    private final EvalCaseRepository caseRepository;
    private final EvalResultRepository resultRepository;
    private final AgentRepository agentRepository;
    private final OmniProperties properties;
    private final AuditService auditService;

    public RegressionGate(EvalCaseRepository caseRepository,
                          EvalResultRepository resultRepository,
                          AgentRepository agentRepository,
                          OmniProperties properties,
                          AuditService auditService) {
        this.caseRepository = caseRepository;
        this.resultRepository = resultRepository;
        this.agentRepository = agentRepository;
        this.properties = properties;
        this.auditService = auditService;
    }

    /** 只判定不拦截：供前端「发布前检查」与看板复盘使用 */
    @Transactional(readOnly = true)
    public EvalDtos.GateView check(String agentId) {
        AgentEntity agent = agentRepository.findById(agentId)
                .orElseThrow(() -> BizException.notFound("智能体不存在：" + agentId));
        double threshold = properties.getEval().getPassThreshold();
        List<EvalCaseEntity> cases = enabledCases(agentId);
        if (cases.isEmpty()) {
            boolean covered = !properties.getEval().isRequireCoverage();
            String message = covered
                    ? "该智能体暂无启用用例，本次发布不做评测拦截（建议先用 MCP 评估集导入用例）"
                    : "该智能体暂无启用用例，未通过评测覆盖要求，禁止发布";
            return new EvalDtos.GateView(agent.getId(), agent.getName(), agent.getVersion(),
                    covered, 0, threshold, 0, 0, 0, false, message, List.of());
        }
        List<EvalResultEntity> latest = latestRegression(agentId, agent.getVersion());
        if (latest.isEmpty()) {
            return new EvalDtos.GateView(agent.getId(), agent.getName(), agent.getVersion(),
                    false, 0, threshold, cases.size(), 0, 0, true,
                    "版本 " + agent.getVersion() + " 没有回归记录，请先执行一次回归评测再发布",
                    List.of());
        }
        int total = latest.size();
        int passed = (int) latest.stream().filter(row -> row.getPassed() == 1).count();
        int failed = total - passed;
        double rate = Math.round(passed * 1000.0 / total) / 1000.0;
        boolean ok = rate >= threshold;
        List<String> failedCases = new ArrayList<>();
        for (EvalResultEntity row : latest) {
            if (row.getPassed() != 1) {
                failedCases.add(row.getCaseName() == null ? row.getCaseId() : row.getCaseName());
            }
        }
        String message = ok
                ? "回归通过：通过率 " + pct(rate) + " ≥ 阈值 " + pct(threshold) + "，允许进入灰度"
                : "回归未通过：通过率 " + pct(rate) + " < 阈值 " + pct(threshold) + "，共 "
                        + failed + " 条用例失败，禁止进入灰度";
        return new EvalDtos.GateView(agent.getId(), agent.getName(), agent.getVersion(),
                ok, round1(rate * 100), round1(threshold * 100), cases.size(), total, failed,
                true, message, failedCases);
    }

    /**
     * 发布前拦截：由 {@code AgentService.goLive} 调用。
     * 不通过直接抛 409，并把拦截原因写入审计，便于事后追查为何没能上线。
     */
    @Transactional(readOnly = true)
    public void enforce(String agentId, String agentName) {
        EvalDtos.GateView gate = check(agentId);
        if (gate.passed()) {
            return;
        }
        log.info("回归门禁拦截发布：agent={}，原因={}", agentId, gate.message());
        auditService.success("回归门禁拦截发布", agentName, "评测", gate.message());
        throw BizException.conflict(gate.message());
    }

    /** 该智能体启用用例（含未绑定智能体的通用用例） */
    private List<EvalCaseEntity> enabledCases(String agentId) {
        return caseRepository.findByStatus(EvalCaseService.STATUS_ENABLED).stream()
                .filter(row -> row.getAgentId() == null || row.getAgentId().isBlank()
                        || row.getAgentId().equals(agentId))
                .toList();
    }

    /**
     * 取该版本最近一次回归运行的明细。
     * 先按创建时间降序找最新 runId，再取该 run 的全部结果，避免多版本结果混淆。
     */
    private List<EvalResultEntity> latestRegression(String agentId, String version) {
        List<EvalResultEntity> rows = resultRepository
                .findByAgentIdAndAgentVersionOrderByCreatedAtDesc(agentId, version);
        return rows.stream()
                .filter(row -> "回归".equals(row.getRunType()))
                .findFirst()
                .map(first -> rows.stream()
                        .filter(row -> first.getRunId().equals(row.getRunId()))
                        .toList())
                .orElse(List.of());
    }

    private String pct(double ratio) {
        return (Math.round(ratio * 1000) / 10.0) + "%";
    }

    private double round1(double value) {
        return Math.round(value * 10) / 10.0;
    }
}

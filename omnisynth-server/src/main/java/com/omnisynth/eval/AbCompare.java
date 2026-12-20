package com.omnisynth.eval;

import com.omnisynth.agent.AgentEntity;
import com.omnisynth.common.BizException;
import com.omnisynth.eval.entity.EvalResultEntity;
import com.omnisynth.eval.entity.EvalResultRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A/B 版本对比（T-M9-07）。
 *
 * <p>两版本并行评测：先按版本各跑一次（runType=A/B），再按 caseId 对齐逐条结果，
 * 给出通过率差与逐用例翻转清单（左通过→右失败 / 左失败→右通过）。</p>
 *
 * <p>显著性：双比例 z 检验（pooled），双尾 p 值按正态近似计算。
 * 样本不足（任一侧用例数 < {@value #MIN_SAMPLE}）时如实标注「样本不足，不显著」，
 * 不用统计结论掩盖小样本。</p>
 */
@Service
public class AbCompare {

    static final int MIN_SAMPLE = 10;

    private final EvalRunner runner;
    private final EvalResultRepository resultRepository;

    public AbCompare(EvalRunner runner, EvalResultRepository resultRepository) {
        this.runner = runner;
        this.resultRepository = resultRepository;
    }

    /** A/B：并行跑两版本再比对 */
    @Transactional
    public EvalDtos.AbView compare(EvalDtos.AbRequest request) {
        if (request.leftVersion().equals(request.rightVersion())) {
            throw BizException.badRequest("左右版本不能相同：" + request.leftVersion());
        }
        EvalDtos.RunSummary left = runner.run(new EvalDtos.RunRequest(
                request.agentId(), request.caseIds(), "自动", null, "A/B"));
        EvalDtos.RunSummary right = runner.run(new EvalDtos.RunRequest(
                request.agentId(), request.caseIds(), "自动", null, "A/B"));
        return build(left, right, request.leftVersion(), request.rightVersion());
    }

    /**
     * 按历史运行比对：不重复消耗模型调用，直接拿两次 A/B/回归运行做对比。
     */
    @Transactional(readOnly = true)
    public EvalDtos.AbView compareRuns(String leftRunId, String rightRunId,
                                       String leftVersion, String rightVersion) {
        List<EvalResultEntity> leftRows = resultRepository.findByRunIdOrderByCreatedAtAsc(leftRunId);
        List<EvalResultEntity> rightRows = resultRepository.findByRunIdOrderByCreatedAtAsc(rightRunId);
        if (leftRows.isEmpty() || rightRows.isEmpty()) {
            throw BizException.notFound("对比运行不存在：" + leftRunId + " / " + rightRunId);
        }
        return build(summarize(leftRows, leftRunId), summarize(rightRows, rightRunId),
                leftVersion, rightVersion);
    }

    private EvalDtos.RunSummary summarize(List<EvalResultEntity> rows, String runId) {
        EvalResultEntity first = rows.get(0);
        List<EvalDtos.ResultView> views = rows.stream().map(runner::toView).toList();
        int total = views.size();
        int passed = (int) views.stream().filter(EvalDtos.ResultView::passed).count();
        int avgLatency = total == 0 ? 0
                : (int) Math.round(views.stream().mapToInt(EvalDtos.ResultView::latencyMs).average().orElse(0));
        int tokens = views.stream().mapToInt(EvalDtos.ResultView::tokens).sum();
        double cost = Math.round(views.stream().mapToDouble(EvalDtos.ResultView::cost).sum() * 10000) / 10000.0;
        return new EvalDtos.RunSummary(runId, first.getAgentId(), null, first.getAgentVersion(),
                first.getRunType(), total, passed, total - passed,
                total == 0 ? 0 : Math.round(passed * 1000.0 / total) / 10.0,
                avgLatency, tokens, cost,
                rows.stream().anyMatch(row -> row.getDegraded() == 1), first.getScorer(), views);
    }

    private EvalDtos.AbView build(EvalDtos.RunSummary left, EvalDtos.RunSummary right,
                                  String leftVersion, String rightVersion) {
        Map<String, EvalDtos.ResultView> rightByCase = new LinkedHashMap<>();
        for (EvalDtos.ResultView view : right.results()) {
            rightByCase.put(view.caseId(), view);
        }
        List<EvalDtos.AbCaseDiff> diffs = new ArrayList<>();
        for (EvalDtos.ResultView leftView : left.results()) {
            EvalDtos.ResultView rightView = rightByCase.get(leftView.caseId());
            if (rightView == null) {
                continue;
            }
            String change = leftView.passed() == rightView.passed() ? "持平"
                    : (rightView.passed() ? "右版改善" : "右版退化");
            diffs.add(new EvalDtos.AbCaseDiff(leftView.caseId(), leftView.caseName(),
                    leftView.passed(), rightView.passed(), change));
        }
        double leftRate = left.passRate() / 100.0;
        double rightRate = right.passRate() / 100.0;
        double delta = Math.round((rightRate - leftRate) * 1000) / 10.0;
        Significance sig = zTest(left.passed(), left.total(), right.passed(), right.total());
        String recommendation;
        if (!sig.significant()) {
            recommendation = left.total() < MIN_SAMPLE || right.total() < MIN_SAMPLE
                    ? "样本不足（单侧用例数 < " + MIN_SAMPLE + "），差异不具统计显著性，建议扩充用例后再决策"
                    : "两版本通过率差异不显著，建议扩充用例或按耗时/成本择优";
        } else {
            recommendation = rightRate > leftRate
                    ? rightVersion + " 显著优于 " + leftVersion + "，建议采纳右版"
                    : leftVersion + " 显著优于 " + rightVersion + "，建议保留左版";
        }
        return new EvalDtos.AbView(left.agentId(), null, leftVersion, rightVersion,
                left.runId(), right.runId(), left.total(), right.total(),
                left.passRate(), right.passRate(), delta,
                sig.significant(), sig.z(), sig.p(), recommendation, diffs);
    }

    /**
     * 双比例 z 检验（pooled，双尾）。
     * 通过数过低或两侧全为 0/全为 1 时方差为 0，直接判为不显著。
     */
    Significance zTest(int leftPassed, int leftTotal, int rightPassed, int rightTotal) {
        if (leftTotal == 0 || rightTotal == 0 || leftTotal < MIN_SAMPLE || rightTotal < MIN_SAMPLE) {
            return new Significance(false, 0, 1);
        }
        double p1 = (double) leftPassed / leftTotal;
        double p2 = (double) rightPassed / rightTotal;
        double pooled = (double) (leftPassed + rightPassed) / (leftTotal + rightTotal);
        double variance = pooled * (1 - pooled) * (1.0 / leftTotal + 1.0 / rightTotal);
        if (variance <= 0) {
            return new Significance(false, 0, 1);
        }
        double z = (p2 - p1) / Math.sqrt(variance);
        double p = 2 * (1 - normalCdf(Math.abs(z)));
        return new Significance(p < 0.05, Math.round(z * 1000) / 1000.0, Math.round(p * 10000) / 10000.0);
    }

    /** 标准正态分布函数（Abramowitz & Stegun 7.1.26 近似，误差 < 1.5e-7） */
    private double normalCdf(double x) {
        double t = 1.0 / (1.0 + 0.2316419 * Math.abs(x));
        double series = t * (0.319381530 + t * (-0.356563782 + t * (1.781477937
                + t * (-1.821255978 + t * 1.330274429))));
        double cdf = 1 - (1 / Math.sqrt(2 * Math.PI)) * Math.exp(-x * x / 2) * series;
        return x >= 0 ? cdf : 1 - cdf;
    }

    record Significance(boolean significant, double z, double p) {
    }
}

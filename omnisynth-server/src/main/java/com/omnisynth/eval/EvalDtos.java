package com.omnisynth.eval;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 评测运营体系 DTO（用例 / 导入导出 / 运行 / 看板 / 门禁 / A/B）。
 */
public final class EvalDtos {

    private EvalDtos() {
    }

    // ---------------- 用例 ----------------

    /** 新建 / 编辑用例：scoring 取 精确 / 包含 / 正则 / LLM */
    public record CaseRequest(
            @NotBlank(message = "用例名称不能为空") @Size(max = 200) String name,
            String suiteId,
            String agentId,
            String category,
            @NotBlank(message = "输入不能为空") String inputText,
            String expectText,
            String scoring,
            Integer weight,
            String difficulty,
            String status
    ) {
    }

    public record CaseView(
            String id,
            String suiteId,
            String name,
            String agentId,
            String agentName,
            String category,
            String inputText,
            String expectText,
            String scoring,
            int weight,
            String difficulty,
            String sourceType,
            String sourceId,
            String status,
            String owner,
            String createdAt
    ) {
    }

    /** 用例批量导入导出：JSON 数组，字段与 CaseView 对齐，回读可直接导入 */
    public record ImportResult(int imported, int skipped, String notice) {
    }

    // ---------------- MCP 评估集导入（T-M9-02） ----------------

    public record ImportFromMcpRequest(
            @NotBlank(message = "MCP 项目 ID 不能为空") String projectId,
            /** 可选：导入后绑定的智能体 */
            String agentId
    ) {
    }

    // ---------------- 评测运行（T-M9-04） ----------------

    /**
     * 发起评测。
     *
     * <p>{@code scorer} 取「自动 / 规则 / LLM」：自动表示有可用模型时走 LLM 评分并保留规则兜底；
     * 无模型时强制降级规则评分并在结果中标注 degraded=1，保证离线环境仍可跑。</p>
     */
    public record RunRequest(
            @NotBlank(message = "智能体 ID 不能为空") String agentId,
            List<String> caseIds,
            String scorer,
            String judgeModel,
            String runType
    ) {
    }

    public record ResultView(
            String id,
            String runId,
            String caseId,
            String caseName,
            String agentId,
            String agentVersion,
            boolean passed,
            int score,
            String actualText,
            String reason,
            String scorer,
            String judgeModel,
            boolean degraded,
            int latencyMs,
            int tokens,
            double cost,
            String failReason,
            String runType,
            String createdAt
    ) {
    }

    /** 一次运行的汇总：通过率与耗时/成本口径与 trace 一致 */
    public record RunSummary(
            String runId,
            String agentId,
            String agentName,
            String agentVersion,
            String runType,
            int total,
            int passed,
            int failed,
            double passRate,
            int avgLatencyMs,
            int totalTokens,
            double totalCost,
            boolean degraded,
            String scorer,
            List<ResultView> results
    ) {
    }

    // ---------------- 指标看板（T-M9-05） ----------------

    /** 看板指标：准确率按用例权重计，成功率/耗时/成本来自实际模型调用 */
    public record MetricsView(
            String agentId,
            String agentName,
            String agentVersion,
            int caseCount,
            int runCount,
            int total,
            int passed,
            double accuracy,
            double adoptRate,
            double successRate,
            int avgLatencyMs,
            long totalTokens,
            double totalCost,
            int degradedCount,
            List<VersionMetric> versions,
            List<TrendPoint> trend
    ) {
    }

    public record VersionMetric(
            String version,
            int total,
            int passed,
            double accuracy,
            int avgLatencyMs,
            double totalCost,
            String lastRunAt
    ) {
    }

    /** 趋势点：按天聚合，前端画折线 */
    public record TrendPoint(String date, int total, int passed, double accuracy) {
    }

    // ---------------- 回归门禁（T-M9-06） ----------------

    /** 门禁判定结果：发布前必须拿到 passed=true 才允许进入灰度 */
    public record GateView(
            String agentId,
            String agentName,
            String agentVersion,
            boolean passed,
            double passRate,
            double threshold,
            int caseCount,
            int total,
            int failed,
            boolean covered,
            String message,
            List<String> failedCases
    ) {
    }

    // ---------------- A/B 对比（T-M9-07） ----------------

    public record AbRequest(
            @NotBlank(message = "智能体 ID 不能为空") String agentId,
            @NotBlank(message = "左侧版本不能为空") String leftVersion,
            @NotBlank(message = "右侧版本不能为空") String rightVersion,
            List<String> caseIds
    ) {
    }

    /** 逐用例翻转清单：同一用例在两版本上的通过情况 */
    public record AbCaseDiff(
            String caseId,
            String caseName,
            boolean leftPassed,
            boolean rightPassed,
            String change
    ) {
    }

    public record AbView(
            String agentId,
            String agentName,
            String leftVersion,
            String rightVersion,
            String leftRunId,
            String rightRunId,
            int leftTotal,
            int rightTotal,
            double leftPassRate,
            double rightPassRate,
            double delta,
            /** 双比例 z 检验的显著性判定，样本不足时如实标注不显著 */
            boolean significant,
            double zScore,
            double pValue,
            String recommendation,
            List<AbCaseDiff> diffs
    ) {
    }
}

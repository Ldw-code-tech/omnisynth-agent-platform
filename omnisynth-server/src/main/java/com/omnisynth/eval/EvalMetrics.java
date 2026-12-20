package com.omnisynth.eval;

import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.common.BizException;
import com.omnisynth.common.TenantScope;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.eval.entity.EvalCaseRepository;
import com.omnisynth.eval.entity.EvalResultEntity;
import com.omnisynth.eval.entity.EvalResultRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 指标看板（T-M9-05）。
 *
 * <p>口径（与 trace 一致，全部来自真实运行数据，不做估算）：</p>
 * <ul>
 *   <li><b>准确率</b>：通过用例数 / 总用例数；</li>
 *   <li><b>采纳率</b>：按运行分组，通过率达到门禁阈值的运行占比——
 *       等价于「这批产出能不能被采纳上线」，阈值与 {@link RegressionGate} 同源；</li>
 *   <li><b>成功率</b>：评测中真实模型调用成功的比例（无实际输出即视为调用失败）；</li>
 *   <li><b>耗时 / 成本</b>：来自 {@code ChatResult.latencyMs} 与按单价折算的 token 成本。</li>
 * </ul>
 *
 * <p>维度：智能体 / 版本 / 时间（按天趋势）。</p>
 */
@Service
public class EvalMetrics {

    private static final java.time.format.DateTimeFormatter TIME_FMT =
            java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final EvalResultRepository resultRepository;
    private final EvalCaseRepository caseRepository;
    private final AgentRepository agentRepository;
    private final TenantScope tenantScope;
    private final OmniProperties properties;

    public EvalMetrics(EvalResultRepository resultRepository,
                       EvalCaseRepository caseRepository,
                       AgentRepository agentRepository,
                       TenantScope tenantScope,
                       OmniProperties properties) {
        this.resultRepository = resultRepository;
        this.caseRepository = caseRepository;
        this.agentRepository = agentRepository;
        this.tenantScope = tenantScope;
        this.properties = properties;
    }

    /**
     * 智能体维度看板。
     *
     * @param agentId 为空时汇总当前租户全部评测数据
     * @param days    时间窗（天），<=0 表示全部历史
     */
    @Transactional(readOnly = true)
    public EvalDtos.MetricsView metrics(String agentId, int days) {
        LocalDateTime since = days > 0 ? LocalDateTime.now().minusDays(days) : null;
        List<EvalResultEntity> rows = since == null
                ? resultRepository.findAll()
                : resultRepository.findByCreatedAtAfterOrderByCreatedAtDesc(since);
        List<EvalResultEntity> scoped = rows.stream()
                .filter(row -> tenantScope.canAccess(row.getTenantId()))
                .filter(row -> agentId == null || agentId.isBlank() || agentId.equals(row.getAgentId()))
                .toList();

        AgentEntity agent = null;
        if (agentId != null && !agentId.isBlank()) {
            agent = agentRepository.findById(agentId)
                    .orElseThrow(() -> BizException.notFound("智能体不存在：" + agentId));
        }

        int total = scoped.size();
        int passed = (int) scoped.stream().filter(row -> row.getPassed() == 1).count();
        // 无实际输出 = 模型调用失败，计入成功率分母但不计入成功
        long modelFailures = scoped.stream()
                .filter(row -> row.getActualText() == null || row.getActualText().isBlank())
                .count();
        int avgLatency = total == 0 ? 0
                : (int) Math.round(scoped.stream().mapToInt(EvalResultEntity::getLatencyMs).average().orElse(0));
        long tokens = scoped.stream().mapToLong(EvalResultEntity::getTokens).sum();
        double cost = round2(scoped.stream()
                .mapToDouble(row -> row.getCost() == null ? 0 : row.getCost().doubleValue()).sum());
        int degraded = (int) scoped.stream().filter(row -> row.getDegraded() == 1).count();
        int runCount = (int) scoped.stream().map(EvalResultEntity::getRunId).distinct().count();
        long coveredCases = agentId == null || agentId.isBlank()
                ? caseRepository.count() : caseRepository.countByAgentId(agentId);

        return new EvalDtos.MetricsView(agentId, agent == null ? null : agent.getName(),
                agent == null ? null : agent.getVersion(), (int) coveredCases, runCount,
                total, passed, percent(passed, total), adoptionRate(scoped),
                percent((int) (total - modelFailures), total),
                avgLatency, tokens, cost, degraded, byVersion(scoped), trend(scoped));
    }

    /** 版本维度：同一版本可反复回归，按版本合并 */
    private List<EvalDtos.VersionMetric> byVersion(List<EvalResultEntity> rows) {
        Map<String, List<EvalResultEntity>> grouped = new java.util.TreeMap<>();
        for (EvalResultEntity row : rows) {
            String version = row.getAgentVersion() == null || row.getAgentVersion().isBlank()
                    ? "未知版本" : row.getAgentVersion();
            grouped.computeIfAbsent(version, key -> new ArrayList<>()).add(row);
        }
        List<EvalDtos.VersionMetric> views = new ArrayList<>();
        grouped.forEach((version, list) -> {
            int total = list.size();
            int passed = (int) list.stream().filter(row -> row.getPassed() == 1).count();
            int avgLatency = (int) Math.round(
                    list.stream().mapToInt(EvalResultEntity::getLatencyMs).average().orElse(0));
            double cost = round2(list.stream()
                    .mapToDouble(row -> row.getCost() == null ? 0 : row.getCost().doubleValue()).sum());
            String lastRunAt = list.stream()
                    .map(EvalResultEntity::getCreatedAt)
                    .filter(java.util.Objects::nonNull)
                    .max(java.time.LocalDateTime::compareTo)
                    .map(time -> time.format(TIME_FMT))
                    .orElse("");
            views.add(new EvalDtos.VersionMetric(version, total, passed, percent(passed, total),
                    avgLatency, cost, lastRunAt));
        });
        return views;
    }

    /** 天级趋势：按日期升序，前端直接画折线 */
    private List<EvalDtos.TrendPoint> trend(List<EvalResultEntity> rows) {
        Map<String, List<EvalResultEntity>> grouped = new java.util.LinkedHashMap<>();
        rows.stream()
                .filter(row -> row.getCreatedAt() != null)
                .sorted(java.util.Comparator.comparing(EvalResultEntity::getCreatedAt))
                .forEach(row -> grouped.computeIfAbsent(
                        row.getCreatedAt().toLocalDate().toString(), key -> new ArrayList<>()).add(row));
        List<EvalDtos.TrendPoint> points = new ArrayList<>();
        grouped.forEach((date, list) -> {
            int passed = (int) list.stream().filter(row -> row.getPassed() == 1).count();
            points.add(new EvalDtos.TrendPoint(date, list.size(), passed, percent(passed, list.size())));
        });
        return points;
    }

    /** 采纳率：运行级通过率达到门禁阈值即可采纳 */
    private double adoptionRate(List<EvalResultEntity> rows) {
        if (rows.isEmpty()) {
            return 0;
        }
        Map<String, int[]> runs = new java.util.LinkedHashMap<>();
        for (EvalResultEntity row : rows) {
            int[] counter = runs.computeIfAbsent(row.getRunId(), key -> new int[2]);
            counter[0]++;
            if (row.getPassed() == 1) {
                counter[1]++;
            }
        }
        long adoptable = runs.values().stream()
                .filter(counter -> counter[0] > 0 && (double) counter[1] / counter[0] >= threshold())
                .count();
        return percent((int) adoptable, runs.size());
    }

    /** 与 RegressionGate 同源的门禁阈值 */
    private double threshold() {
        return properties.getEval().getPassThreshold();
    }

    private double percent(int part, int total) {
        if (total <= 0) {
            return 0;
        }
        return Math.round(part * 1000.0 / total) / 10.0;
    }

    private double round2(double value) {
        return Math.round(value * 100) / 100.0;
    }
}

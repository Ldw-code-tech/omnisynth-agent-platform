package com.omnisynth.eval;

import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.common.BizException;
import com.omnisynth.common.TenantScope;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.eval.entity.EvalCaseRepository;
import com.omnisynth.eval.entity.EvalResultEntity;
import com.omnisynth.eval.entity.EvalResultRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * 指标看板聚合单测（T-M9-05）：准确率 / 采纳率 / 成功率 / 耗时成本与版本、趋势维度。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class EvalMetricsTest {

    @Mock
    private EvalResultRepository resultRepository;
    @Mock
    private EvalCaseRepository caseRepository;
    @Mock
    private AgentRepository agentRepository;
    @Mock
    private TenantScope tenantScope;

    private EvalMetrics metrics;

    @BeforeEach
    void setUp() {
        OmniProperties properties = new OmniProperties();
        properties.getEval().setPassThreshold(0.8);
        metrics = new EvalMetrics(resultRepository, caseRepository, agentRepository, tenantScope, properties);
        when(tenantScope.canAccess(anyString())).thenReturn(true);
        AgentEntity agent = new AgentEntity();
        agent.setId("agent-1");
        agent.setName("销售分析助手");
        agent.setVersion("v1.2");
        when(agentRepository.findById("agent-1")).thenReturn(Optional.of(agent));
        when(caseRepository.countByAgentId("agent-1")).thenReturn(6L);
    }

    private EvalResultEntity row(String runId, String version, int passed, int latency, int tokens,
                                 boolean hasOutput, String day) {
        EvalResultEntity entity = new EvalResultEntity();
        entity.setId("r-" + runId + "-" + latency);
        entity.setRunId(runId);
        entity.setAgentId("agent-1");
        entity.setAgentVersion(version);
        entity.setPassed(passed);
        entity.setLatencyMs(latency);
        entity.setTokens(tokens);
        entity.setCost(BigDecimal.valueOf(tokens * 0.001));
        entity.setActualText(hasOutput ? "有输出" : null);
        entity.setTenantId("t-1");
        entity.setCreatedAt(LocalDateTime.parse(day + "T10:00:00"));
        return entity;
    }

    @Test
    void aggregatesAccuracySuccessAndCostByVersion() {
        List<EvalResultEntity> rows = List.of(
                row("run-1", "v1.2", 1, 100, 100, true, "2025-01-01"),
                row("run-1", "v1.2", 0, 300, 100, true, "2025-01-01"),
                row("run-2", "v1.3", 1, 200, 50, false, "2025-01-02"));
        when(resultRepository.findAll()).thenReturn(rows);

        EvalDtos.MetricsView view = metrics.metrics("agent-1", 0);

        assertEquals(3, view.total());
        assertEquals(2, view.passed());
        assertEquals(66.7, view.accuracy());
        assertEquals(2, view.runCount());
        // 1 条没有实际输出 = 模型调用失败 → 成功率 2/3
        assertEquals(66.7, view.successRate());
        assertEquals(200, view.avgLatencyMs());
        assertEquals(250L, view.totalTokens());
        assertEquals(0.25, view.totalCost(), 0.0001);
        assertEquals(6, view.caseCount());
        assertEquals(2, view.versions().size());
        assertEquals(2, view.trend().size());
    }

    @Test
    void adoptionRateCountsRunsAboveThreshold() {
        List<EvalResultEntity> rows = List.of(
                // run-1 全部通过 → 可采纳
                row("run-1", "v1.2", 1, 100, 10, true, "2025-01-01"),
                row("run-1", "v1.2", 1, 100, 10, true, "2025-01-01"),
                // run-2 一半通过 → 不可采纳
                row("run-2", "v1.3", 1, 100, 10, true, "2025-01-02"),
                row("run-2", "v1.3", 0, 100, 10, true, "2025-01-02"));
        when(resultRepository.findAll()).thenReturn(rows);

        EvalDtos.MetricsView view = metrics.metrics("agent-1", 0);

        assertEquals(50.0, view.adoptRate());
    }

    @Test
    void trendIsSortedByDate() {
        List<EvalResultEntity> rows = List.of(
                row("run-2", "v1.2", 1, 100, 10, true, "2025-01-03"),
                row("run-1", "v1.2", 0, 100, 10, true, "2025-01-01"));
        when(resultRepository.findAll()).thenReturn(rows);

        EvalDtos.MetricsView view = metrics.metrics("agent-1", 0);

        assertEquals("2025-01-01", view.trend().get(0).date());
        assertEquals("2025-01-03", view.trend().get(1).date());
    }

    @Test
    void emptyDataReturnsZeroWithoutDivisionError() {
        when(resultRepository.findAll()).thenReturn(List.of());

        EvalDtos.MetricsView view = metrics.metrics("agent-1", 0);

        assertEquals(0, view.total());
        assertEquals(0.0, view.accuracy());
        assertEquals(0.0, view.adoptRate());
        assertEquals(0.0, view.successRate());
        assertEquals(0, view.avgLatencyMs());
    }

    @Test
    void rejectsUnknownAgent() {
        when(agentRepository.findById("ghost")).thenReturn(Optional.empty());

        BizException error = assertThrows(BizException.class, () -> metrics.metrics("ghost", 0));

        assertEquals(404, error.getCode());
    }

    @Test
    void filtersByTenant() {
        EvalResultEntity visible = row("run-1", "v1.2", 1, 100, 10, true, "2025-01-01");
        EvalResultEntity hidden = row("run-2", "v1.2", 1, 100, 10, true, "2025-01-01");
        hidden.setTenantId("t-9");
        when(resultRepository.findAll()).thenReturn(List.of(visible, hidden));
        when(tenantScope.canAccess("t-9")).thenReturn(false);

        EvalDtos.MetricsView view = metrics.metrics("agent-1", 0);

        assertEquals(1, view.total());
        assertTrue(view.trend().size() == 1);
    }

    @Test
    void daysWindowUsesSinceQuery() {
        when(resultRepository.findByCreatedAtAfterOrderByCreatedAtDesc(
                org.mockito.ArgumentMatchers.any(LocalDateTime.class))).thenReturn(List.of());

        EvalDtos.MetricsView view = metrics.metrics("agent-1", 7);

        assertEquals(0, view.total());
    }

    @Test
    void successRateIgnoresDegradedJudgeButKeepsOutput() {
        // 降级（LLM 评委不可用，退回规则）不等于调用失败：有实际输出就应计入成功率
        EvalResultEntity degraded = row("run-1", "v1.2", 1, 100, 10, true, "2025-01-01");
        degraded.setDegraded(1);
        EvalResultEntity failed = row("run-1", "v1.2", 0, 100, 0, false, "2025-01-01");
        when(resultRepository.findAll()).thenReturn(List.of(degraded, failed));

        EvalDtos.MetricsView view = metrics.metrics("agent-1", 0);

        assertEquals(50.0, view.successRate());
        assertEquals(1, view.degradedCount());
    }

    @Test
    void versionMetricMergesRepeatedRunsOfSameVersion() {
        List<EvalResultEntity> rows = List.of(
                row("run-1", "v1.2", 1, 100, 10, true, "2025-01-01"),
                row("run-2", "v1.2", 0, 300, 10, true, "2025-01-02"),
                row("run-3", "v1.3", 1, 50, 10, true, "2025-01-03"));
        when(resultRepository.findAll()).thenReturn(rows);

        EvalDtos.MetricsView view = metrics.metrics("agent-1", 0);

        assertEquals(2, view.versions().size());
        EvalDtos.VersionMetric v12 = view.versions().stream()
                .filter(item -> "v1.2".equals(item.version())).findFirst().orElseThrow();
        assertEquals(2, v12.total());
        assertEquals(1, v12.passed());
        assertEquals(50.0, v12.accuracy());
        assertEquals(200, v12.avgLatencyMs());
        assertEquals("2025-01-02 10:00", v12.lastRunAt());
    }

    @Test
    void costAggregatesAcrossTenantScopedRows() {
        EvalResultEntity first = row("run-1", "v1.2", 1, 100, 1000, true, "2025-01-01");
        EvalResultEntity second = row("run-2", "v1.2", 1, 100, 500, true, "2025-01-02");
        first.setCost(BigDecimal.ZERO);
        when(resultRepository.findAll()).thenReturn(List.of(first, second));

        EvalDtos.MetricsView view = metrics.metrics("agent-1", 0);

        assertEquals(1500L, view.totalTokens());
        assertEquals(0.5, view.totalCost(), 0.0001);
    }
}

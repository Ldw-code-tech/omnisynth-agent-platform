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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 回归门禁用单测（T-M9-06）：阈值判定、无用例策略、版本隔离与拦截留痕。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RegressionGateTest {

    @Mock
    private EvalCaseRepository caseRepository;
    @Mock
    private EvalResultRepository resultRepository;
    @Mock
    private AgentRepository agentRepository;
    @Mock
    private AuditService auditService;

    private OmniProperties properties;
    private RegressionGate gate;

    @BeforeEach
    void setUp() {
        properties = new OmniProperties();
        properties.getEval().setPassThreshold(0.8);
        gate = new RegressionGate(caseRepository, resultRepository, agentRepository, properties, auditService);

        AgentEntity agent = new AgentEntity();
        agent.setId("agent-1");
        agent.setName("销售分析助手");
        agent.setVersion("v1.2");
        when(agentRepository.findById("agent-1")).thenReturn(Optional.of(agent));

        EvalCaseEntity c1 = new EvalCaseEntity();
        c1.setId("c1");
        c1.setStatus("启用");
        c1.setAgentId("agent-1");
        EvalCaseEntity c2 = new EvalCaseEntity();
        c2.setId("c2");
        c2.setStatus("启用");
        // 通用用例（未绑定智能体）也应计入覆盖
        when(caseRepository.findByStatus("启用")).thenReturn(List.of(c1, c2));
    }

    private EvalResultEntity result(String caseId, int passed, String runId) {
        EvalResultEntity row = new EvalResultEntity();
        row.setId("r-" + caseId + passed);
        row.setRunId(runId);
        row.setCaseId(caseId);
        row.setCaseName("用例-" + caseId);
        row.setAgentId("agent-1");
        row.setAgentVersion("v1.2");
        row.setRunType("回归");
        row.setPassed(passed);
        return row;
    }

    @Test
    void passesWhenRateReachesThreshold() {
        when(resultRepository.findByAgentIdAndAgentVersionOrderByCreatedAtDesc("agent-1", "v1.2"))
                .thenReturn(List.of(result("c1", 1, "run-1"), result("c2", 1, "run-1")));

        EvalDtos.GateView view = gate.check("agent-1");

        assertTrue(view.passed());
        assertEquals(100.0, view.passRate());
        assertEquals(80.0, view.threshold());
        assertTrue(view.message().contains("允许进入灰度"));
    }

    @Test
    void blocksWhenRateBelowThreshold() {
        when(resultRepository.findByAgentIdAndAgentVersionOrderByCreatedAtDesc("agent-1", "v1.2"))
                .thenReturn(List.of(result("c1", 1, "run-1"), result("c2", 0, "run-1"),
                        result("c3", 0, "run-1")));

        EvalDtos.GateView view = gate.check("agent-1");

        assertFalse(view.passed());
        assertEquals(2, view.failed());
        assertTrue(view.failedCases().contains("用例-c2"));
        assertTrue(view.message().contains("禁止进入灰度"));
    }

    @Test
    void onlyLatestRegressionRunCounts() {
        // 最新一次（run-2）失败，历史 run-1 全通过，不应被稀释
        EvalResultEntity newest = result("c1", 0, "run-2");
        newest.setCreatedAt(java.time.LocalDateTime.now());
        EvalResultEntity older = result("c1", 1, "run-1");
        older.setCreatedAt(java.time.LocalDateTime.now().minusDays(1));
        when(resultRepository.findByAgentIdAndAgentVersionOrderByCreatedAtDesc("agent-1", "v1.2"))
                .thenReturn(List.of(newest, older));

        EvalDtos.GateView view = gate.check("agent-1");

        assertFalse(view.passed());
        assertEquals(1, view.total());
        assertEquals(1, view.failed());
    }

    @Test
    void rejectsWhenNoRegressionRecordForVersion() {
        when(resultRepository.findByAgentIdAndAgentVersionOrderByCreatedAtDesc("agent-1", "v1.2"))
                .thenReturn(List.of());

        EvalDtos.GateView view = gate.check("agent-1");

        assertFalse(view.passed());
        assertTrue(view.covered());
        assertTrue(view.message().contains("没有回归记录"));
    }

    @Test
    void emptyCasesDoNotBlockByDefaultButMarkUncovered() {
        when(caseRepository.findByStatus("启用")).thenReturn(List.of());
        when(resultRepository.findByAgentIdAndAgentVersionOrderByCreatedAtDesc(anyString(), anyString()))
                .thenReturn(List.of());

        EvalDtos.GateView view = gate.check("agent-1");

        assertTrue(view.passed());
        assertFalse(view.covered());
        assertTrue(view.message().contains("暂无启用用例"));
    }

    @Test
    void emptyCasesBlockWhenCoverageRequired() {
        properties.getEval().setRequireCoverage(true);
        when(caseRepository.findByStatus("启用")).thenReturn(List.of());

        EvalDtos.GateView view = gate.check("agent-1");

        assertFalse(view.passed());
        assertTrue(view.message().contains("未通过评测覆盖要求"));
    }

    @Test
    void enforceThrowsConflictAndAuditsWhenBlocked() {
        when(resultRepository.findByAgentIdAndAgentVersionOrderByCreatedAtDesc("agent-1", "v1.2"))
                .thenReturn(List.of(result("c1", 0, "run-1")));

        BizException error = assertThrows(BizException.class, () -> gate.enforce("agent-1", "销售分析助手"));

        assertEquals(409, error.getCode());
        verify(auditService).success(eq("回归门禁拦截发布"), eq("销售分析助手"), eq("评测"), anyString());
    }

    @Test
    void enforceSilentWhenPassed() {
        when(resultRepository.findByAgentIdAndAgentVersionOrderByCreatedAtDesc("agent-1", "v1.2"))
                .thenReturn(List.of(result("c1", 1, "run-1"), result("c2", 1, "run-1")));

        gate.enforce("agent-1", "销售分析助手");

        verify(auditService, never()).success(eq("回归门禁拦截发布"), anyString(), anyString(), anyString());
    }

    @Test
    void checkRejectsUnknownAgent() {
        BizException error = assertThrows(BizException.class, () -> gate.check("ghost"));

        assertEquals(404, error.getCode());
    }
}

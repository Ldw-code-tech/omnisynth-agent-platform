package com.omnisynth.eval;

import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.TenantScope;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.eval.entity.EvalCaseEntity;
import com.omnisynth.eval.entity.EvalResultEntity;
import com.omnisynth.eval.entity.EvalResultRepository;
import com.omnisynth.model.ModelDtos;
import com.omnisynth.model.ModelRouterService;
import org.junit.jupiter.api.AfterEach;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 双轨评测执行单测（T-M9-04）：规则评分、LLM 评分、模型不可用降级。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class EvalRunnerTest {

    @Mock
    private EvalCaseService caseService;
    @Mock
    private EvalResultRepository resultRepository;
    @Mock
    private AgentRepository agentRepository;
    @Mock
    private ModelRouterService modelRouterService;
    @Mock
    private AuditService auditService;
    @Mock
    private TenantScope tenantScope;

    private OmniProperties properties;
    private EvalRunner runner;

    @BeforeEach
    void setUp() {
        ActorContext.set("开发者小李");
        when(tenantScope.currentTenantId()).thenReturn("t-1");
        when(resultRepository.save(any(EvalResultEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        properties = new OmniProperties();
        properties.getEval().setTokenPricePerK(0.002);
        runner = new EvalRunner(caseService, resultRepository, agentRepository, modelRouterService,
                properties, auditService, tenantScope);

        AgentEntity agent = new AgentEntity();
        agent.setId("agent-1");
        agent.setName("销售分析助手");
        agent.setVersion("v1.2");
        agent.setModelId("model-1");
        agent.setPrompt("你是销售分析助手");
        when(agentRepository.findById("agent-1")).thenReturn(Optional.of(agent));
    }

    @AfterEach
    void tearDown() {
        ActorContext.clear();
    }

    private EvalCaseEntity evalCase(String id, String scoring, String expect) {
        EvalCaseEntity entity = new EvalCaseEntity();
        entity.setId(id);
        entity.setName("用例-" + id);
        entity.setStatus("启用");
        entity.setAgentId("agent-1");
        entity.setScoring(scoring);
        entity.setExpectText(expect);
        entity.setInputText("上月销售额是多少");
        return entity;
    }

    private ModelDtos.ChatResult reply(String content, int tokens) {
        return new ModelDtos.ChatResult("model-1", "qwen-plus", content, null,
                new ModelDtos.Usage(tokens, tokens, tokens), 120, false, List.of("qwen-plus"), List.of());
    }

    @Test
    void runPassesWhenActualContainsExpected() {
        when(caseService.resolveCases("agent-1", null)).thenReturn(List.of(evalCase("c1", "包含", "1200")));
        when(modelRouterService.chat(eq("model-1"), anyString(), anyString(), isNull(), anyInt(),
                anyDouble(), anyInt())).thenReturn(reply("上月销售额是 1200 万元", 100));

        EvalDtos.RunSummary summary = runner.run(new EvalDtos.RunRequest("agent-1", null, "规则", null, null));

        assertEquals(1, summary.total());
        assertEquals(1, summary.passed());
        assertEquals(100.0, summary.passRate());
        assertEquals("规则", summary.scorer());
        assertFalse(summary.degraded());
        assertEquals(100, summary.totalTokens());
        // 100 token * 0.002 元/千 token = 0.0002
        assertEquals(0.0002, summary.totalCost(), 0.00001);
    }

    @Test
    void runFailsWhenActualDiffersForExactScoring() {
        when(caseService.resolveCases("agent-1", null)).thenReturn(List.of(evalCase("c1", "精确", "1200")));
        when(modelRouterService.chat(any(), anyString(), anyString(), isNull(), anyInt(), anyDouble(), anyInt()))
                .thenReturn(reply("1200 万元", 10));

        EvalDtos.RunSummary summary = runner.run(new EvalDtos.RunRequest("agent-1", null, "规则", null, null));

        assertEquals(0, summary.passed());
        assertEquals(1, summary.failed());
        assertTrue(summary.results().get(0).failReason().contains("精确"));
    }

    @Test
    void regexScoringMatchesPattern() {
        assertTrue(runner.ruleMatch("正则", "\\d{4} 万元", "上月销售额是 1200 万元"));
        assertFalse(runner.ruleMatch("正则", "[未闭合", "任意输出"));
    }

    @Test
    void emptyExpectActsAsSmokeTest() {
        assertTrue(runner.ruleMatch("包含", null, "有回答"));
        assertFalse(runner.ruleMatch("包含", "  ", "  "));
    }

    @Test
    void llmScoringUsesJudgeVerdict() {
        when(caseService.resolveCases("agent-1", null)).thenReturn(List.of(evalCase("c1", "LLM", "1200")));
        ModelDtos.ChatResult actual = reply("1200 万元", 30);
        ModelDtos.ChatResult judged = new ModelDtos.ChatResult("judge", "gpt-4o-mini",
                "{\"passed\":true,\"score\":95,\"reason\":\"数值与期望一致\"}", null,
                new ModelDtos.Usage(5, 5, 10), 80, false, List.of(), List.of());
        when(modelRouterService.chat(eq("model-1"), anyString(), anyString(), isNull(), anyInt(), anyDouble(), anyInt()))
                .thenReturn(actual);
        when(modelRouterService.chat(isNull(), anyString(), anyString(), isNull(), anyInt(), anyDouble(), anyInt()))
                .thenReturn(judged);

        EvalDtos.RunSummary summary = runner.run(new EvalDtos.RunRequest("agent-1", null, "自动", null, null));

        assertEquals(1, summary.passed());
        assertEquals("LLM", summary.scorer());
        assertEquals(95, summary.results().get(0).score());
        assertFalse(summary.results().get(0).degraded());
    }

    @Test
    void judgeUnavailableDegradesToRuleScoring() {
        when(caseService.resolveCases("agent-1", null)).thenReturn(List.of(evalCase("c1", "LLM", "1200")));
        when(modelRouterService.chat(eq("model-1"), anyString(), anyString(), isNull(), anyInt(), anyDouble(), anyInt()))
                .thenReturn(reply("1200 万元", 30));
        when(modelRouterService.chat(isNull(), anyString(), anyString(), isNull(), anyInt(), anyDouble(), anyInt()))
                .thenThrow(new BizException(500, "无可用模型"));

        EvalDtos.RunSummary summary = runner.run(new EvalDtos.RunRequest("agent-1", null, "自动", null, null));

        // 降级后按「包含」规则命中，通过但必须标注降级
        assertEquals(1, summary.passed());
        assertTrue(summary.degraded());
        assertTrue(summary.results().get(0).degraded());
        assertEquals("规则", summary.results().get(0).scorer());
    }

    @Test
    void agentModelFailureMarksCaseFailedWithoutFakeOutput() {
        when(caseService.resolveCases("agent-1", null)).thenReturn(List.of(evalCase("c1", "包含", "1200")));
        when(modelRouterService.chat(any(), anyString(), anyString(), isNull(), anyInt(), anyDouble(), anyInt()))
                .thenThrow(new BizException(500, "模型超时"));

        EvalDtos.RunSummary summary = runner.run(new EvalDtos.RunRequest("agent-1", null, "规则", null, null));

        assertEquals(0, summary.passed());
        assertNull(summary.results().get(0).actualText());
        assertTrue(summary.results().get(0).failReason().contains("模型调用失败"));
    }

    @Test
    void runRejectsWhenNoCases() {
        when(caseService.resolveCases("agent-1", null)).thenReturn(List.of());

        assertThrows(BizException.class,
                () -> runner.run(new EvalDtos.RunRequest("agent-1", null, "规则", null, null)));
    }

    @Test
    void runRejectsUnknownAgent() {
        assertThrows(BizException.class,
                () -> runner.run(new EvalDtos.RunRequest("ghost", null, "规则", null, null)));
    }

    @Test
    void runRejectsTooManyCases() {
        properties.getEval().setMaxCasesPerRun(1);
        when(caseService.resolveCases("agent-1", null))
                .thenReturn(List.of(evalCase("c1", "包含", "a"), evalCase("c2", "包含", "b")));

        BizException error = assertThrows(BizException.class,
                () -> runner.run(new EvalDtos.RunRequest("agent-1", null, "规则", null, null)));

        assertEquals(400, error.getCode());
        assertTrue(error.getMessage().contains("最多"));
    }

    @Test
    void parseVerdictHandlesProseWrappedJson() {
        EvalRunner.JudgeVerdict verdict = runner.parseVerdict(
                "判定如下：{\"passed\":false,\"score\":40,\"reason\":\"数值不符\"} 以上");

        assertTrue(verdict != null);
        assertFalse(verdict.passed());
        assertEquals(40, verdict.score());
        assertEquals("数值不符", verdict.reason());
    }

    @Test
    void parseVerdictReturnsNullForNonJson() {
        assertNull(runner.parseVerdict("完全不符合格式"));
        assertNull(runner.parseVerdict(""));
        assertNull(runner.parseVerdict(null));
    }

    @Test
    void runDetailSummarizesStoredRun() {
        EvalResultEntity row = new EvalResultEntity();
        row.setId("r1");
        row.setRunId("run-1");
        row.setAgentId("agent-1");
        row.setAgentVersion("v1.2");
        row.setRunType("回归");
        row.setPassed(1);
        row.setScore(100);
        row.setScorer("规则");
        row.setLatencyMs(120);
        row.setTokens(50);
        row.setCaseId("c1");
        when(resultRepository.findByRunIdOrderByCreatedAtAsc("run-1")).thenReturn(List.of(row));

        EvalDtos.RunSummary summary = runner.runDetail("run-1");

        assertEquals(1, summary.total());
        assertEquals("销售分析助手", summary.agentName());
        assertEquals(100.0, summary.passRate());
    }

    @Test
    void runDetailRejectsUnknownRun() {
        when(resultRepository.findByRunIdOrderByCreatedAtAsc("ghost")).thenReturn(List.of());

        BizException error = assertThrows(BizException.class, () -> runner.runDetail("ghost"));

        assertEquals(404, error.getCode());
    }

    @Test
    void runAuditsOutcome() {
        when(caseService.resolveCases("agent-1", null)).thenReturn(List.of(evalCase("c1", "包含", "1200")));
        when(modelRouterService.chat(any(), anyString(), anyString(), isNull(), anyInt(), anyDouble(), anyInt()))
                .thenReturn(reply("1200", 10));

        runner.run(new EvalDtos.RunRequest("agent-1", null, "规则", null, null));

        verify(auditService).success(eq("执行评测"), eq("销售分析助手"), eq("评测"), anyString());
    }
}

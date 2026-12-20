package com.omnisynth.eval;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.TenantScope;
import com.omnisynth.eval.entity.EvalCaseEntity;
import com.omnisynth.eval.entity.EvalCaseRepository;
import com.omnisynth.mcp.McpBuilderDtos;
import com.omnisynth.mcp.McpBuilderService;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 评测用例服务单测（T-M9-02 导入幂等 / T-M9-03 CRUD 与导入导出）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class EvalCaseServiceTest {

    @Mock
    private EvalCaseRepository caseRepository;
    @Mock
    private AgentRepository agentRepository;
    @Mock
    private McpBuilderService mcpBuilderService;
    @Mock
    private AuditService auditService;
    @Mock
    private TenantScope tenantScope;

    private EvalCaseService service;

    @BeforeEach
    void setUp() {
        ActorContext.set("开发者小李");
        when(tenantScope.currentTenantId()).thenReturn("t-1");
        when(tenantScope.canAccess(any())).thenReturn(true);
        when(caseRepository.save(any(EvalCaseEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        service = new EvalCaseService(caseRepository, agentRepository, mcpBuilderService,
                auditService, tenantScope, new ObjectMapper());
    }

    @AfterEach
    void tearDown() {
        ActorContext.clear();
    }

    private AgentEntity agent() {
        AgentEntity entity = new AgentEntity();
        entity.setId("agent-1");
        entity.setName("销售分析助手");
        entity.setVersion("v1.2");
        return entity;
    }

    @Test
    void createRejectsDuplicateNameAndInput() {
        when(caseRepository.existsByDedupKey(anyString())).thenReturn(true);

        BizException error = assertThrows(BizException.class, () -> service.create(new EvalDtos.CaseRequest(
                "查询销售额", null, "agent-1", "查询", "上月销售额", "1200", "精确", 1, "中等", "启用")));

        assertEquals(409, error.getCode());
        verify(caseRepository, never()).save(any());
    }

    @Test
    void createRejectsUnknownScoring() {
        when(caseRepository.existsByDedupKey(anyString())).thenReturn(false);

        assertThrows(BizException.class, () -> service.create(new EvalDtos.CaseRequest(
                "用例A", null, null, null, "输入", "期望", "模糊匹配", 1, "中等", "启用")));
    }

    @Test
    void createDefaultsWeightAndStatus() {
        when(caseRepository.existsByDedupKey(anyString())).thenReturn(false);
        when(agentRepository.findById("agent-1")).thenReturn(Optional.of(agent()));

        EvalDtos.CaseView view = service.create(new EvalDtos.CaseRequest(
                "查询销售额", null, "agent-1", "查询", "上月销售额", "1200", null, 0, "中等", null));

        assertEquals(1, view.weight());
        assertEquals("启用", view.status());
        assertEquals("包含", view.scoring());
        assertEquals("销售分析助手", view.agentName());
        assertEquals("manual", view.sourceType());
        verify(auditService).success(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void importFromMcpSkipsExistingAndMarksPlaceholder() {
        McpBuilderDtos.EvaluationPair existing = new McpBuilderDtos.EvaluationPair("已有题面", "0");
        McpBuilderDtos.EvaluationPair pending = new McpBuilderDtos.EvaluationPair(
                "列出所有工单", "TODO_VERIFY_WITH_READONLY_CALL");
        McpBuilderDtos.EvaluationPair filled = new McpBuilderDtos.EvaluationPair("查询订单状态", "已发货");
        when(mcpBuilderService.evaluation("proj-1")).thenReturn(new McpBuilderDtos.EvaluationResult(
                "proj-1", "<xml/>", List.of(existing, pending, filled), "生成 3 条"));
        // 第一条重复，后两条新增
        when(caseRepository.existsByDedupKey(anyString())).thenReturn(true, false, false);

        EvalDtos.ImportResult result = service.importFromMcp(new EvalDtos.ImportFromMcpRequest("proj-1", null));

        assertEquals(2, result.imported());
        assertEquals(1, result.skipped());
        assertTrue(result.notice().contains("待补充"));
    }

    @Test
    void importFromMcpRejectsMissingAgent() {
        when(mcpBuilderService.evaluation("proj-1")).thenReturn(new McpBuilderDtos.EvaluationResult(
                "proj-1", "<xml/>", List.of(), "空"));
        when(agentRepository.existsById("ghost")).thenReturn(false);

        BizException error = assertThrows(BizException.class,
                () -> service.importFromMcp(new EvalDtos.ImportFromMcpRequest("proj-1", "ghost")));

        assertEquals(404, error.getCode());
    }

    @Test
    void importFromMcpIsIdempotentOnSecondRun() {
        when(mcpBuilderService.evaluation("proj-1")).thenReturn(new McpBuilderDtos.EvaluationResult(
                "proj-1", "<xml/>", List.of(new McpBuilderDtos.EvaluationPair("查询订单", "已发货")), "1 条"));
        when(caseRepository.existsByDedupKey(anyString())).thenReturn(true);

        EvalDtos.ImportResult result = service.importFromMcp(new EvalDtos.ImportFromMcpRequest("proj-1", null));

        assertEquals(0, result.imported());
        assertEquals(1, result.skipped());
        verify(caseRepository, never()).save(any());
    }

    @Test
    void importJsonRejectsBrokenPayload() {
        assertThrows(BizException.class, () -> service.importJson("not-json", null));
        assertThrows(BizException.class, () -> service.importJson(" ", null));
    }

    @Test
    void importJsonSkipsDuplicatesAndEmptyNames() {
        when(caseRepository.existsByDedupKey(anyString())).thenReturn(false, true);
        String json = """
                [
                  {"name":"用例A","inputText":"输入A","expectText":"期望A","scoring":"精确","weight":2},
                  {"name":"用例B","inputText":"输入B"},
                  {"name":"  ","inputText":"无视"}
                ]""";

        EvalDtos.ImportResult result = service.importJson(json, "agent-1");

        assertEquals(1, result.imported());
        assertEquals(2, result.skipped());
    }

    @Test
    void exportProducesReadableJson() {
        EvalCaseEntity entity = new EvalCaseEntity();
        entity.setId("case-1");
        entity.setName("查询销售额");
        entity.setInputText("上月销售额");
        entity.setScoring("精确");
        entity.setStatus("启用");
        entity.setDedupKey("manual:查询销售额:1");
        when(caseRepository.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(entity));

        String json = service.export(null);

        assertTrue(json.contains("查询销售额"));
        assertTrue(json.startsWith("["));
    }

    @Test
    void resolveCasesPrefersExplicitIdsAndFiltersDisabled() {
        EvalCaseEntity enabled = new EvalCaseEntity();
        enabled.setId("c1");
        enabled.setStatus("启用");
        enabled.setAgentId("agent-1");
        EvalCaseEntity disabled = new EvalCaseEntity();
        disabled.setId("c2");
        disabled.setStatus("停用");
        when(caseRepository.findAllById(List.of("c1", "c2"))).thenReturn(List.of(enabled, disabled));

        List<EvalCaseEntity> resolved = service.resolveCases("agent-1", List.of("c1", "c2"));

        assertEquals(1, resolved.size());
        assertEquals("c1", resolved.get(0).getId());
    }

    @Test
    void resolveCasesFallsBackToEnabledOfAgentPlusShared() {
        EvalCaseEntity mine = new EvalCaseEntity();
        mine.setId("mine");
        mine.setStatus("启用");
        mine.setAgentId("agent-1");
        EvalCaseEntity shared = new EvalCaseEntity();
        shared.setId("shared");
        shared.setStatus("启用");
        EvalCaseEntity other = new EvalCaseEntity();
        other.setId("other");
        other.setStatus("启用");
        other.setAgentId("agent-2");
        when(caseRepository.findByStatus("启用")).thenReturn(List.of(mine, shared, other));

        List<EvalCaseEntity> resolved = service.resolveCases("agent-1", null);

        assertEquals(2, resolved.size());
        assertTrue(resolved.stream().noneMatch(row -> "other".equals(row.getId())));
    }

    @Test
    void deleteKeepsResultsAndAudits() {
        EvalCaseEntity entity = new EvalCaseEntity();
        entity.setId("case-1");
        entity.setName("查询销售额");
        when(caseRepository.findById("case-1")).thenReturn(Optional.of(entity));

        service.delete("case-1");

        verify(caseRepository).delete(entity);
        verify(auditService).success(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void detailOfUnknownCaseRaises404() {
        when(caseRepository.findById("ghost")).thenReturn(Optional.empty());

        BizException error = assertThrows(BizException.class, () -> service.detail("ghost"));

        assertEquals(404, error.getCode());
    }

    @Test
    void casesFiltersByKeywordAndTenant() {
        EvalCaseEntity visible = new EvalCaseEntity();
        visible.setId("v");
        visible.setName("查询销售额");
        visible.setStatus("启用");
        visible.setTenantId("t-1");
        EvalCaseEntity otherTenant = new EvalCaseEntity();
        otherTenant.setId("o");
        otherTenant.setName("查询销售额");
        otherTenant.setStatus("启用");
        otherTenant.setTenantId("t-2");
        when(caseRepository.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(visible, otherTenant));
        when(tenantScope.canAccess("t-1")).thenReturn(true);
        when(tenantScope.canAccess("t-2")).thenReturn(false);
        // 先按状态查出再按租户过滤：仓储返回该状态下全部数据
        when(caseRepository.findByStatusOrderByCreatedAtDesc("启用")).thenReturn(List.of(visible, otherTenant));

        List<EvalDtos.CaseView> views = service.cases(null, "启用", "销售额");

        assertEquals(1, views.size());
        assertEquals("v", views.get(0).id());
        assertNull(views.get(0).agentName());
    }
}

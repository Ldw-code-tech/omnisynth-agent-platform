package com.omnisynth.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.BizException;
import com.omnisynth.engine.ExecutionDtos;
import com.omnisynth.engine.ExecutionService;
import com.omnisynth.mcp.McpDtos;
import com.omnisynth.mcp.McpGatewayService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * T-M3-05：技能执行分派。
 *
 * <p>覆盖三类运行时各自的分派去向、入参契约校验与下架拦截，
 * 确保技能不会绕开既有执行链路另起一套。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SkillExecutionServiceTest {

    @Mock
    private ComponentRepository componentRepository;
    @Mock
    private AtomRuntime atomRuntime;
    @Mock
    private ExecutionService executionService;
    @Mock
    private McpGatewayService mcpGatewayService;

    private SkillExecutionService service;

    /** 记录分派到 MCP 网关时的服务引用，用于验证工具名拆分规则 */
    private final String[] capturedRef = new String[1];

    @BeforeEach
    void setUp() {
        service = new SkillExecutionService(componentRepository, atomRuntime, executionService,
                mcpGatewayService, new ObjectMapper());
    }

    private ComponentEntity skill(String runtime, String target, String status, List<SkillMeta.SkillField> inputs,
                                  List<SkillMeta.SkillField> outputs) {
        SkillMeta meta = new SkillMeta(true, "图表", List.of("画个图"), "用法",
                inputs, outputs, SkillMeta.RuntimeType.valueOf(runtime),
                "ATOM".equals(runtime) ? target : null,
                "WORKFLOW".equals(runtime) ? target : null,
                "TOOL".equals(runtime) ? target : null,
                List.of());
        ComponentEntity entity = new ComponentEntity();
        entity.setId("comp-1");
        entity.setName("图表生成");
        entity.setStatus(status);
        try {
            entity.setSkillMetaJson(new ObjectMapper().writeValueAsString(meta));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        when(componentRepository.findById("comp-1")).thenReturn(Optional.of(entity));
        when(componentRepository.findAll()).thenReturn(List.of(entity));
        return entity;
    }

    private SkillMeta.SkillField field(String name, boolean required) {
        return new SkillMeta.SkillField(name, "string", required, "说明", "示例");
    }

    /* ---------------------------- 分派 ---------------------------- */

    @Test
    @DisplayName("ATOM 技能：分派到 AtomRuntime 并透传输出")
    void dispatchToAtomRuntime() {
        skill("ATOM", "atom-9", "已上架", List.of(field("query", true)), List.of());
        when(atomRuntime.execute(eq("atom-9"), anyMap()))
                .thenReturn(new AtomRuntime.ExecutionResult("atom-9", "制度问答", "知识问答",
                        Map.of("answer", "答案"), 12, "qwen-plus", 1));

        SkillExecutionService.SkillRunResult result = service.execute("comp-1", Map.of("query", "接待标准"));

        assertEquals("答案", result.output().get("answer"));
        assertEquals(SkillMeta.RuntimeType.ATOM, result.runtime());
        assertNull(result.executionId(), "原子技能是同步执行，没有执行 ID");
        assertEquals(0, result.warnings().size(), "原子技能输出与契约一致时不该有告警");
    }

    @Test
    @DisplayName("WORKFLOW 技能：分派到 ExecutionService 并回传执行 ID")
    void dispatchToWorkflow() {
        skill("WORKFLOW", "wf-1", "已上架", List.of(), List.of());
        when(executionService.run(eq("wf-1"), any(ExecutionDtos.RunRequest.class)))
                .thenReturn(new ExecutionDtos.ExecutionDto("exec-1", "wf-1", "周报工作流", "运行中",
                        "运行中", "skill@图表", "tester", null, null, 10, 8, 1, null, null, 0, null,
                        List.of(), null));

        SkillExecutionService.SkillRunResult result = service.execute("comp-1", Map.of());

        assertEquals("exec-1", result.executionId());
        assertEquals("运行中", result.output().get("status"));
        assertEquals(SkillMeta.RuntimeType.WORKFLOW, result.runtime());
    }

    @Test
    @DisplayName("TOOL 技能：服务引用按 # 拆分后分派到 MCP 网关")
    void dispatchToTool() {
        skill("TOOL", "svc-7#web_fetch", "已上架", List.of(), List.of());
        when(mcpGatewayService.invokeByRef(eq("svc-7"), eq("web_fetch"), anyMap()))
                .thenReturn(new McpDtos.InvokeResult("svc-7", "爬虫服务", "web_fetch", "http",
                        true, 88, Map.of("html", "<p/>"), null, "trace-1"));

        SkillExecutionService.SkillRunResult result = service.execute("comp-1", Map.of("url", "https://x"));

        assertEquals("爬虫服务", result.output().get("serviceName"));
        assertNotNull(result.output().get("result"));
    }

    @Test
    @DisplayName("TOOL 技能：未带服务引用时回退内置工具")
    void toolWithoutServiceRefUsesBuiltin() {
        skill("TOOL", "code_run", "已上架", List.of(), List.of());
        when(mcpGatewayService.invokeByRef(anyString(), anyString(), anyMap()))
                .thenAnswer(inv -> {
                    capturedRef[0] = inv.getArgument(0);
                    return new McpDtos.InvokeResult("builtin", "内置工具", "code_run", "local",
                            true, 5, "ok", null, "trace-2");
                });

        service.execute("comp-1", Map.of());

        assertEquals("builtin", capturedRef[0], "未带服务引用时应回退内置工具");
    }

    /* ---------------------------- 校验与拦截 ---------------------------- */

    @Test
    @DisplayName("入参校验：缺必填字段时报 400 并列出字段名，不分派")
    void missingRequiredInputRejected() {
        skill("ATOM", "atom-9", "已上架", List.of(field("query", true), field("kb", true)), List.of());

        BizException e = assertThrows(BizException.class, () -> service.execute("comp-1", Map.of("query", " ")));

        assertEquals(400, e.getCode());
        assertTrue(e.getMessage().contains("query"));
        assertTrue(e.getMessage().contains("kb"));
    }

    @Test
    @DisplayName("非技能组件：拒绝按技能执行")
    void nonSkillComponentRejected() {
        ComponentEntity plain = new ComponentEntity();
        plain.setId("comp-2");
        plain.setName("普通组件");
        when(componentRepository.findById("comp-2")).thenReturn(Optional.of(plain));

        BizException e = assertThrows(BizException.class, () -> service.execute("comp-2", Map.of()));
        assertEquals(400, e.getCode());
        assertTrue(e.getMessage().contains("不是技能形态"));
    }

    @Test
    @DisplayName("已下架技能：拒绝执行")
    void offlineSkillRejected() {
        skill("ATOM", "atom-9", "已下架", List.of(), List.of());

        BizException e = assertThrows(BizException.class, () -> service.execute("comp-1", Map.of()));
        assertEquals(409, e.getCode());
        assertTrue(e.getMessage().contains("已下架"));
    }

    @Test
    @DisplayName("按别名执行：能定位到技能，别名带 @ 也能识别")
    void executeByAliasFindsSkill() {
        skill("ATOM", "atom-9", "已上架", List.of(), List.of());
        when(atomRuntime.execute(eq("atom-9"), anyMap()))
                .thenReturn(new AtomRuntime.ExecutionResult("atom-9", "制度问答", "知识问答",
                        Map.of("answer", "ok"), 1, "m", 0));

        SkillExecutionService.SkillRunResult result = service.executeByAlias("@图表", Map.of());
        assertEquals("图表", result.alias());
    }

    @Test
    @DisplayName("按别名执行：别名不存在报 404")
    void executeByUnknownAliasThrowsNotFound() {
        skill("ATOM", "atom-9", "已上架", List.of(), List.of());

        BizException e = assertThrows(BizException.class, () -> service.executeByAlias("不存在", Map.of()));
        assertEquals(404, e.getCode());
    }

    @Test
    @DisplayName("输出契约：必填输出缺失时给告警但不阻断")
    void missingOutputProducesWarning() {
        skill("ATOM", "atom-9", "已上架", List.of(), List.of(field("url", true)));
        when(atomRuntime.execute(eq("atom-9"), anyMap()))
                .thenReturn(new AtomRuntime.ExecutionResult("atom-9", "画图", "内容生成",
                        new HashMap<>(Map.of("content", "x")), 1, "m", 0));

        SkillExecutionService.SkillRunResult result = service.execute("comp-1", Map.of());

        assertEquals(1, result.warnings().size());
        assertTrue(result.warnings().get(0).contains("url"));
    }

    @Test
    @DisplayName("脏元数据：降级为「非技能」而不是抛 500")
    void corruptMetaDegradesGracefully() {
        ComponentEntity entity = new ComponentEntity();
        entity.setId("comp-3");
        entity.setName("脏数据组件");
        entity.setSkillMetaJson("{not-json");
        when(componentRepository.findById("comp-3")).thenReturn(Optional.of(entity));

        BizException e = assertThrows(BizException.class, () -> service.execute("comp-3", Map.of()));
        assertEquals(400, e.getCode());
    }

    @Test
    @DisplayName("组件不存在：报 404")
    void missingComponentThrowsNotFound() {
        when(componentRepository.findById("comp-x")).thenReturn(Optional.empty());
        BizException e = assertThrows(BizException.class, () -> service.execute("comp-x", Map.of()));
        assertEquals(404, e.getCode());
    }
}

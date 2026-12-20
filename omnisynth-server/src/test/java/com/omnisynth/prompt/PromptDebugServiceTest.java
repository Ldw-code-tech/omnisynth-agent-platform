package com.omnisynth.prompt;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.BizException;
import com.omnisynth.common.TenantScope;
import com.omnisynth.model.ModelDtos;
import com.omnisynth.model.ModelRouterService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 模板调试对比：格数上限、单格失败隔离、保存 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PromptDebugServiceTest {

    @Mock
    private PromptTemplateService templateService;
    @Mock
    private ModelRouterService modelRouterService;
    @Mock
    private PromptDebugRunRepository runRepository;
    @Mock
    private TenantScope tenantScope;
    @Mock
    private AuditService auditService;

    private PromptDebugService service;

    @BeforeEach
    void setUp() {
        service = new PromptDebugService(templateService, modelRouterService, runRepository, tenantScope,
                auditService);
        when(tenantScope.currentTenantId()).thenReturn("t-1");
        when(runRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(runRepository.findByTenantIdOrderByCreatedAtDesc(anyString())).thenReturn(new ArrayList<>());
        when(templateService.resolveRef(anyString())).thenReturn(template("pt-1", "模板A", "你好"));
    }

    @Test
    void compareBuildsCellsForEachTemplateAndModel() {
        when(modelRouterService.chatMessages(any(), any(), any(), anyString(), any(), anyInt(), any(), any()))
                .thenReturn(chat("回答内容", "m1"));
        Map<String, Object> result = service.compare(List.of("pt-1"), List.of("m1"), "问题", Map.of());
        List<?> cells = (List<?>) result.get("cells");
        assertEquals(1, cells.size());
        Map<?, ?> cell = (Map<?, ?>) cells.get(0);
        assertEquals("回答内容", cell.get("output"));
        assertTrue((Boolean) cell.get("ok"));
    }

    @Test
    void compareRejectsEmptyTemplates() {
        BizException ex = assertThrows(BizException.class,
                () -> service.compare(List.of(), List.of("m1"), "问题", Map.of()));
        assertEquals(400, ex.getCode());
    }

    @Test
    void compareRejectsBlankInput() {
        BizException ex = assertThrows(BizException.class,
                () -> service.compare(List.of("pt-1"), List.of("m1"), "  ", Map.of()));
        assertEquals(400, ex.getCode());
    }

    @Test
    void compareRejectsTooManyCells() {
        List<String> templates = List.of("a", "b", "c", "d");
        List<String> models = List.of("m1", "m2", "m3");
        BizException ex = assertThrows(BizException.class,
                () -> service.compare(templates, models, "问题", Map.of()));
        assertEquals(400, ex.getCode());
        assertTrue(ex.getMessage().contains("9"));
    }

    @Test
    void compareReportsMissingVariablePerCell() {
        when(templateService.resolveRef("pt-2")).thenReturn(template("pt-2", "模板B", "你好{{名字}}"));
        Map<String, Object> result = service.compare(List.of("pt-2"), List.of("m1"), "问题", Map.of());
        Map<?, ?> cell = (Map<?, ?>) ((List<?>) result.get("cells")).get(0);
        assertFalse((Boolean) cell.get("ok"));
        assertTrue(String.valueOf(cell.get("output")).contains("缺少变量"));
    }

    @Test
    void compareIsolatesModelFailure() {
        when(modelRouterService.chatMessages(anyString(), any(), any(), anyString(), any(), anyInt(), any(), any()))
                .thenThrow(new IllegalStateException("模型超时"));
        Map<String, Object> result = service.compare(List.of("pt-1"), List.of("m1"), "问题", Map.of());
        Map<?, ?> cell = (Map<?, ?>) ((List<?>) result.get("cells")).get(0);
        assertFalse((Boolean) cell.get("ok"));
        assertTrue(String.valueOf(cell.get("output")).contains("模型超时"));
    }

    @Test
    void compareReportsUnknownTemplate() {
        when(templateService.resolveRef("ghost")).thenReturn(null);
        Map<String, Object> result = service.compare(List.of("ghost"), List.of("m1"), "问题", Map.of());
        Map<?, ?> cell = (Map<?, ?>) ((List<?>) result.get("cells")).get(0);
        assertFalse((Boolean) cell.get("ok"));
        assertTrue(String.valueOf(cell.get("output")).contains("模板不存在"));
    }

    @Test
    void savePersistsRunWithJoinedIds() {
        Map<String, Object> view = service.save("对比1", "问题", "a=1", "结果",
                List.of("pt-1", "pt-2"), List.of("m1"));
        assertEquals("对比1", view.get("title"));
        assertEquals("pt-1,pt-2", view.get("templateIds"));
        verify(auditService).success(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void saveUsesFallbackTitle() {
        Map<String, Object> view = service.save("  ", "问题", null, "结果", List.of("pt-1"), List.of());
        assertEquals("未命名对比", view.get("title"));
    }

    @Test
    void deleteRunRejectsCrossTenant() {
        when(runRepository.findByIdAndTenantId("pdr-x", "t-1")).thenReturn(Optional.empty());
        BizException ex = assertThrows(BizException.class, () -> service.deleteRun("pdr-x"));
        assertEquals(404, ex.getCode());
    }

    @Test
    void listRunsMapsFields() {
        PromptDebugRunEntity entity = new PromptDebugRunEntity();
        entity.setId("pdr-1");
        entity.setTitle("对比");
        when(runRepository.findByTenantIdOrderByCreatedAtDesc("t-1")).thenReturn(List.of(entity));
        assertEquals(1, service.listRuns().size());
    }

    private PromptTemplateEntity template(String id, String name, String content) {
        PromptTemplateEntity entity = new PromptTemplateEntity();
        entity.setId(id);
        entity.setName(name);
        entity.setContent(content);
        entity.setStatus("已发布");
        entity.setVersion("v1.0");
        return entity;
    }

    private ModelDtos.ChatResult chat(String content, String model) {
        return new ModelDtos.ChatResult(model, model, content, "", null, 0L, false, List.of(), List.of());
    }
}

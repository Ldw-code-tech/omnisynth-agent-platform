package com.omnisynth.memory;

import com.omnisynth.common.ApiResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 记忆接口层：请求体解析的口径（缺字段、类型不符时不能 500）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MemoryControllerTest {

    @Mock
    private MemoryService memoryService;
    @Mock
    private MemoryExtractor extractor;

    private MemoryController controller;

    @BeforeEach
    void setUp() {
        controller = new MemoryController(memoryService, extractor);
        when(memoryService.createItem(any(), any(), any(), org.mockito.ArgumentMatchers.anyDouble()))
                .thenReturn(Map.of("id", "mem-1"));
        when(memoryService.updateItem(any(), any(), any(), any(), any())).thenReturn(Map.of("id", "mem-1"));
        when(memoryService.batchConfirm(any(), org.mockito.ArgumentMatchers.anyBoolean()))
                .thenReturn(Map.of("changed", 1));
        when(memoryService.stats()).thenReturn(Map.of("total", 3));
        when(extractor.extract(any())).thenReturn(List.of());
        when(extractor.categories()).thenReturn(List.of("preference", "background", "conclusion", "instruction"));
    }

    @Test
    void createItemDefaultsImportanceWhenMissing() {
        controller.createItem(Map.of("versionId", "mv-1", "category", "preference", "content", "我偏好表格"));

        verify(memoryService).createItem(eq("mv-1"), eq("preference"), eq("我偏好表格"), eq(0.5));
    }

    @Test
    void createItemRejectsNonNumericImportanceByFallingBack() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("versionId", "mv-1");
        body.put("category", "preference");
        body.put("content", "我偏好表格");
        body.put("importance", "高");

        controller.createItem(body);

        verify(memoryService).createItem(eq("mv-1"), eq("preference"), eq("我偏好表格"), eq(0.5));
    }

    @Test
    void updateItemPassesOptionalFieldsAsNull() {
        controller.updateItem("mem-1", Map.of("content", "新内容"));

        verify(memoryService).updateItem("mem-1", null, "新内容", null, null);
    }

    @Test
    void updateItemAcceptsImportanceAndEnabled() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("importance", 0.8);
        body.put("enabled", false);

        controller.updateItem("mem-1", body);

        verify(memoryService).updateItem("mem-1", null, null, 0.8, false);
    }

    @Test
    void batchConfirmDefaultsToAccept() {
        controller.batchConfirm(Map.of("ids", List.of("mem-1")));

        verify(memoryService).batchConfirm(List.of("mem-1"), true);
    }

    @Test
    void batchRejectDropsNonStringIds() {
        controller.batchConfirm(Map.of("ids", List.of("mem-1", 2, "mem-2"), "accept", false));

        verify(memoryService).batchConfirm(List.of("mem-1", "mem-2"), false);
    }

    @Test
    void batchWithNoIdsIsNoop() {
        controller.batchConfirm(Map.of());

        verify(memoryService).batchConfirm(List.of(), true);
    }

    @Test
    void extractReturnsCandidatesWithoutPersisting() {
        when(extractor.extract("我叫张三")).thenReturn(
                List.of(new MemoryExtractor.Candidate("background", "我的名字是 张三", 0.9, "身份信息")));

        ApiResult<Map<String, Object>> result = controller.extract(Map.of("text", "我叫张三"));

        assertTrue(result.data().containsKey("candidates"));
        assertEquals(1, ((List<?>) result.data().get("candidates")).size());
    }

    @Test
    void statsAndCategoriesPassThrough() {
        assertEquals(3, controller.stats().data().get("total"));
        assertEquals(4, controller.categories().data().size());
    }

    @Test
    void forgetEndpointsDelegate() {
        when(memoryService.scanStale()).thenReturn(Map.of("marked", 2));
        when(memoryService.purgeStale()).thenReturn(Map.of("removed", 2));

        assertEquals(2, controller.scanStale().data().get("marked"));
        assertEquals(2, controller.purgeStale().data().get("removed"));
    }

    @Test
    void confirmItemAllowsEmptyBody() {
        when(memoryService.confirmItem("mem-1", null)).thenReturn(Map.of("id", "mem-1"));

        controller.confirmItem("mem-1", null);

        verify(memoryService).confirmItem("mem-1", null);
    }
}

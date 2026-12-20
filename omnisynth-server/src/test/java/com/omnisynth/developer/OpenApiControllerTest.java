package com.omnisynth.developer;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * OpenAPI 规范下发单元测试（T-M11-04）。
 *
 * <p>规范是手工维护的，最容易出的问题是「路径漏写」「引用指向不存在的 Schema」，
 * 因此这里重点校验覆盖范围与引用自洽。</p>
 */
class OpenApiControllerTest {

    private final OpenApiController controller = new OpenApiController();

    @SuppressWarnings("unchecked")
    private Map<String, Object> spec() {
        return controller.spec().data();
    }

    @Test
    void specDeclaresOpenApiVersionAndBearerSecurity() {
        Map<String, Object> spec = spec();
        assertEquals("3.0.3", spec.get("openapi"));
        assertNotNull(spec.get("info"));
        assertNotNull(spec.get("security"));
    }

    @Test
    void specCoversAuthChatTaskFileAndSchedule() {
        @SuppressWarnings("unchecked")
        Map<String, Object> paths = (Map<String, Object>) spec().get("paths");
        assertTrue(paths.containsKey("/auth/login"), "缺少认证接口");
        assertTrue(paths.containsKey("/chat/sessions/{id}/messages"), "缺少对话接口");
        assertTrue(paths.containsKey("/tasks/{taskId}/start"), "缺少任务执行接口");
        assertTrue(paths.containsKey("/workspaces/{workspaceId}/upload"), "缺少文件上传接口");
        assertTrue(paths.containsKey("/dispatch/schedules"), "缺少调度接口");
    }

    @Test
    void everySchemaReferenceResolves() {
        Map<String, Object> spec = spec();
        @SuppressWarnings("unchecked")
        Map<String, Object> components = (Map<String, Object>) spec.get("components");
        @SuppressWarnings("unchecked")
        Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");

        String raw = spec.toString();
        int from = 0;
        int checked = 0;
        while (true) {
            int idx = raw.indexOf("$ref=#/components/schemas/", from);
            if (idx < 0) {
                break;
            }
            int start = idx + "$ref=#/components/schemas/".length();
            int end = start;
            while (end < raw.length() && (Character.isLetterOrDigit(raw.charAt(end)))) {
                end++;
            }
            String name = raw.substring(start, end);
            assertTrue(schemas.containsKey(name), "引用了未定义的 Schema：" + name);
            checked++;
            from = end;
        }
        assertTrue(checked > 0, "规范中应至少包含一处 Schema 引用");
    }

    @Test
    void uploadPathDocumentsMultipartFieldName() {
        Map<String, Object> spec = spec();
        @SuppressWarnings("unchecked")
        Map<String, Object> paths = (Map<String, Object>) spec.get("paths");
        String text = paths.get("/workspaces/{workspaceId}/upload").toString();
        assertTrue(text.contains("files"), "上传接口必须写明 multipart 字段名 files，否则接入方必踩坑");
    }

    @Test
    void specVersionTracksPlatformVersion() {
        @SuppressWarnings("unchecked")
        Map<String, Object> info = (Map<String, Object>) spec().get("info");
        String version = String.valueOf(info.get("version"));
        assertFalse(version.isBlank(), "规范必须声明版本号");
        assertTrue(version.startsWith("2."), "版本号应与平台二期版本口径一致");
    }

    @Test
    void declaredTagsAllUsed() {
        Map<String, Object> spec = spec();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> tags = (List<Map<String, Object>>) spec.get("tags");
        String raw = spec.get("paths").toString();
        for (Map<String, Object> tag : tags) {
            assertTrue(raw.contains(String.valueOf(tag.get("name"))), "标签未被任何接口使用：" + tag.get("name"));
        }
    }
}

package com.omnisynth.developer;

import com.omnisynth.common.ApiResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OpenAPI 规范下发（T-M11-04 / O7）。
 *
 * <p>平台没有引入 springdoc：一期接口已全部落地，再挂自动生成会产出大量
 * 内部管理接口，对第三方没有价值。这里按「对外可用」口径手工维护一份
 * OpenAPI 3.0 文档，覆盖登录、对话、任务、文件、调度五类能力，
 * 文档中心页面直接消费本接口，保证「文档与实现同源」。</p>
 *
 * <p>新增对外接口时需同步修改本类，这是刻意的成本：规范一旦自动生成就容易与
 * 真实鉴权口径脱节。</p>
 */
@RestController
@RequestMapping("/api/v1/openapi")
public class OpenApiController {

    @GetMapping("/spec")
    public ApiResult<Map<String, Object>> spec() {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("openapi", "3.0.3");
        root.put("info", info());
        root.put("servers", List.of(Map.of("url", "/api/v1", "description", "当前平台实例")));
        root.put("security", List.of(Map.of("bearerAuth", List.of())));
        root.put("tags", tags());
        root.put("paths", paths());
        root.put("components", components());
        return ApiResult.ok(root);
    }

    private Map<String, Object> info() {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("title", "万象智合 OmniSynth 开放接口");
        info.put("version", "2.17.0");
        info.put("description", "覆盖身份认证、智能体对话、任务编排、文件中心与调度中心的对外开放接口。"
                + "全部接口以 /api/v1 为前缀，请求与响应均为 UTF-8 JSON。");
        return info;
    }

    private List<Map<String, Object>> tags() {
        return List.of(
                tag("认证", "登录与令牌"),
                tag("对话", "会话与消息"),
                tag("任务", "任务创建、执行与产物"),
                tag("文件", "工作空间文件读写"),
                tag("调度", "定时与事件触发"));
    }

    private Map<String, Object> paths() {
        Map<String, Object> paths = new LinkedHashMap<>();

        // —— 认证 ——
        paths.put("/auth/login", Map.of("post", op("账号密码登录换取 JWT", "认证",
                "返回 accessToken 与用户信息，后续请求在 Authorization 头携带 Bearer Token。",
                Map.of(), null, ref("LoginResult"))));

        // —— 对话 ——
        paths.put("/chat/sessions", Map.of(
                "get", op("会话列表", "对话", "按当前账号返回会话，按更新时间倒序。",
                        Map.of("page", param("query", "页码，从 1 开始", false)),
                        null, arrayOf(ref("SessionView"))),
                "post", op("创建会话", "对话", "绑定智能体后开启一个新会话。",
                        Map.of(), ref("CreateSessionRequest"), ref("SessionView"))));
        paths.put("/chat/sessions/{id}/messages", Map.of("post",
                op("发送消息", "对话", "同步返回本轮回复；流式场景请使用 /chat/stream。",
                        Map.of("id", param("path", "会话 ID", true)),
                        ref("SendMessageRequest"), ref("MessageView"))));
        paths.put("/chat/stream", Map.of("post",
                op("流式对话", "对话", "SSE 流式返回，事件为 text/event-stream，逐段推送增量文本。",
                        Map.of(), ref("SendMessageRequest"), null)));

        // —— 任务 ——
        paths.put("/tasks", Map.of(
                "get", op("任务列表", "任务", "按状态与关键词筛选当前账号可见的任务。",
                        Map.of("status", param("query", "任务状态", false),
                                "kw", param("query", "关键词", false)),
                        null, arrayOf(ref("TaskView"))),
                "post", op("创建任务", "任务", "创建后任务处于待规划状态，需再调用 /tasks/{id}/start 触发执行。",
                        Map.of(), ref("CreateTaskRequest"), ref("TaskView"))));
        paths.put("/tasks/{taskId}/start", Map.of("post",
                op("执行任务", "任务", "启动任务执行；重复调用返回 409，如需重跑请用 /tasks/{taskId}/rerun。",
                        Map.of("taskId", param("path", "任务 ID", true)), null, ref("TaskView"))));
        paths.put("/tasks/{taskId}/artifacts", Map.of("get",
                op("任务产物", "任务", "列出任务产出文件及其下载地址。",
                        Map.of("taskId", param("path", "任务 ID", true)), null, arrayOf(ref("ArtifactView")))));

        // —— 文件 ——
        paths.put("/workspaces/default", Map.of("get",
                op("默认工作空间", "文件", "返回当前账号的默认工作空间，不存在时自动创建。",
                        Map.of(), null, ref("WorkspaceView"))));
        paths.put("/workspaces/{workspaceId}/files", Map.of("get",
                op("目录浏览", "文件", "按 path 参数列出目录内容，缺省为根目录。",
                        Map.of("workspaceId", param("path", "工作空间 ID", true),
                                "path", param("query", "目录路径", false)),
                        null, arrayOf(ref("FileNode")))));
        paths.put("/workspaces/{workspaceId}/upload", Map.of("post",
                op("上传文件", "文件", "multipart/form-data，字段名为 files，支持一次上传多个文件。",
                        Map.of("workspaceId", param("path", "工作空间 ID", true),
                                "path", param("query", "目标目录，缺省为 /", false)),
                        null, arrayOf(ref("FileNode")))));

        // —— 调度 ——
        paths.put("/dispatch/schedules", Map.of("get",
                op("调度清单", "调度", "返回当前账号的定时任务及其下次触发时间。",
                        Map.of(), null, arrayOf(ref("ScheduleView")))));
        paths.put("/dispatch/tasks/{taskId}/schedule", Map.of("put",
                op("设置调度", "调度", "为任务设置 cron 或固定间隔触发；关闭调度请调用 /schedule/toggle。",
                        Map.of("taskId", param("path", "任务 ID", true)),
                        ref("ScheduleRequest"), ref("ScheduleView"))));
        return paths;
    }

    private Map<String, Object> components() {
        Map<String, Object> schemas = new LinkedHashMap<>();
        schemas.put("LoginResult", obj(Map.of(
                "accessToken", str("JWT 令牌"),
                "userId", str("用户 ID"),
                "name", str("显示名"),
                "roles", arrayOf(str("角色编码")))));
        schemas.put("SessionView", obj(Map.of(
                "id", str("会话 ID"), "title", str("会话标题"),
                "agentId", str("绑定智能体"), "updatedAt", str("更新时间"))));
        schemas.put("CreateSessionRequest", obj(Map.of(
                "agentId", str("智能体 ID"), "title", str("会话标题，可空"))));
        schemas.put("SendMessageRequest", obj(Map.of(
                "sessionId", str("会话 ID"), "content", str("消息内容"))));
        schemas.put("MessageView", obj(Map.of(
                "id", str("消息 ID"), "role", str("角色：user / assistant"),
                "content", str("内容"), "createdAt", str("创建时间"))));
        schemas.put("TaskView", obj(Map.of(
                "id", str("任务 ID"), "title", str("任务标题"),
                "status", str("状态"), "progress", Map.of("type", "integer", "description", "进度百分比"))));
        schemas.put("CreateTaskRequest", obj(Map.of(
                "title", str("任务标题"), "goal", str("任务目标"),
                "agentId", str("执行智能体，可空"))));
        schemas.put("ArtifactView", obj(Map.of(
                "name", str("文件名"), "size", Map.of("type", "integer"),
                "downloadUrl", str("下载地址"))));
        schemas.put("WorkspaceView", obj(Map.of(
                "id", str("工作空间 ID"), "name", str("名称"), "rootPath", str("根路径"))));
        schemas.put("FileNode", obj(Map.of(
                "name", str("名称"), "path", str("完整路径"),
                "directory", Map.of("type", "boolean"), "size", Map.of("type", "integer"))));
        schemas.put("ScheduleView", obj(Map.of(
                "taskId", str("任务 ID"), "cron", str("cron 表达式"),
                "enabled", Map.of("type", "boolean"), "nextFireAt", str("下次触发时间"))));
        schemas.put("ScheduleRequest", obj(Map.of(
                "cron", str("cron 表达式，与 intervalMinutes 二选一"),
                "intervalMinutes", Map.of("type", "integer", "description", "固定间隔（分钟）"),
                "enabled", Map.of("type", "boolean"))));

        Map<String, Object> securitySchemes = Map.of(
                "bearerAuth", Map.of("type", "http", "scheme", "bearer", "bearerFormat", "JWT"));

        Map<String, Object> components = new LinkedHashMap<>();
        components.put("schemas", schemas);
        components.put("securitySchemes", securitySchemes);
        return components;
    }

    /* ============================ 组装辅助 ============================ */

    private Map<String, Object> tag(String name, String description) {
        return Map.of("name", name, "description", description);
    }

    /**
     * 构造一个操作对象。
     *
     * @param params   路径/查询参数，值已是参数 Schema
     * @param body     请求体引用，null 表示无请求体
     * @param response 响应数据引用，null 表示无响应体（如 SSE）
     */
    private Map<String, Object> op(String summary, String tag, String description,
                                   Map<String, Object> params, Object body, Object response) {
        Map<String, Object> op = new LinkedHashMap<>();
        op.put("summary", summary);
        op.put("tags", List.of(tag));
        op.put("description", description);
        if (!params.isEmpty()) {
            List<Map<String, Object>> list = new java.util.ArrayList<>();
            params.forEach((name, schema) -> {
                Map<String, Object> p = new LinkedHashMap<>((Map<String, Object>) schema);
                p.put("name", name);
                list.add(p);
            });
            op.put("parameters", list);
        }
        if (body != null) {
            op.put("requestBody", Map.of("required", true,
                    "content", Map.of("application/json", Map.of("schema", body))));
        }
        Map<String, Object> ok = new LinkedHashMap<>();
        ok.put("description", "成功");
        if (response != null) {
            ok.put("content", Map.of("application/json", Map.of("schema", obj(Map.of(
                    "code", Map.of("type", "integer"), "message", Map.of("type", "string"),
                    "data", response)))));
        }
        op.put("responses", Map.of("200", ok));
        return op;
    }

    private Map<String, Object> param(String in, String description, boolean required) {
        return Map.of("in", in, "required", required,
                "schema", Map.of("type", "string"), "description", description);
    }

    private Map<String, Object> ref(String name) {
        return Map.of("$ref", "#/components/schemas/" + name);
    }

    private Map<String, Object> obj(Map<String, Object> props) {
        return Map.of("type", "object", "properties", props);
    }

    private Map<String, Object> str(String description) {
        return Map.of("type", "string", "description", description);
    }

    private Map<String, Object> arrayOf(Object items) {
        return Map.of("type", "array", "items", items);
    }
}

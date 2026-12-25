package com.omnisynth.mcp;

import jakarta.validation.constraints.NotBlank;

import java.util.Map;

/**
 * MCP 网关对外 DTO 集合（P2-C）。
 *
 * <p>服务视图字段与前端 {@code McpService} 保持一致；
 * 凭证引用等敏感信息不会出现在任何响应中。</p>
 */
public final class McpDtos {

    private McpDtos() {
    }

    /** 服务视图 */
    public record ServiceView(
            String id,
            String name,
            String code,
            String system,
            String transport,
            String auth,
            String endpoint,
            String status,
            String owner,
            String description,
            int tools,
            long calls,
            double successRate,
            long p95,
            String updatedAt,
            String healthStatus,
            String lastHealthAt,
            long healthLatency,
            /* ---- T-KB-11 追加：平台内置 / 外部接入 ---- */
            String source
    ) {
    }

    /** 注册服务：只需基础信息，端点与凭证可后续在治理中心完善 */
    public record RegisterRequest(
            @NotBlank(message = "服务名称不能为空") String name,
            String system,
            String transport,
            String auth,
            String endpoint,
            String secretRef,
            String description
    ) {
    }

    /** 更新服务配置：用于接入过程中修改端点、鉴权与描述 */
    public record UpdateRequest(
            String name,
            String system,
            String transport,
            String auth,
            String endpoint,
            String secretRef,
            String description
    ) {
    }

    /** 启停切换 */
    public record StatusRequest(@NotBlank(message = "状态不能为空") String status) {
    }

    /** 手动登记工具：sample 用于推断入参 Schema，也可直接提交 inputSchema */
    public record ToolRequest(
            @NotBlank(message = "工具名称不能为空") String name,
            String description,
            String method,
            String sample,
            String inputSchema,
            Boolean enabled
    ) {
    }

    /** 工具视图 */
    public record ToolView(
            String id,
            String serviceId,
            String name,
            String description,
            String method,
            String inputSchema,
            Object sample,
            boolean enabled
    ) {
    }

    /** 调试 / 工具调用请求 */
    public record InvokeRequest(String tool, Map<String, Object> params) {
    }

    /** 调用结果：result 为工具返回的 JSON 结构 */
    public record InvokeResult(
            String serviceId,
            String serviceName,
            String tool,
            String transport,
            boolean ok,
            long latencyMs,
            Object result,
            String error,
            String traceId
    ) {
    }

    /** 健康检查结果：手动体检与定时巡检共用 */
    public record HealthView(
            String serviceId,
            boolean ok,
            String status,
            long latencyMs,
            String message,
            String checkedAt
    ) {
    }

    /** 网关总览指标 */
    public record StatsView(
            int totalServices,
            int onlineServices,
            int totalTools,
            long totalCalls,
            double avgSuccessRate,
            long avgP95
    ) {
    }
}

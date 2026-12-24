package com.omnisynth.mcp.connector;

import jakarta.validation.constraints.NotBlank;

import java.util.List;

/**
 * 连接器对外 DTO（M8）。
 *
 * <p>所有响应中都不出现明文凭证，仅回传末 4 位掩码。</p>
 */
public final class ConnectorDtos {

    private ConnectorDtos() {
    }

    /** 目录卡片：列表页一次取全，授权状态由当前用户维度聚合 */
    public record ConnectorView(
            String id,
            String code,
            String name,
            String category,
            String vendor,
            String description,
            String logoText,
            String authType,
            boolean builtin,
            String status,
            String serviceId,
            int toolCount,
            String scanResult,
            String scanDetail,
            String authorizeUrl,
            /** 当前用户的授权状态：未授权 / 授权中 / 已授权 / 已失效 / 已撤销 */
            String authStatus,
            /** 已授权账号标识，如「企业微信 · 研发部」 */
            String accountLabel,
            String authorizedAt,
            String expiresAt,
            boolean enabled,
            String mask
    ) {
    }

    /** API Key 授权录入（T-M8-03） */
    public record ApiKeyRequest(
            @NotBlank(message = "API Key 不能为空") String apiKey,
            String accountLabel,
            String scopeType,
            String scopeId
    ) {
    }

    /** OAuth2 发起授权（T-M8-02） */
    public record AuthorizeRequest(String scopeType, String scopeId, String redirectUri) {
    }

    /** 授权发起结果：authorizeUrl 为空表示 IdP 未配置，已降级为 API Key */
    public record AuthorizeResult(
            String connectorId,
            String mode,
            String authorizeUrl,
            String state,
            boolean degraded,
            String message
    ) {
    }

    /** OAuth2 回调（T-M8-02） */
    public record CallbackRequest(
            @NotBlank(message = "state 不能为空") String state,
            String code,
            String error,
            String errorDescription
    ) {
    }

    /** 授权结果视图：自动注册的 MCP 工具一并回传 */
    public record AuthResult(
            String connectorId,
            String status,
            String accountLabel,
            String mask,
            int registeredTools,
            List<String> tools,
            String message
    ) {
    }

    /** 启用开关（T-M8-07） */
    public record ToggleRequest(boolean enabled, String scopeType, String scopeId) {
    }

    /** 安全扫描结果（T-M8-08） */
    public record ScanResult(String connectorId, String result, String detail, int scopesCount) {
    }

    /** 提交上架审核（T-M8-08） */
    public record SubmitRequest(String comment) {
    }

    /** 新建 / 编辑连接器：内置连接器只允许改授权端点与工具模板 */
    public record CreateRequest(
            @NotBlank(message = "连接器编码不能为空") String code,
            @NotBlank(message = "连接器名称不能为空") String name,
            String category,
            String vendor,
            String description,
            String logoText,
            @NotBlank(message = "请选择授权方式") String authType,
            String authorizeUrl,
            String tokenUrl,
            String defaultScopes,
            /** 工具清单模板：每行「工具名|说明|HTTP方法」 */
            String toolTemplate,
            String status
    ) {
    }

    /** 目录统计（O8 开发者生态维度） */
    public record StatsView(int total, int online, int authorized, int builtin, int highRisk) {
    }
}

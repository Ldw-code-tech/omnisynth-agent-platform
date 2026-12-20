package com.omnisynth.mcp.connector;

import com.omnisynth.common.ApiResult;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 应用连接器接口（M8）。
 *
 * <p>连接器本身不承载调用通道：授权成功后工具注册进既有 MCP 网关，
 * 调用仍然走 {@code /api/v1/mcp/services/{id}/invoke}，不存在第二套通道。</p>
 */
@RestController
@RequestMapping("/api/v1/connectors")
public class ConnectorController {

    private final ConnectorService connectorService;

    public ConnectorController(ConnectorService connectorService) {
        this.connectorService = connectorService;
    }

    /** 目录浏览：可按分类筛选与关键字搜索 */
    @GetMapping
    public ApiResult<List<ConnectorDtos.ConnectorView>> list(
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String keyword) {
        return ApiResult.ok(connectorService.list(category, keyword));
    }

    /** 目录统计 */
    @GetMapping("/stats")
    public ApiResult<ConnectorDtos.StatsView> stats() {
        return ApiResult.ok(connectorService.stats());
    }

    /** 连接器详情 */
    @GetMapping("/{id}")
    public ApiResult<ConnectorDtos.ConnectorView> detail(@PathVariable String id) {
        return ApiResult.ok(connectorService.detail(id));
    }

    /** API Key 授权录入（T-M8-03） */
    @PostMapping("/{id}/authorize/apikey")
    public ApiResult<ConnectorDtos.AuthResult> authorizeApiKey(
            @PathVariable String id, @Valid @RequestBody ConnectorDtos.ApiKeyRequest request) {
        return ApiResult.ok(connectorService.authorizeApiKey(id, request));
    }

    /** 发起 OAuth2 授权（T-M8-02）：IdP 未配置时响应 degraded=true，前端引导改用 API Key */
    @PostMapping("/{id}/authorize")
    public ApiResult<ConnectorDtos.AuthorizeResult> authorize(
            @PathVariable String id, @RequestBody(required = false) ConnectorDtos.AuthorizeRequest request) {
        return ApiResult.ok(connectorService.authorize(id, request));
    }

    /** OAuth2 授权回调（T-M8-02） */
    @PostMapping("/authorize/callback")
    public ApiResult<ConnectorDtos.AuthResult> callback(@Valid @RequestBody ConnectorDtos.CallbackRequest request) {
        return ApiResult.ok(connectorService.callback(request));
    }

    /** 启用开关（T-M8-07） */
    @PostMapping("/{id}/toggle")
    public ApiResult<ConnectorDtos.ConnectorView> toggle(
            @PathVariable String id, @RequestBody ConnectorDtos.ToggleRequest request) {
        return ApiResult.ok(connectorService.toggle(id, request));
    }

    /** 安全扫描（T-M8-08） */
    @PostMapping("/{id}/scan")
    public ApiResult<ConnectorDtos.ScanResult> scan(@PathVariable String id) {
        return ApiResult.ok(connectorService.scan(id));
    }

    /** 提交上架审核（T-M8-08）：高风险扫描结论直接拒绝 */
    @PostMapping("/{id}/submit")
    public ApiResult<ConnectorDtos.ScanResult> submit(@PathVariable String id) {
        return ApiResult.ok(connectorService.submit(id));
    }
}

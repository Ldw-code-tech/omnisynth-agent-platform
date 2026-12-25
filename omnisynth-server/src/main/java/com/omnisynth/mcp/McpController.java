package com.omnisynth.mcp;

import com.omnisynth.common.ActorContext;
import com.omnisynth.common.ApiResult;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * MCP 网关接口（P2-C）。
 *
 * <p>调试台调用允许「调试中」服务；工作流运行由引擎直接调用网关服务，
 * 只允许「已上架」服务，两条路径的安全口径不同，故在服务层区分。</p>
 */
@RestController
@RequestMapping("/api/v1/mcp")
public class McpController {

    private final McpGatewayService gatewayService;

    private final com.omnisynth.developer.DeveloperService developerService;

    public McpController(McpGatewayService gatewayService,
                         com.omnisynth.developer.DeveloperService developerService) {
        this.gatewayService = gatewayService;
        this.developerService = developerService;
    }

    /** 服务清单 */
    @GetMapping("/services")
    public ApiResult<List<McpDtos.ServiceView>> list() {
        return ApiResult.ok(gatewayService.listServices());
    }

    /** 注册服务 */
    @PostMapping("/services")
    public ApiResult<McpDtos.ServiceView> register(@Valid @RequestBody McpDtos.RegisterRequest request) {
        return ApiResult.ok(gatewayService.register(request));
    }

    /** 服务详情 */
    @GetMapping("/services/{id}")
    public ApiResult<McpDtos.ServiceView> detail(@PathVariable String id) {
        return ApiResult.ok(gatewayService.detail(id));
    }

    /** 更新服务配置 */
    @PutMapping("/services/{id}")
    public ApiResult<McpDtos.ServiceView> update(@PathVariable String id,
                                                 @RequestBody McpDtos.UpdateRequest request) {
        return ApiResult.ok(gatewayService.update(id, request));
    }

    /** 删除服务：已上架服务需先下架，避免工作流引用失效 */
    @DeleteMapping("/services/{id}")
    public ApiResult<List<McpDtos.ServiceView>> delete(@PathVariable String id) {
        return ApiResult.ok(gatewayService.delete(id));
    }

    /** 启停服务：status 取 已上架 / 调试中 / 已下架 */
    @PostMapping("/services/{id}/status")
    public ApiResult<McpDtos.ServiceView> updateStatus(@PathVariable String id,
                                                       @Valid @RequestBody McpDtos.StatusRequest request) {
        return ApiResult.ok(gatewayService.updateStatus(id, request.status()));
    }

    /** 工具清单 */
    @GetMapping("/services/{id}/tools")
    public ApiResult<List<McpDtos.ToolView>> tools(@PathVariable String id) {
        return ApiResult.ok(gatewayService.listTools(id));
    }

    /** 手动登记工具 */
    @PostMapping("/services/{id}/tools")
    public ApiResult<McpDtos.ToolView> addTool(@PathVariable String id,
                                               @Valid @RequestBody McpDtos.ToolRequest request) {
        return ApiResult.ok(gatewayService.addTool(id, request));
    }

    /** 编辑工具定义 */
    @PutMapping("/services/{id}/tools/{toolId}")
    public ApiResult<McpDtos.ToolView> updateTool(@PathVariable String id, @PathVariable String toolId,
                                                  @RequestBody McpDtos.ToolRequest request) {
        return ApiResult.ok(gatewayService.updateTool(id, toolId, request));
    }

    /** 删除工具定义 */
    @DeleteMapping("/services/{id}/tools/{toolId}")
    public ApiResult<List<McpDtos.ToolView>> deleteTool(@PathVariable String id, @PathVariable String toolId) {
        return ApiResult.ok(gatewayService.deleteTool(id, toolId));
    }

    /** 从真实 MCP 服务端同步 tools/list */
    @PostMapping("/services/{id}/tools/sync")
    public ApiResult<List<McpDtos.ToolView>> syncTools(@PathVariable String id) {
        return ApiResult.ok(gatewayService.syncTools(id));
    }

    /**
     * 调试台 / 外部应用调用。
     *
     * <p>携带 {@code X-App-Key} 时先校验开发者密钥并计入月度用量，
     * 未携带则按平台登录态调用，保持控制台调试不受影响。</p>
     */
    @PostMapping("/services/{id}/invoke")
    public ApiResult<McpDtos.InvokeResult> invoke(
            @PathVariable String id,
            @RequestBody McpDtos.InvokeRequest request,
            @org.springframework.web.bind.annotation.RequestHeader(
                    value = "X-App-Key", required = false) String appKey) {
        if (appKey != null && !appKey.isBlank()) {
            var verified = developerService.verify(appKey);
            McpDtos.InvokeResult result = gatewayService.invoke(id, request, true);
            developerService.recordUsage(verified.app().getId(), verified.key().getId(), 0);
            return ApiResult.ok(result);
        }
        return ApiResult.ok(gatewayService.invoke(id, request, true));
    }

    /**
     * 平台 MCP 端点（T-KB-11）：外部 IDE / Agent 以 Streamable HTTP 方式接入。
     *
     * <p>请求体为标准 JSON-RPC 2.0（initialize / tools/list / tools/call）。
     * 鉴权支持两种方式：平台登录令牌（Authorization: Bearer）或开发者
     * {@code X-App-Key}；后者由本接口校验并计入月度用量，调用统一进入 MCP 调用审计。</p>
     */
    @PostMapping("/services/{id}/rpc")
    public Map<String, Object> rpc(
            @PathVariable String id,
            @RequestBody Map<String, Object> body,
            @org.springframework.web.bind.annotation.RequestHeader(
                    value = "X-App-Key", required = false) String appKey) {
        if (appKey != null && !appKey.isBlank()) {
            var verified = developerService.verify(appKey);
            // 以应用身份执行，审计与配额按应用留痕，而不是冒用登录用户
            ActorContext.set(verified.app().getName());
            Map<String, Object> response = gatewayService.handleRpc(id, body);
            developerService.recordUsage(verified.app().getId(), verified.key().getId(), 0);
            return response;
        }
        return gatewayService.handleRpc(id, body);
    }

    /** 手动体检：验证端点连通性并回写健康状态 */
    @PostMapping("/services/{id}/health")
    public ApiResult<McpDtos.HealthView> health(@PathVariable String id) {
        return ApiResult.ok(gatewayService.checkHealth(id));
    }

    /** 网关总览指标 */
    @GetMapping("/stats")
    public ApiResult<McpDtos.StatsView> stats() {
        return ApiResult.ok(gatewayService.stats());
    }
}

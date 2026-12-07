package com.omnisynth.mcp;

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

    public McpController(McpGatewayService gatewayService) {
        this.gatewayService = gatewayService;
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

    /** 从真实 MCP 服务端同步 tools/list */
    @PostMapping("/services/{id}/tools/sync")
    public ApiResult<List<McpDtos.ToolView>> syncTools(@PathVariable String id) {
        return ApiResult.ok(gatewayService.syncTools(id));
    }

    /** 调试台调用 */
    @PostMapping("/services/{id}/invoke")
    public ApiResult<McpDtos.InvokeResult> invoke(@PathVariable String id,
                                                  @RequestBody McpDtos.InvokeRequest request) {
        return ApiResult.ok(gatewayService.invoke(id, request, true));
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

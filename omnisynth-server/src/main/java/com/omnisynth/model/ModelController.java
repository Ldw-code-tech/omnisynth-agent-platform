package com.omnisynth.model;

import com.omnisynth.common.ApiResult;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 模型路由接口（P2-D）。
 *
 * <p>模型管理页与工作流调试共用：台账、启停、接入测试、试跑与指标统计。
 * 试跑支持携带知识库 ID，用于验证「模型 + 知识检索」的 RAG 链路。</p>
 */
@RestController
@RequestMapping("/api/v1/models")
public class ModelController {

    private final ModelRouterService routerService;

    public ModelController(ModelRouterService routerService) {
        this.routerService = routerService;
    }

    /** 模型清单（按优先级升序） */
    @GetMapping
    public ApiResult<List<ModelDtos.ModelView>> list() {
        return ApiResult.ok(routerService.list());
    }

    /** 接入自定义模型：地址 + 模型 ID + 密钥，密钥加密落库 */
    @PostMapping
    public ApiResult<ModelDtos.ModelView> create(@RequestBody ModelDtos.ModelCreateRequest request) {
        return ApiResult.ok(routerService.create(request));
    }

    /** 修改已接入模型配置：字段级增量更新，apiKey 留空沿用原密钥 */
    @PutMapping("/{id}")
    public ApiResult<ModelDtos.ModelView> update(@PathVariable String id,
                                                 @RequestBody ModelDtos.ModelUpdateRequest request) {
        return ApiResult.ok(routerService.update(id, request));
    }

    /** 接入前连通性测试 */
    @PostMapping("/connection-test")
    public ApiResult<ModelDtos.ConnectionResult> connectionTest(
            @RequestBody ModelDtos.ModelConnectionRequest request) {
        return ApiResult.ok(routerService.testConnection(request));
    }

    /** 删除模型：平台内置与自定义模型均可移除 */
    @DeleteMapping("/{id}")
    public ApiResult<List<ModelDtos.ModelView>> delete(@PathVariable String id) {
        return ApiResult.ok(routerService.delete(id));
    }

    /** 批量删除模型 */
    @PostMapping("/batch-delete")
    public ApiResult<List<ModelDtos.ModelView>> batchDelete(@RequestBody ModelDtos.BatchDeleteRequest request) {
        return ApiResult.ok(routerService.deleteBatch(request.ids()));
    }

    /** 启用 / 禁用模型 */
    @PostMapping("/{id}/toggle")
    public ApiResult<List<ModelDtos.ModelView>> toggle(@PathVariable String id) {
        return ApiResult.ok(routerService.toggle(id));
    }

    /** 接入测试：检查 LiteLLM 连通性 */
    @PostMapping("/ping")
    public ApiResult<ModelDtos.PingResult> ping() {
        return ApiResult.ok(routerService.ping());
    }

    /** 试跑：可指定模型、提示、知识库与 TopK */
    @PostMapping("/test")
    public ApiResult<ModelDtos.ChatResult> test(@RequestBody ModelDtos.ChatRequest request) {
        return ApiResult.ok(routerService.test(request));
    }

    /** 路由总览指标 */
    @GetMapping("/stats")
    public ApiResult<ModelDtos.StatsView> stats() {
        return ApiResult.ok(routerService.stats());
    }

    /** Token 用量：按模型统计配额、已用与费用 */
    @GetMapping("/usage")
    public ApiResult<List<ModelDtos.ModelUsageView>> usage() {
        return ApiResult.ok(routerService.usage());
    }

    /** 成本报表：按模型汇总 Token 与费用 */
    @GetMapping("/cost-report")
    public ApiResult<ModelDtos.CostReportView> costReport() {
        return ApiResult.ok(routerService.costReport());
    }

    /** 调整 Token 配额，0 表示不限制 */
    @PostMapping("/{id}/quota")
    public ApiResult<ModelDtos.ModelUsageView> quota(@PathVariable String id,
                                                     @RequestBody ModelDtos.QuotaRequest request) {
        return ApiResult.ok(routerService.updateQuota(id, request.tokenQuota() == null ? 0 : request.tokenQuota()));
    }
}

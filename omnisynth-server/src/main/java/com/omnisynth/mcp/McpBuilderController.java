package com.omnisynth.mcp;

import com.omnisynth.common.ApiResult;
import com.omnisynth.mcp.McpBuilderDtos.EvaluationResult;
import com.omnisynth.mcp.McpBuilderDtos.GenerateResult;
import com.omnisynth.mcp.McpBuilderDtos.ProjectRequest;
import com.omnisynth.mcp.McpBuilderDtos.ProjectView;
import com.omnisynth.mcp.McpBuilderDtos.RegisterGatewayRequest;
import com.omnisynth.mcp.McpBuilderDtos.RegisterResult;
import com.omnisynth.mcp.McpBuilderDtos.ReviewResult;
import jakarta.validation.Valid;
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
 * MCP Server 构建器接口。
 *
 * <p>与现有网关接口同属 MCP 模块，但职责不同：网关负责运行时调用，
 * 构建器负责按 mcp-builder 方法论定义、评审和生成 Server。</p>
 */
@RestController
@RequestMapping("/api/v1/mcp/builder")
public class McpBuilderController {

    private final McpBuilderService service;

    public McpBuilderController(McpBuilderService service) {
        this.service = service;
    }

    /** 项目清单 */
    @GetMapping("/projects")
    public ApiResult<List<ProjectView>> list() {
        return ApiResult.ok(service.listProjects());
    }

    /** 新建项目 */
    @PostMapping("/projects")
    public ApiResult<ProjectView> create(@Valid @RequestBody ProjectRequest request) {
        return ApiResult.ok(service.create(request));
    }

    /** 项目详情 */
    @GetMapping("/projects/{id}")
    public ApiResult<ProjectView> detail(@PathVariable String id) {
        return ApiResult.ok(service.detail(id));
    }

    /** 更新工具定义与配置 */
    @PutMapping("/projects/{id}")
    public ApiResult<ProjectView> update(@PathVariable String id, @RequestBody ProjectRequest request) {
        return ApiResult.ok(service.update(id, request));
    }

    /** 删除项目 */
    @DeleteMapping("/projects/{id}")
    public ApiResult<List<ProjectView>> delete(@PathVariable String id) {
        return ApiResult.ok(service.delete(id));
    }

    /** Phase 3：按质量清单评审 */
    @PostMapping("/projects/{id}/review")
    public ApiResult<ReviewResult> review(@PathVariable String id) {
        return ApiResult.ok(service.review(id));
    }

    /** Phase 2：生成 TS/Python 脚手架文件 */
    @PostMapping("/projects/{id}/generate")
    public ApiResult<GenerateResult> generate(@PathVariable String id) {
        return ApiResult.ok(service.generate(id));
    }

    /** Phase 4：生成评估集 XML */
    @PostMapping("/projects/{id}/evaluation")
    public ApiResult<EvaluationResult> evaluation(@PathVariable String id) {
        return ApiResult.ok(service.evaluation(id));
    }

    /** 评审通过后一键注册到运行时网关 */
    @PostMapping("/projects/{id}/register")
    public ApiResult<RegisterResult> register(@PathVariable String id,
                                              @Valid @RequestBody RegisterGatewayRequest request) {
        return ApiResult.ok(service.register(id, request));
    }
}

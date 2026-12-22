package com.omnisynth.workflow;

import com.omnisynth.common.ApiResult;
import com.omnisynth.workflow.dto.WorkflowCardDto;
import com.omnisynth.workflow.dto.WorkflowDetailDto;
import com.omnisynth.workflow.dto.WorkflowRequests;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 工作流管理与 DSL 接口。
 *
 * <p>路径约定与前端 {@code src/api} 契约一致，前端把 Mock 函数替换为 HTTP 时无需改页面。</p>
 */
@RestController
@RequestMapping("/api/v1/workflows")
public class WorkflowController {

    private final WorkflowService workflowService;
    private final WorkflowGeneratorService workflowGeneratorService;

    public WorkflowController(WorkflowService workflowService,
                              WorkflowGeneratorService workflowGeneratorService) {
        this.workflowService = workflowService;
        this.workflowGeneratorService = workflowGeneratorService;
    }

    /** 工作流列表：支持状态、业务域与关键词筛选 */
    @GetMapping
    public ApiResult<List<WorkflowCardDto>> list(@RequestParam(required = false) String status,
                                                 @RequestParam(required = false) String domain,
                                                 @RequestParam(required = false) String kw) {
        return ApiResult.ok(workflowService.list(status, domain, kw));
    }

    /** 工作流详情：卡片 + 画布 DSL + 版本链 */
    @GetMapping("/{id}")
    public ApiResult<WorkflowDetailDto> detail(@PathVariable String id) {
        return ApiResult.ok(workflowService.detail(id));
    }

    /** 新建工作流：生成「触发器 → 输出」初始骨架 */
    @PostMapping
    public ApiResult<WorkflowCardDto> create(@Valid @RequestBody WorkflowRequests.CreateRequest request) {
        return ApiResult.ok(workflowService.create(request));
    }

    /**
     * 自主规划：把一句业务目标生成为可编辑的工作流 DAG。
     *
     * <p>只返回预览稿，不落库；用户在工作流弹窗确认后再走创建与保存接口，
     * 避免模型产出直接污染流程库。</p>
     */
    @PostMapping("/generate")
    public ApiResult<GenerateView> generate(@RequestBody WorkflowRequests.GenerateRequest request) {
        WorkflowGeneratorService.Result result = workflowGeneratorService.generate(
                request.goal(), request.name(), request.modelId(), request.maxNodes());
        WorkflowDsl.ValidationResult v = result.validation();
        return ApiResult.ok(new GenerateView(result.dsl(), v.executionOrder(), v.nodeCount(),
                v.edgeCount(), v.warnings(), result.tokens()));
    }

    /** 生成结果视图：DSL + 执行顺序 + 规模 + 告警，供前端预览卡片展示 */
    public record GenerateView(WorkflowDsl dsl, List<String> executionOrder, int nodeCount,
                               int edgeCount, List<String> warnings, long tokens) {
    }

    /** 保存画布：newVersion=true 时同时写入版本链 */
    @PutMapping("/{id}")
    public ApiResult<WorkflowDetailDto> save(@PathVariable String id,
                                             @Valid @RequestBody WorkflowRequests.SaveRequest request) {
        return ApiResult.ok(workflowService.save(id, request));
    }

    /** 提交审核：进入待审核并生成审批单 */
    @PostMapping("/{id}/submit")
    public ApiResult<WorkflowCardDto> submit(@PathVariable String id) {
        return ApiResult.ok(workflowService.submitReview(id));
    }

    /** 发布上线：审批通过进入灰度后全量发布 */
    @PostMapping("/{id}/publish")
    public ApiResult<WorkflowCardDto> publish(@PathVariable String id) {
        return ApiResult.ok(workflowService.publish(id));
    }

    /** 下线：停止对外提供服务 */
    @PostMapping("/{id}/offline")
    public ApiResult<WorkflowCardDto> offline(@PathVariable String id) {
        return ApiResult.ok(workflowService.offline(id));
    }

    /** DSL 预校验：不落库，返回错误、警告、节点数与拓扑顺序 */
    @PostMapping("/validate")
    public ApiResult<WorkflowDsl.ValidationResult> validate(@RequestBody WorkflowRequests.ValidateRequest request) {
        return ApiResult.ok(workflowService.validate(request.dsl()));
    }

    /** 指定版本快照：完整节点与连线 */
    @GetMapping("/{id}/versions/{version}")
    public ApiResult<WorkflowDetailDto.VersionSnapshot> version(@PathVariable String id,
                                                                @PathVariable String version) {
        return ApiResult.ok(workflowService.version(id, version));
    }

    /** 版本对比：left / right 为版本号 */
    @GetMapping("/{id}/versions/compare")
    public ApiResult<WorkflowDetailDto.VersionDiff> compare(@PathVariable String id,
                                                            @RequestParam String left,
                                                            @RequestParam String right) {
        return ApiResult.ok(workflowService.compare(id, left, right));
    }

    /** 版本回滚：恢复历史快照并生成新版本 */
    @PostMapping("/{id}/versions/{version}/rollback")
    public ApiResult<WorkflowDetailDto> rollback(@PathVariable String id, @PathVariable String version) {
        return ApiResult.ok(workflowService.rollback(id, version));
    }
}

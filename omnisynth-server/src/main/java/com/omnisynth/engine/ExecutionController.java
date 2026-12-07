package com.omnisynth.engine;

import com.omnisynth.common.ActorContext;
import com.omnisynth.common.ApiResult;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

/**
 * 运行引擎接口（P2-A）。
 *
 * <p>发起 → 订阅事件 → 人工确认 → 断点续跑 → 取消，构成完整运行闭环。
 * SSE 接口不包 ApiResult，直接返回事件流。</p>
 */
@RestController
@RequestMapping("/api/v1")
public class ExecutionController {

    private final ExecutionService executionService;

    public ExecutionController(ExecutionService executionService) {
        this.executionService = executionService;
    }

    /** 发起已保存的工作流 */
    @PostMapping("/workflows/{workflowId}/run")
    public ApiResult<ExecutionDtos.ExecutionDto> run(@PathVariable String workflowId,
                                                     @RequestBody(required = false) ExecutionDtos.RunRequest request) {
        return ApiResult.ok(executionService.run(workflowId, request));
    }

    /** 编辑器内联试运行：直接提交画布 DSL */
    @PostMapping("/workflows/run-inline")
    public ApiResult<ExecutionDtos.ExecutionDto> runInline(
            @Valid @RequestBody ExecutionDtos.InlineRunRequest request) {
        return ApiResult.ok(executionService.runInline(request));
    }

    /** 执行列表：支持按工作流 / 状态 / 只看我的 过滤 */
    @GetMapping("/executions")
    public ApiResult<List<ExecutionDtos.ExecutionDto>> list(
            @RequestParam(required = false) String workflowId,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "false") boolean mine) {
        return ApiResult.ok(executionService.list(workflowId, status, mine, ActorContext.get()));
    }

    /** 执行详情（轮询兜底 + 刷新页面恢复） */
    @GetMapping("/executions/{id}")
    public ApiResult<ExecutionDtos.ExecutionDto> detail(@PathVariable String id) {
        return ApiResult.ok(executionService.detail(id));
    }

    /** 执行回放：冻结的 DSL 快照 + 按序节点轨迹 */
    @GetMapping("/executions/{id}/replay")
    public ApiResult<ExecutionDtos.ReplayView> replay(@PathVariable String id) {
        return ApiResult.ok(executionService.replay(id));
    }

    /** 执行事件流：node / hitl / snapshot / done 四类事件 */
    @GetMapping(value = "/executions/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@PathVariable String id) {
        return executionService.subscribe(id);
    }

    /** 人工确认决策：approved=true 继续，false 终止 */
    @PostMapping("/executions/{id}/resume")
    public ApiResult<ExecutionDtos.ExecutionDto> resume(@PathVariable String id,
                                                        @RequestBody ExecutionDtos.ResumeRequest request) {
        return ApiResult.ok(executionService.resume(id, request));
    }

    /** 取消执行 */
    @PostMapping("/executions/{id}/cancel")
    public ApiResult<ExecutionDtos.ExecutionDto> cancel(@PathVariable String id) {
        return ApiResult.ok(executionService.cancel(id));
    }

    /** 我的待确认列表 */
    @GetMapping("/hitl/tasks")
    public ApiResult<List<ExecutionDtos.HitlDto>> pendingHitl() {
        return ApiResult.ok(executionService.pendingHitl());
    }

    /** 按待办 ID 处理人工确认 */
    @PostMapping("/hitl/tasks/{taskId}/decide")
    public ApiResult<ExecutionDtos.ExecutionDto> decide(@PathVariable String taskId,
                                                        @RequestBody ExecutionDtos.ResumeRequest request) {
        return ApiResult.ok(executionService.decideHitlTask(taskId, request));
    }
}

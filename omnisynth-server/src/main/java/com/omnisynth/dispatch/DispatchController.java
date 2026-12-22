package com.omnisynth.dispatch;

import com.omnisynth.common.ApiResult;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

/**
 * 智能体调度中心 REST 接口。
 *
 * <p>覆盖广场选人、项目组协作、任务派发与流转、工作流节点级调度全链路。
 * 所有接口经 AuthInterceptor 注入用户与租户上下文，禁止跨租户访问。</p>
 */
@RestController
@RequestMapping("/api/v1/dispatch")
public class DispatchController {

    private final DispatchService dispatchService;
    private final DispatchExecutionService executionService;
    private final DispatchEventPublisher eventPublisher;
    private final DispatchAgentRuntime runtime;

    public DispatchController(DispatchService dispatchService,
                              DispatchExecutionService executionService,
                              DispatchEventPublisher eventPublisher,
                              DispatchAgentRuntime runtime) {
        this.dispatchService = dispatchService;
        this.executionService = executionService;
        this.eventPublisher = eventPublisher;
        this.runtime = runtime;
    }

    /** 广场可调度智能体：仅已上线 */
    @GetMapping("/agents")
    public ApiResult<List<DispatchDtos.AgentOption>> agents() {
        return ApiResult.ok(dispatchService.listDispatchableAgents());
    }

    /* ---------------- 项目与成员 ---------------- */

    @PostMapping("/projects")
    public ApiResult<DispatchDtos.ProjectView> createProject(
            @Valid @RequestBody DispatchDtos.SaveProjectRequest request) {
        return ApiResult.ok(dispatchService.createProject(request));
    }

    @GetMapping("/projects")
    public ApiResult<List<DispatchDtos.ProjectView>> projects() {
        return ApiResult.ok(dispatchService.listProjects());
    }

    @GetMapping("/projects/{projectId}")
    public ApiResult<DispatchDtos.ProjectView> project(@PathVariable String projectId) {
        return ApiResult.ok(dispatchService.getProject(projectId));
    }

    @PutMapping("/projects/{projectId}")
    public ApiResult<DispatchDtos.ProjectView> updateProject(
            @PathVariable String projectId,
            @Valid @RequestBody DispatchDtos.SaveProjectRequest request) {
        return ApiResult.ok(dispatchService.updateProject(projectId, request));
    }

    @DeleteMapping("/projects/{projectId}")
    public ApiResult<Void> deleteProject(@PathVariable String projectId) {
        dispatchService.deleteProject(projectId);
        return ApiResult.ok(null);
    }

    @GetMapping("/projects/{projectId}/members")
    public ApiResult<List<DispatchDtos.MemberView>> members(@PathVariable String projectId) {
        return ApiResult.ok(dispatchService.listMembers(projectId));
    }

    @PutMapping("/projects/{projectId}/members")
    public ApiResult<List<DispatchDtos.MemberView>> saveMembers(
            @PathVariable String projectId,
            @Valid @RequestBody DispatchDtos.SaveMembersRequest request) {
        return ApiResult.ok(dispatchService.saveMembers(projectId, request));
    }

    /* ---------------- 项目智能体池 ---------------- */

    @GetMapping("/projects/{projectId}/agents")
    public ApiResult<List<DispatchDtos.ProjectAgentView>> projectAgents(@PathVariable String projectId) {
        return ApiResult.ok(dispatchService.listAgents(projectId));
    }

    @PostMapping("/projects/{projectId}/agents")
    public ApiResult<List<DispatchDtos.ProjectAgentView>> addAgent(
            @PathVariable String projectId,
            @Valid @RequestBody DispatchDtos.AddAgentRequest request) {
        return ApiResult.ok(dispatchService.addAgent(projectId, request));
    }

    @DeleteMapping("/projects/{projectId}/agents/{agentId}")
    public ApiResult<List<DispatchDtos.ProjectAgentView>> removeAgent(
            @PathVariable String projectId, @PathVariable String agentId) {
        return ApiResult.ok(dispatchService.removeAgent(projectId, agentId));
    }

    /** 目标阶段验收：必须带证据 */
    @PostMapping("/projects/{projectId}/goals/stages/accept")
    public ApiResult<DispatchDtos.ProjectView> acceptStage(
            @PathVariable String projectId,
            @Valid @RequestBody DispatchDtos.AcceptStageRequest request) {
        return ApiResult.ok(dispatchService.acceptStage(projectId, request));
    }

    /* ---------------- 任务与沟通 ---------------- */

    /** 任务载荷 AI 解析：自然语言描述 → 已接入大模型 → 结构化 JSON 载荷 */
    @PostMapping("/tasks/parse-payload")
    public ApiResult<DispatchDtos.PayloadParseResult> parsePayload(
            @Valid @RequestBody DispatchDtos.ParsePayloadRequest request) {
        return ApiResult.ok(dispatchService.parsePayload(request));
    }

    @PostMapping("/projects/{projectId}/tasks")
    public ApiResult<DispatchDtos.TaskView> createTask(
            @PathVariable String projectId,
            @Valid @RequestBody DispatchDtos.CreateTaskRequest request) {
        return ApiResult.ok(dispatchService.createTask(projectId, request));
    }

    @GetMapping("/projects/{projectId}/tasks")
    public ApiResult<List<DispatchDtos.TaskView>> tasks(@PathVariable String projectId) {
        return ApiResult.ok(dispatchService.listTasks(projectId));
    }

    @GetMapping("/tasks/{taskId}")
    public ApiResult<DispatchDtos.TaskView> task(@PathVariable String taskId) {
        return ApiResult.ok(dispatchService.getTask(taskId));
    }

    @PutMapping("/tasks/{taskId}/transition")
    public ApiResult<DispatchDtos.TaskView> transition(
            @PathVariable String taskId,
            @Valid @RequestBody DispatchDtos.TransitionRequest request) {
        return ApiResult.ok(dispatchService.transition(taskId, request));
    }

    @PostMapping("/tasks/{taskId}/delegate")
    public ApiResult<DispatchDtos.TaskView> delegate(
            @PathVariable String taskId,
            @Valid @RequestBody DispatchDtos.DelegateRequest request) {
        return ApiResult.ok(dispatchService.delegate(taskId, request));
    }

    @PostMapping("/tasks/{taskId}/comment")
    public ApiResult<DispatchDtos.EventView> comment(
            @PathVariable String taskId,
            @Valid @RequestBody DispatchDtos.CommentRequest request) {
        return ApiResult.ok(dispatchService.comment(taskId, request));
    }

    @GetMapping("/tasks/{taskId}/events")
    public ApiResult<List<DispatchDtos.EventView>> events(@PathVariable String taskId) {
        return ApiResult.ok(dispatchService.events(taskId));
    }

    /** SSE 时间线：新建连接后前端仍先拉一次 events 快照，避免漏事件 */
    @GetMapping("/tasks/{taskId}/events/stream")
    public SseEmitter eventStream(@PathVariable String taskId) {
        // 校验权限后再建立连接，避免越权订阅
        dispatchService.getTask(taskId);
        return eventPublisher.subscribe(taskId);
    }

    @PostMapping("/tasks/{taskId}/accept")
    public ApiResult<DispatchDtos.TaskView> acceptTask(
            @PathVariable String taskId,
            @Valid @RequestBody DispatchDtos.AcceptTaskRequest request) {
        return ApiResult.ok(dispatchService.acceptTask(taskId, request));
    }

    /* ---------------- 工作流节点级调度 ---------------- */

    @PutMapping("/projects/{projectId}/node-bindings")
    public ApiResult<List<DispatchDtos.NodeBindingView>> saveNodeBindings(
            @PathVariable String projectId,
            @Valid @RequestBody DispatchDtos.SaveNodeBindingsRequest request) {
        return ApiResult.ok(dispatchService.saveNodeBindings(projectId, request));
    }

    @GetMapping("/projects/{projectId}/node-bindings")
    public ApiResult<List<DispatchDtos.NodeBindingView>> nodeBindings(
            @PathVariable String projectId,
            @RequestParam(required = false) String workflowId) {
        return ApiResult.ok(dispatchService.listNodeBindings(projectId, workflowId));
    }

    /** 真实执行：ROLE 调 ChatService，DAG 调 ExecutionService */
    @PostMapping("/tasks/{taskId}/run")
    public ApiResult<DispatchDtos.RunResult> run(@PathVariable String taskId) {
        return ApiResult.ok(executionService.run(taskId));
    }

    /* ---------------- T-M14：多智能体自主委派 ---------------- */

    /** 启动多智能体运行：群内自由分工或主控派活 */
    @PostMapping("/tasks/{taskId}/run-group")
    public ApiResult<DispatchDtos.RunView> runGroup(
            @PathVariable String taskId,
            @RequestBody(required = false) DispatchDtos.StartRunRequest request) {
        String mode = request == null ? null : request.mode();
        String rootAgentId = request == null ? null : request.rootAgentId();
        DispatchRunEntity run = runtime.start(taskId, mode, rootAgentId);
        return ApiResult.ok(runtime.run(run.getId()));
    }

    @GetMapping("/runs/{runId}")
    public ApiResult<DispatchDtos.RunView> runDetail(@PathVariable String runId) {
        return ApiResult.ok(runtime.run(runId));
    }
    @GetMapping("/runs/{runId}/delegations")
    public ApiResult<List<DispatchDtos.DelegationView>> delegations(@PathVariable String runId) {
        return ApiResult.ok(runtime.delegations(runId));
    }

    @PostMapping("/runs/{runId}/cancel")
    public ApiResult<DispatchDtos.RunView> cancelRun(@PathVariable String runId) {
        return ApiResult.ok(runtime.cancel(runId));
    }

    @PostMapping("/runs/{runId}/resume")
    public ApiResult<DispatchDtos.RunView> resumeRun(@PathVariable String runId) {
        return ApiResult.ok(runtime.resume(runId));
    }

    /* ---------------- T-M7：定时调度中心 ---------------- */

    /** 保存前预览：返回接下来 n 次执行时间，避免 Cron 写错 */
    @PostMapping("/schedules/preview")
    public ApiResult<DispatchDtos.SchedulePreviewView> previewSchedule(
            @Valid @RequestBody DispatchDtos.SchedulePreviewRequest request) {
        return ApiResult.ok(dispatchService.previewSchedule(request));
    }

    /** 保存任务定时配置（新建时随 createTask 一并提交，此处用于后续修改） */
    @PutMapping("/tasks/{taskId}/schedule")
    public ApiResult<DispatchDtos.TaskView> saveSchedule(
            @PathVariable String taskId,
            @Valid @RequestBody DispatchDtos.CreateTaskRequest request) {
        return ApiResult.ok(dispatchService.saveSchedule(taskId, request));
    }

    /** 启停调度：start / stop / fire */
    @PutMapping("/tasks/{taskId}/schedule/toggle")
    public ApiResult<DispatchDtos.TaskView> toggleSchedule(
            @PathVariable String taskId,
            @Valid @RequestBody DispatchDtos.ScheduleToggleRequest request) {
        return ApiResult.ok(dispatchService.toggleSchedule(taskId, request.action()));
    }

    /** 定时任务总览：当前租户所有配置了调度的任务 */
    @GetMapping("/schedules")
    public ApiResult<List<DispatchDtos.TaskView>> schedules() {
        return ApiResult.ok(dispatchService.listScheduledTasks());
    }
}

package com.omnisynth.planner;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.ApiResult;
import com.omnisynth.common.BizException;
import com.omnisynth.engine.ExecutionEntity;
import com.omnisynth.workspace.WorkspaceDtos;
import com.omnisynth.workspace.WorkspaceService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 通用任务智能体接口（T-M2-01 任务实体与状态机，入口骨架）。
 *
 * <p>路径约定：{@code /api/v1/tasks}。</p>
 *
 * <p>本类在 T-M2-01 阶段只提供「任务创建 / 详情 / 列表」三件事，
 * 计划预览与干预（T-M2-03）、启动与断点续跑（T-M2-04 / 13）、
 * 分支（T-M2-12）、产物下载（T-M2-10）在后续任务中增量补齐，
 * 保证每个小任务独立可提交、可验证。</p>
 */
@RestController
@RequestMapping("/api/v1/tasks")
public class TaskAgentController {

    private final TaskStore taskStore;
    private final TaskViewAssembler assembler;
    private final WorkspaceService workspaceService;
    private final AuditService auditService;

    public TaskAgentController(TaskStore taskStore,
                               TaskViewAssembler assembler,
                               WorkspaceService workspaceService,
                               AuditService auditService) {
        this.taskStore = taskStore;
        this.assembler = assembler;
        this.workspaceService = workspaceService;
        this.auditService = auditService;
    }

    /**
     * 新建任务（仅建骨架，规划由 T-M2-02 的 PlannerService 完成）。
     *
     * <p>工作空间策略：请求未指定时自动为任务开一块专属空间，
     * 后续所有产物都落在这里，交付时整包归档（T-M2-10 的前置条件）。</p>
     */
    @PostMapping
    public ApiResult<TaskDtos.TaskView> create(@RequestBody TaskDtos.CreateTaskRequest request) {
        if (request == null || request.goal() == null || request.goal().isBlank()) {
            throw BizException.badRequest("请填写任务目标");
        }
        TaskBudget budget = TaskBudget.of(request.maxSteps(), request.tokenBudget(), request.timeoutSeconds());

        // 任务产物落点：未指定时使用当前用户的默认工作空间（系统自动创建，不允许手动新建个人空间）
        String workspaceId = request.workspaceId();
        if (workspaceId == null || workspaceId.isBlank()) {
            workspaceId = workspaceService.ensureDefaultWorkspace().id();
        } else {
            // 指定空间必须存在且当前用户可访问，避免产物写到别人目录
            workspaceService.detail(workspaceId);
        }

        ExecutionEntity task = taskStore.create(request.goal().strip(), budget, workspaceId, request.modelRef());
        auditService.success("创建任务", task.getId(), "任务",
                "目标：" + TaskStore.titleOf(request.goal()) + " · 控制闸："
                        + budget.maxSteps() + " 步 / " + budget.tokenBudget() + " token / "
                        + budget.timeoutSeconds() + " 秒");
        return ApiResult.ok(assembler.toView(task));
    }

    /** 任务详情：主记录 + 计划 + 步骤执行态 */
    @GetMapping("/{taskId}")
    public ApiResult<TaskDtos.TaskView> detail(@PathVariable String taskId) {
        ExecutionEntity task = taskStore.require(taskId);
        return ApiResult.ok(assembler.toView(task));
    }

    /** 任务列表：mine=true 只看自己发起的，默认 true；limit 限制返回条数 */
    @GetMapping
    public ApiResult<List<TaskDtos.TaskView>> list(@RequestParam(required = false, defaultValue = "true") boolean mine,
                                                   @RequestParam(required = false, defaultValue = "50") int limit) {
        int size = limit <= 0 ? 50 : Math.min(limit, 200);
        List<TaskDtos.TaskView> views = taskStore.list(mine).stream()
                .limit(size)
                .map(assembler::toView)
                .toList();
        return ApiResult.ok(views);
    }

    /** 当前操作人（前端调试辅助：确认任务归属，方便定位「看不到自己的任务」类问题） */
    @GetMapping("/whoami")
    public ApiResult<String> whoami() {
        return ApiResult.ok(ActorContext.get());
    }
}

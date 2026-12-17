package com.omnisynth.planner;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.ApiResult;
import com.omnisynth.common.BizException;
import com.omnisynth.engine.ExecutionEntity;
import com.omnisynth.engine.HitlTaskRepository;
import com.omnisynth.workspace.WorkspaceDtos;
import com.omnisynth.workspace.WorkspaceService;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 通用任务智能体接口（M2）。
 *
 * <p>路径约定：{@code /api/v1/tasks}。</p>
 *
 * <p>已完成能力：任务创建与自动规划（T-M2-01 / 02）、计划预览与干预（T-M2-03）、
 * 启动与断点续跑（T-M2-04 / 13）；步骤流 SSE（T-M2-06）、
 * HITL 确认（T-M2-08）、产物下载（T-M2-10）、分支（T-M2-12）
 * 在后续小任务中增量补齐，保证每个小任务独立可提交、可验证。</p>
 */
@RestController
@RequestMapping("/api/v1/tasks")
public class TaskAgentController {

    private final TaskStore taskStore;
    private final TaskViewAssembler assembler;
    private final PlannerService plannerService;
    private final PlanEditor planEditor;
    private final TaskExecutor taskExecutor;
    private final WorkspaceService workspaceService;
    private final AuditService auditService;
    private final TaskEventPublisher eventPublisher;
    /** 控制闸（T-M2-07）：预算快照查询入口 */
    private final TaskBudgetGuard budgetGuard;
    /** 人工确认待办（T-M2-08）：决策时同步待办状态 */
    private final HitlTaskRepository hitlTaskRepository;
    /** 产物交付（T-M2-10）：汇总产物清单、一键交付与下载 */
    private final TaskArtifactService artifactService;
    /** 阶段重跑（T-M2-11）：同一任务内编辑后重跑当前阶段，产物覆盖原文件 */
    private final TaskRerunService rerunService;
    /** 任务分支（T-M2-12）：派生分支并继承记忆与工作空间 */
    private final TaskBranchService branchService;
    /** 智能体绑定（T-M3-01）：创建时校验绑定资格，并承担智能体自动推荐 */
    private final AgentBindingService bindingService;

    public TaskAgentController(TaskStore taskStore,
                               TaskViewAssembler assembler,
                               PlannerService plannerService,
                               PlanEditor planEditor,
                               TaskExecutor taskExecutor,
                               WorkspaceService workspaceService,
                               AuditService auditService,
                               TaskEventPublisher eventPublisher,
                               TaskBudgetGuard budgetGuard,
                               HitlTaskRepository hitlTaskRepository,
                               TaskArtifactService artifactService,
                               TaskRerunService rerunService,
                               TaskBranchService branchService,
                               AgentBindingService bindingService) {
        this.taskStore = taskStore;
        this.assembler = assembler;
        this.plannerService = plannerService;
        this.planEditor = planEditor;
        this.taskExecutor = taskExecutor;
        this.workspaceService = workspaceService;
        this.auditService = auditService;
        this.eventPublisher = eventPublisher;
        this.budgetGuard = budgetGuard;
        this.hitlTaskRepository = hitlTaskRepository;
        this.artifactService = artifactService;
        this.rerunService = rerunService;
        this.branchService = branchService;
        this.bindingService = bindingService;
    }

    /**
     * 新建任务（T-M2-01 建骨架 + T-M2-02 自动规划）。
     *
     * <p>工作空间策略：请求未指定时使用当前用户的默认工作空间，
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

        // 产物输出格式：为空表示由工具自行决定（默认 Markdown），非法格式直接拒绝
        String outputFormat = "";
        if (request.outputFormat() != null && !request.outputFormat().isBlank()) {
            outputFormat = com.omnisynth.document.DocumentExporter.normalize(request.outputFormat());
            if (outputFormat.isEmpty()) {
                throw BizException.badRequest("不支持的产物格式：" + request.outputFormat()
                        + "（支持 md / txt / json / html / docx / xlsx / pptx / pdf）");
            }
        }

        // 绑定智能体（T-M3-01）：仅已上线/灰度中的智能体可绑定；规划与执行会注入其角色/知识库/工具
        com.omnisynth.agent.AgentEntity agent = bindingService.requireBindable(request.agentId());

        // 模型偏好：任务未指定模型时，用智能体配置的模型兜底
        String modelRef = request.modelRef();
        if ((modelRef == null || modelRef.isBlank()) && agent != null
                && agent.getModelId() != null && !agent.getModelId().isBlank()) {
            modelRef = agent.getModelId();
        }

        ExecutionEntity task = taskStore.create(request.goal().strip(), budget, workspaceId,
                modelRef, outputFormat, agent == null ? null : agent.getId());
        auditService.success("创建任务", task.getId(), "任务",
                "目标：" + TaskStore.titleOf(request.goal()) + " · 控制闸："
                        + budget.maxSteps() + " 步 / " + budget.tokenBudget() + " token / "
                        + budget.timeoutSeconds() + " 秒"
                        + (agent == null ? "" : " · 绑定智能体：" + agent.getName()));
        // 立即规划：用户创建后马上能看到计划预览（规划失败会抛错，任务骨架保留可重试）
        plannerService.plan(task, modelRef);
        return ApiResult.ok(assembler.toView(taskStore.require(task.getId())));
    }

    /**
     * 智能体自动推荐（T-M3-01）：根据任务目标从已上线/灰度中智能体里挑最匹配的一个。
     *
     * <p>前端在新建任务弹窗里防抖调用并预填（用户可清除或改选）；
     * 没有合适的智能体时返回 null，不阻塞创建流程。</p>
     */
    @GetMapping("/recommend-agent")
    public ApiResult<TaskDtos.AgentRecommendView> recommendAgent(@RequestParam("goal") String goal) {
        if (goal == null || goal.isBlank()) {
            return ApiResult.ok(null);
        }
        return ApiResult.ok(bindingService.recommend(goal.strip()).orElse(null));
    }

    /** 任务详情：主记录 + 计划 + 步骤执行态 */
    @GetMapping("/{taskId}")
    public ApiResult<TaskDtos.TaskView> detail(@PathVariable String taskId) {
        ExecutionEntity task = taskStore.require(taskId);
        return ApiResult.ok(assembler.toView(task));
    }

    /**
     * 控制闸快照（T-M2-07）。
     *
     * <p>把「还剩多少额度」实时回给前端：步数、Token、超时三个维度
     * 各自的已用 / 上限，以及是否已触顶与触顶原因。前端据此在触顶前
     * 就能看到预算逼近并提前干预，而不是等任务 FAILED 才知道。</p>
     */
    @GetMapping("/{taskId}/budget")
    public ApiResult<TaskDtos.BudgetView> budget(@PathVariable String taskId) {
        ExecutionEntity task = taskStore.require(taskId);
        TaskBudget config = assembler.readBudget(task);
        return ApiResult.ok(budgetGuard.snapshot(task, config, 1));
    }

    /**
     * 生成或重新生成计划（T-M2-02）。
     *
     * <p>同步调用：规划通常数秒内完成，前端在「创建任务」后直接拿到计划预览。
     * 重新规划会覆盖当前计划并把计划状态重置为 DRAFT（必须重新确认才能执行）。</p>
     */
    @PostMapping("/{taskId}/plan")
    public ApiResult<TaskDtos.TaskView> plan(@PathVariable String taskId,
                                             @RequestBody(required = false) TaskDtos.CreateTaskRequest request) {
        ExecutionEntity task = taskStore.require(taskId);
        if (TaskStatus.parse(task.getStatus()).terminal()) {
            throw BizException.conflict("任务已结束，无法重新规划");
        }
        // 重新规划时允许覆盖规划模型（为空沿用默认路由）
        String modelRef = request == null ? null : request.modelRef();
        plannerService.plan(task, modelRef);
        // 重新规划后计划回到草稿态：必须再确认一次，防止「改了计划直接开跑」
        if (!PlanStatus.DRAFT.equals(task.getPlanStatus())) {
            task.setPlanStatus(PlanStatus.DRAFT);
            taskStore.save(task);
        }
        return ApiResult.ok(assembler.toView(taskStore.require(taskId)));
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

    /**
     * 任务步骤流（T-M2-06）：SSE 长连接。
     *
     * <p>事件协议见 {@link TaskEventPublisher}：snapshot / task / step / done。
     * 首帧必推 snapshot，前端可直接渲染；任务终态时服务端主动关闭连接。</p>
     */
    @GetMapping(value = "/{taskId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@PathVariable String taskId) {
        return eventPublisher.subscribe(taskId);
    }

    /**
     * 计划干预（T-M2-03）：修改 / 重排 / 确认。
     *
     * <p>三种动作共用一个入口，降低前端拼装成本；服务端按 action 分派并各自校验，
     * 非法状态一律 409，参数问题一律 400。</p>
     */
    @PostMapping("/{taskId}/plan/edit")
    public ApiResult<TaskDtos.TaskView> editPlan(@PathVariable String taskId,
                                                 @RequestBody TaskDtos.PlanEditRequest request) {
        ExecutionEntity task = taskStore.require(taskId);
        planEditor.apply(task, request);
        return ApiResult.ok(assembler.toView(taskStore.require(taskId)));
    }

    /**
     * 启动执行（T-M2-04）。
     *
     * <p>前置校验（计划已确认、任务未在执行/未结束、控制闸未耗尽）全部同步完成，
     * 校验通过后立即返回「执行中」视图，逐步推进在后台线程池中进行。
     * 传 {@code fromSeq} 可指定从第几步开始，用于暂停后续跑（T-M2-13）。</p>
     */
    @PostMapping("/{taskId}/start")
    public ApiResult<TaskDtos.TaskView> start(@PathVariable String taskId,
                                              @RequestBody(required = false) TaskDtos.StartTaskRequest request) {
        Integer fromSeq = request == null ? null : request.fromSeq();
        return ApiResult.ok(taskExecutor.start(taskId, fromSeq));
    }

    /**
     * 取消任务（T-M2-01 状态机出口）。
     *
     * <p>取消后执行线程在下一个步骤边界感知并退出（执行器每步重读状态），
     * 已完成的步骤结果保留，便于追溯。</p>
     */
    @PostMapping("/{taskId}/cancel")
    public ApiResult<TaskDtos.TaskView> cancel(@PathVariable String taskId) {
        ExecutionEntity task = taskStore.require(taskId);
        if (TaskStatus.parse(task.getStatus()).terminal()) {
            // 幂等：已结束的任务重复取消直接返回当前视图，不报错
            return ApiResult.ok(assembler.toView(task));
        }
        taskStore.transition(task, TaskStatus.CANCELLED, "用户主动取消任务");
        // 取消后计划不应再停留在「执行中」，否则用户想改计划/重跑会被状态守卫一直拦住
        if (PlanStatus.EXECUTING.equals(task.getPlanStatus())) {
            task.setPlanStatus(PlanStatus.CONFIRMED);
            taskStore.save(task);
        }
        auditService.success("取消任务", taskId, "任务", "用户主动取消");
        // 步骤流：取消是终态，推完终态事件即关闭连接（执行线程在下一步边界自行退出）
        eventPublisher.done(taskId, "用户主动取消任务");
        return ApiResult.ok(assembler.toView(taskStore.require(taskId)));
    }

    /**
     * 删除单个任务：级联清理步骤明细与待确认记录（审计保留）。
     *
     * <p>仅任务发起人可删；执行中的任务必须先取消（执行线程在步骤边界退出后删除才安全）。</p>
     */
    @DeleteMapping("/{taskId}")
    public ApiResult<String> deleteTask(@PathVariable String taskId) {
        ExecutionEntity task = taskStore.require(taskId);
        assertDeletable(task);
        taskStore.delete(taskId);
        auditService.success("删除任务", taskId, "任务", "用户主动删除");
        return ApiResult.ok(taskId);
    }

    /**
     * 批量删除任务：逐条校验发起人与可见性，执行中的任务自动跳过并回告，
     * 整体不因个别任务不可删而中断，便于列表一键清理。
     */
    @PostMapping("/batch-delete")
    public ApiResult<TaskDtos.BatchDeleteResult> batchDeleteTasks(
            @RequestBody(required = false) TaskDtos.BatchDeleteRequest request) {
        List<String> ids = request == null || request.ids() == null ? List.of() : request.ids();
        List<String> deleted = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (String id : ids) {
            if (id == null || id.isBlank()) {
                continue;
            }
            ExecutionEntity task;
            try {
                task = taskStore.require(id);
                assertDeletable(task);
            } catch (BizException e) {
                skipped.add(id);
                continue;
            }
            if (TaskStatus.RUNNING.name().equals(task.getStatus())) {
                skipped.add(id);
                continue;
            }
            taskStore.delete(id);
            deleted.add(id);
        }
        if (!deleted.isEmpty()) {
            auditService.success("批量删除任务", String.join(",", deleted), "任务",
                    "删除 " + deleted.size() + " 条，跳过执行中 " + skipped.size() + " 条");
        }
        return ApiResult.ok(new TaskDtos.BatchDeleteResult(deleted.size(), deleted, skipped));
    }

    /**
     * 删除资格校验：仅任务发起人可删（多租户可见性已由 require 保证）。
     * 执行中的任务由调用方按场景决定拦截（单个删除报错）或跳过（批量删除回告）。
     */
    private void assertDeletable(ExecutionEntity task) {
        if (task.getInitiator() == null || !task.getInitiator().equals(ActorContext.get())) {
            throw new BizException(403, "仅任务发起人可删除该任务");
        }
    }

    /**
     * 人工确认决策（T-M2-08）：高风险步骤的唯一放行通道。
     *
     * <p>通过：把挂起步骤置成功并从该步续跑（续跑位点已由 waitForHitl 记好）；
     * 驳回：任务终止为已取消，下游步骤全部跳过，不留「半截执行」。</p>
     *
     * <p>并发安全：决策前重读任务确认仍处于 WAITING_HITL。
     * 若两人同时点通过，第二个人会收到 409 而不是重复启动执行线程。</p>
     */
    @PostMapping("/{taskId}/hitl")
    public ApiResult<TaskDtos.TaskView> decideHitl(@PathVariable String taskId,
                                                   @RequestBody(required = false) TaskDtos.TaskHitlDecision decision) {
        ExecutionEntity task = taskStore.require(taskId);
        if (!TaskStatus.WAITING_HITL.name().equals(task.getStatus())) {
            throw BizException.conflict("任务当前不在待确认状态，无法提交决策");
        }
        String stepId = task.getHitlNodeId();
        if (stepId == null || stepId.isBlank()) {
            throw BizException.conflict("任务未记录待确认步骤，请刷新后重试");
        }
        boolean approved = decision != null && decision.approved();
        String opinion = decision == null || decision.opinion() == null ? "" : decision.opinion().strip();

        // 同步更新待办状态：确认人在「我的待确认」列表点的按钮，与该接口共用同一条记录
        hitlTaskRepository.findByExecutionIdAndNodeIdAndStatus(taskId, stepId, "待确认")
                .ifPresent(hitl -> {
                    hitl.setStatus(approved ? "已确认" : "已驳回");
                    hitl.setOpinion(opinion);
                    hitl.setDecidedBy(ActorContext.get());
                    hitl.setDecidedAt(java.time.LocalDateTime.now());
                    hitlTaskRepository.save(hitl);
                });

        if (!approved) {
            // 驳回：挂起步骤记失败，任务终止为已取消（用户主动决策，不是系统故障）
            planEditor.markHitlRejected(task, stepId, opinion);
            auditService.success("人工确认驳回", taskId, "任务",
                    "步骤 " + stepId + (opinion.isBlank() ? "" : " · 意见：" + opinion));
            eventPublisher.done(taskId, "人工确认驳回" + (opinion.isBlank() ? "" : "：" + opinion));
            return ApiResult.ok(assembler.toView(taskStore.require(taskId)));
        }

        // 通过：挂起步骤置成功，清理挂起标记后从该步续跑
        planEditor.markHitlApproved(task, stepId, opinion);
        auditService.success("人工确认通过", taskId, "任务",
                "步骤 " + stepId + (opinion.isBlank() ? "" : " · 意见：" + opinion));
        // 同一任务只允许一条执行线程：原线程可能仍在活（例如 s5 降级后又在等确认），
        // 直接再 start 会让两条线程并发写同一批节点行。
        // stop 是「步骤边界退出」的协作式叫停，随后由新线程从 resumeSeq 继续。
        taskExecutor.stop(taskId);
        // fromSeq 传 null 走执行器自动推断：续跑位点就是挂起步骤序号 +1（已在 markHitlApproved 落库）
        taskExecutor.start(taskId, null);
        return ApiResult.ok(assembler.toView(taskStore.require(taskId)));
    }

    /* ============================================================
     * 任务分支与血缘（T-M2-12）
     * ============================================================ */

    /**
     * 从当前任务派生分支（T-M2-12）。
     *
     * <p>分叉点之前的成功步骤连同产物一起继承，下游步骤由用户自由改方向；
     * 分支复用父任务工作空间，因此继承的产物路径可直接读取。</p>
     */
    @PostMapping("/{taskId}/branch")
    public ApiResult<TaskDtos.TaskView> branch(@PathVariable String taskId,
                                               @RequestBody(required = false) TaskDtos.BranchTaskRequest request) {
        ExecutionEntity parent = taskStore.require(taskId);
        ExecutionEntity child = branchService.branch(parent, request);
        return ApiResult.ok(assembler.toView(taskStore.require(child.getId())));
    }

    /** 分支血缘（T-M2-12）：列出该任务派生出的全部分支 */
    @GetMapping("/{taskId}/branches")
    public ApiResult<List<TaskDtos.BranchView>> branches(@PathVariable String taskId) {
        ExecutionEntity parent = taskStore.require(taskId);
        return ApiResult.ok(branchService.descendants(parent));
    }

    /* ============================================================
     * 任务编辑：阶段重跑（T-M2-11）
     * ============================================================ */

    /**
     * 重跑指定阶段（T-M2-11）：把该阶段及其下游步骤回滚为待执行，前面的成功步骤保留。
     *
     * <p>回滚后任务回到可执行态，用户点「开始执行」即从该阶段续跑；
     * 交付步骤重写同一路径文件时走工作空间覆盖语义，因此不会产生重复产物。</p>
     */
    @PostMapping("/{taskId}/rerun")
    public ApiResult<TaskDtos.TaskView> rerun(@PathVariable String taskId,
                                              @RequestBody TaskDtos.RerunStageRequest request) {
        ExecutionEntity task = taskStore.require(taskId);
        rerunService.rerunStage(task, request);
        return ApiResult.ok(assembler.toView(taskStore.require(taskId)));
    }

    /* ============================================================
     * 产物交付（T-M2-10）
     * ============================================================ */

    /** 任务产物清单：按步骤汇总可下载产物（路径已归一，可直接用于下载/预览） */
    @GetMapping("/{taskId}/artifacts")
    public ApiResult<List<TaskDtos.ArtifactView>> artifacts(@PathVariable String taskId) {
        taskStore.require(taskId);
        return ApiResult.ok(artifactService.list(taskId));
    }

    /** 产物预览：内联返回文件内容，前端按 mimeType 选择预览方式 */
    @GetMapping("/{taskId}/artifacts/content")
    public ResponseEntity<byte[]> artifactContent(@PathVariable String taskId,
                                                  @RequestParam String path,
                                                  @RequestParam(defaultValue = "false") boolean download) {
        ExecutionEntity task = taskStore.require(taskId);
        WorkspaceDtos.FileContent content = artifactService.readArtifact(task, path);
        MediaType mediaType = content.mimeType() == null
                ? MediaType.APPLICATION_OCTET_STREAM
                : MediaType.parseMediaType(content.mimeType());
        ContentDisposition disposition = download
                ? ContentDisposition.attachment().filename(content.name(), StandardCharsets.UTF_8).build()
                : ContentDisposition.inline().filename(content.name(), StandardCharsets.UTF_8).build();
        return ResponseEntity.ok()
                .contentType(mediaType)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentLength(content.sizeBytes())
                .body(content.data());
    }

    /**
     * 一键下载产物（T-M2-10）。
     *
     * <p>与 {@code artifacts/content} 同源，单独保留 {@code /download} 路径是为了让
     * 下载地址语义清晰（前端可直接 {@code window.open}，浏览器按附件保存）。</p>
     */
    @GetMapping("/{taskId}/artifacts/download")
    public ResponseEntity<byte[]> artifactDownload(@PathVariable String taskId, @RequestParam String path) {
        return artifactContent(taskId, path, true);
    }

    /**
     * 一键交付（T-M2-10）：把结论文本按规范命名落到工作空间「/交付物」。
     *
     * <p>内容为空时自动取最后一步的成功输出，覆盖「跑完点一下交付」这一主路径。</p>
     */
    @PostMapping("/{taskId}/deliver")
    public ApiResult<TaskDtos.ArtifactView> deliver(@PathVariable String taskId,
                                                    @RequestBody(required = false) TaskDtos.DeliverRequest request) {
        ExecutionEntity task = taskStore.require(taskId);
        return ApiResult.ok(artifactService.deliver(task, request));
    }
}

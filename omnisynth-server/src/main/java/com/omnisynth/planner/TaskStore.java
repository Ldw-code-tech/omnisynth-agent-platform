package com.omnisynth.planner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.common.TenantScope;
import com.omnisynth.engine.ExecutionEntity;
import com.omnisynth.engine.ExecutionNodeEntity;
import com.omnisynth.engine.ExecutionNodeRepository;
import com.omnisynth.engine.ExecutionRepository;
import com.omnisynth.engine.HitlTaskRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 任务存储服务（T-M2-01）。
 *
 * <p><b>刚性约束</b>：M2 严禁新建执行表，因此任务读写全部落在
 * {@link ExecutionEntity}（{@code os_execution}）与
 * {@link ExecutionNodeEntity}（{@code os_execution_node}）上，
 * 以 {@code execMode = TASK} 与 {@code exec_mode = WORKFLOW} 的一期数据隔离。</p>
 *
 * <p>方法按用途分组：</p>
 * <ol>
 *   <li>创建 / 读取 / 列表（任务本身）；</li>
 *   <li>计划读写（planJson 序列化与反序列化）；</li>
 *   <li>步骤同步（计划步骤 ↔ 执行节点行）；</li>
 *   <li>状态迁移（统一走 {@link TaskStatus#requireTransition}）。</li>
 * </ol>
 */
@Service
public class TaskStore {

    private static final Logger log = LoggerFactory.getLogger(TaskStore.class);

    private final ExecutionRepository executionRepository;
    private final ExecutionNodeRepository nodeRepository;
    private final HitlTaskRepository hitlTaskRepository;
    private final ObjectMapper objectMapper;
    /** 多租户隔离：任务列表与详情都要按租户过滤 */
    private final TenantScope tenantScope;

    public TaskStore(ExecutionRepository executionRepository,
                     ExecutionNodeRepository nodeRepository,
                     HitlTaskRepository hitlTaskRepository,
                     ObjectMapper objectMapper,
                     TenantScope tenantScope) {
        this.executionRepository = executionRepository;
        this.nodeRepository = nodeRepository;
        this.hitlTaskRepository = hitlTaskRepository;
        this.objectMapper = objectMapper;
        this.tenantScope = tenantScope;
    }

    /* ============================================================
     * 任务本身
     * ============================================================ */

    /**
     * 创建任务骨架：仅落任务主记录，计划与步骤由 Planner 产出后补齐。
     *
     * <p>初始状态必须是「WAITING_HITL + planStatus=DRAFT」：
     * 计划尚未确认时任务并未真正开始跑步骤，用 RUNNING 会让前端「开始执行」按钮
     * 的隐藏条件（status === RUNNING 视为已在执行）永远成立，任务永远卡在待执行；
     * WAITING_HITL 语义上正是「等待人工确认」，与计划确认闸门一一对应。
     * 确认计划后 status 回到 RUNNING，才允许 TaskExecutor.start 推进。</p>
     */
    @Transactional
    public ExecutionEntity create(String goal, TaskBudget budget, String workspaceId, String modelRef) {
        return create(goal, budget, workspaceId, modelRef, null);
    }

    /**
     * 创建任务并记录产物输出格式（空表示由模型/工具自行决定，默认 Markdown）。
     */
    @Transactional
    public ExecutionEntity create(String goal, TaskBudget budget, String workspaceId,
                                  String modelRef, String outputFormat) {
        return create(goal, budget, workspaceId, modelRef, outputFormat, null);
    }

    /**
     * 创建任务并绑定智能体（agentId 为空表示平台通用规划）。
     */
    @Transactional
    public ExecutionEntity create(String goal, TaskBudget budget, String workspaceId,
                                  String modelRef, String outputFormat, String agentId) {
        ExecutionEntity task = new ExecutionEntity();
        task.setId(Ids.next("task"));
        // workflowId 承载任务来源标识：任务没有工作流，用 task 前缀避免与一期 workflow-xxx 冲突
        task.setWorkflowId("task-" + task.getId());
        task.setWorkflowName(titleOf(goal));
        task.setExecMode("TASK");
        task.setGoal(goal);
        task.setPlanStatus("DRAFT");
        task.setStatus(TaskStatus.WAITING_HITL.name());
        task.setTriggerType("手动");
        task.setInitiator(ActorContext.get());
        task.setAgentId(agentId == null || agentId.isBlank() ? null : agentId);
        Map<String, Object> input = new java.util.LinkedHashMap<>();
        input.put("goal", goal);
        input.put("modelRef", modelRef == null ? "" : modelRef);
        input.put("outputFormat", outputFormat == null ? "" : outputFormat);
        input.put("agentId", agentId == null ? "" : agentId);
        task.setInputJson(toJson(input));
        task.setBudgetJson(toJson(budget));
        task.setTotalNodes(0);
        task.setFinishedNodes(0);
        task.setStartedAt(LocalDateTime.now());
        task.setTenantId(tenantScope.currentTenantId());
        task.setWorkspaceId(workspaceId);
        executionRepository.save(task);
        return task;
    }

    /**
     * 删除任务并级联清理步骤明细与待确认记录（审计按设计保留）。
     *
     * <p>只允许删除「没有执行线程在跑」的任务：执行中（RUNNING）的任务由控制器先行拦截，
     * 提示先取消；其余状态（含等待人工确认、计划草稿）线程均已退出，删除是安全的。</p>
     */
    @Transactional
    public void delete(String taskId) {
        nodeRepository.deleteByExecutionId(taskId);
        hitlTaskRepository.deleteByExecutionId(taskId);
        executionRepository.findById(taskId).ifPresent(executionRepository::delete);
    }

    /** 读取任务，强制校验「是任务形态」且当前租户可见 */
    public ExecutionEntity require(String taskId) {
        ExecutionEntity task = executionRepository.findById(taskId)
                .orElseThrow(() -> BizException.notFound("任务不存在：" + taskId));
        if (!task.isTaskMode()) {
            throw BizException.badRequest("该记录不是自主规划任务，不能使用任务接口操作：" + taskId);
        }
        if (!tenantScope.canAccess(task.getTenantId())) {
            throw new BizException(403, "无权访问该任务");
        }
        return task;
    }

    /** 读取任务（不校验形态），供内部执行链路使用 */
    public Optional<ExecutionEntity> find(String taskId) {
        return executionRepository.findById(taskId);
    }

    /** 保存任务主记录（供调用方修改少量字段后落库，例如计划状态回退） */
    @Transactional
    public ExecutionEntity save(ExecutionEntity task) {
        return executionRepository.save(task);
    }

    /**
     * 查询某任务的派生分支（T-M2-12 血缘追溯）。
     *
     * <p>按开始时间升序返回：分支的创建先后即血缘的演进顺序，前端按此顺序
     * 画血缘树才能保持稳定的层级关系。</p>
     */
    public List<ExecutionEntity> listChildren(String parentId) {
        if (parentId == null || parentId.isBlank()) {
            return List.of();
        }
        return executionRepository.findAll().stream()
                .filter(ExecutionEntity::isTaskMode)
                .filter(t -> parentId.equals(t.getParentExecutionId()))
                .filter(t -> tenantScope.canAccess(t.getTenantId()))
                .sorted((a, b) -> {
                    LocalDateTime left = a.getStartedAt();
                    LocalDateTime right = b.getStartedAt();
                    if (left == null) {
                        return right == null ? 0 : 1;
                    }
                    return right == null ? -1 : left.compareTo(right);
                })
                .toList();
    }

    /** 当前用户的任务列表（按开始时间倒序），mine=false 时返回租户内全部任务 */
    public List<ExecutionEntity> list(boolean mine) {
        String actor = ActorContext.get();
        return executionRepository.findAll().stream()
                .filter(ExecutionEntity::isTaskMode)
                .filter(t -> tenantScope.canAccess(t.getTenantId()))
                .filter(t -> !mine || actor == null || actor.equals(t.getInitiator()))
                .map(this::healPendingConfirm)
                .sorted((a, b) -> {
                    LocalDateTime left = a.getStartedAt();
                    LocalDateTime right = b.getStartedAt();
                    if (left == null && right == null) {
                        return 0;
                    }
                    if (left == null) {
                        return 1;
                    }
                    if (right == null) {
                        return -1;
                    }
                    return right.compareTo(left);
                })
                .toList();
    }

    /**
     * 存量自愈：历史版本创建任务时把「计划待确认」也记成 RUNNING，
     * 导致前端「开始执行」按钮永不出现、任务永久卡在 0%。
     *
     * <p>读到这类「planStatus=DRAFT 且状态仍是 RUNNING、且没有任何步骤开始过」的记录时，
     * 把状态纠正为 WAITING_HITL，用户刷新列表即可重新确认计划并启动。
     * 只改执行状态，不动计划与节点，失败不影响列表读取。</p>
     */
    private ExecutionEntity healPendingConfirm(ExecutionEntity task) {
        if (!PlanStatus.DRAFT.equals(task.getPlanStatus())
                || !TaskStatus.RUNNING.name().equals(task.getStatus())) {
            return task;
        }
        // finishedNodes 是 int（无完成步骤时默认 0），已有步骤跑过说明执行线程真的启动过，不动它
        if (task.getFinishedNodes() > 0) {
            return task;
        }
        try {
            TaskStatus.requireTransition(task.getStatus(), TaskStatus.WAITING_HITL.name());
            task.setStatus(TaskStatus.WAITING_HITL.name());
            executionRepository.save(task);
            log.info("修正待确认任务的执行状态：taskId={}", task.getId());
        } catch (Exception e) {
            log.warn("修正待确认任务状态失败，taskId={}：{}", task.getId(), e.getMessage());
        }
        return task;
    }

    /* ============================================================
     * 计划读写
     * ============================================================ */
    /** 保存计划：写入 planJson，并把计划步骤同步为执行节点行 */
    @Transactional
    public void savePlan(ExecutionEntity task, TaskPlan plan) {
        if (plan == null || !plan.executable()) {
            throw BizException.badRequest("计划不合法：至少需要一个步骤，且步骤 ID 不得重复");
        }
        task.setPlanJson(toJson(plan));
        task.setTotalNodes(plan.stepsOrEmpty().size());
        task.setFinishedNodes(0);
        executionRepository.save(task);
        syncNodes(task, plan);
    }

    /** 读取计划；未产出计划时返回空 */
    public Optional<TaskPlan> readPlan(ExecutionEntity task) {
        JsonNode node = parse(task.getPlanJson());
        if (node == null || node.isNull() || node.isMissingNode()) {
            return Optional.empty();
        }
        try {
            return Optional.of(objectMapper.treeToValue(node, TaskPlan.class));
        } catch (Exception e) {
            log.warn("任务计划反序列化失败，taskId={}，原因：{}", task.getId(), e.getMessage());
            return Optional.empty();
        }
    }

    /* ============================================================
     * 步骤（执行节点）读写
     * ============================================================ */

    /** 任务的全部步骤行，按 seq 升序 */
    public List<ExecutionNodeEntity> nodes(String taskId) {
        List<ExecutionNodeEntity> rows = new ArrayList<>(nodeRepository.findByExecutionIdOrderBySeqAsc(taskId));
        rows.sort((a, b) -> Integer.compare(a.getSeq(), b.getSeq()));
        return rows;
    }

    /** 定位某个步骤行 */
    public Optional<ExecutionNodeEntity> node(String taskId, String stepId) {
        return nodeRepository.findByExecutionIdAndNodeId(taskId, stepId);
    }

    /** 节点仓储出口：执行器需要「单行立即落库」，由 TaskExecutionState 统一开事务写入 */
    public ExecutionNodeRepository nodeRepository() {
        return nodeRepository;
    }

    /**
     * 把计划步骤同步为执行节点行。
     *
     * <p>幂等策略：已存在的节点保留运行态（status / 输出 / 耗时），
     * 只刷新计划相关的静态字段（标题、类型、依赖、阶段、输入），
     * 因此用户在执行中途修改计划、或断点续跑时都不会抹掉历史结果。</p>
     */
    @Transactional
    public void syncNodes(ExecutionEntity task, TaskPlan plan) {
        List<ExecutionNodeEntity> existing = nodes(task.getId());
        Map<String, ExecutionNodeEntity> exists = new HashMap<>();
        for (ExecutionNodeEntity row : existing) {
            exists.put(row.getNodeId(), row);
        }
        List<ExecutionNodeEntity> dirty = new ArrayList<>();
        int seq = 1;
        for (TaskPlan.PlanStep step : plan.stepsOrEmpty()) {
            ExecutionNodeEntity row = exists.remove(step.stepId());
            if (row == null) {
                row = new ExecutionNodeEntity();
                row.setId(Ids.next("taskn"));
                row.setExecutionId(task.getId());
                row.setNodeId(step.stepId());
                row.setStatus("PENDING");
            }
            row.setNodeType(step.stepType());
            row.setStepType(step.stepType());
            row.setNodeLabel(step.title());
            row.setSeq(seq++);
            row.setPhase(step.phase());
            row.setStepDependsOn(String.join(",", step.dependsOnOrEmpty()));
            row.setStepInputJson(toJson(stepToolInput(step)));
            dirty.add(row);
        }
        // 计划里已删除的步骤：若从未执行则物理删除，已执行过的保留为 SKIPPED 以便追溯
        for (ExecutionNodeEntity orphan : exists.values()) {
            if ("PENDING".equals(orphan.getStatus())) {
                nodeRepository.delete(orphan);
            } else {
                orphan.setStatus("SKIPPED");
                dirty.add(orphan);
            }
        }
        nodeRepository.saveAll(dirty);
    }

    /** 把步骤的静态配置整理成「输入快照」，前端步骤流可直接展示 */
    private Map<String, Object> stepToolInput(TaskPlan.PlanStep step) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("title", step.title());
        input.put("detail", step.detail());
        input.put("stepType", step.stepType());
        if (step.toolName() != null) {
            input.put("toolName", step.toolName());
        }
        if (step.toolArgs() != null && !step.toolArgs().isEmpty()) {
            input.put("args", step.toolArgs());
        }
        if (step.knowledgeIds() != null && !step.knowledgeIds().isEmpty()) {
            input.put("knowledgeIds", step.knowledgeIds());
        }
        input.put("risky", step.risky());
        return input;
    }

    /* ============================================================
     * 状态迁移
     * ============================================================ */

    /**
     * 迁移任务状态（带守卫）。
     *
     * @param stopReason 触顶 / 取消 / 失败时必须给出中文结论，写入 stop_reason
     */
    @Transactional
    public ExecutionEntity transition(ExecutionEntity task, TaskStatus target, String stopReason) {
        TaskStatus.requireTransition(task.getStatus(), target.name());
        task.setStatus(target.name());
        if (stopReason != null && !stopReason.isBlank()) {
            task.setStopReason(truncate(stopReason, 300));
        }
        if (target.terminal()) {
            task.setFinishedAt(LocalDateTime.now());
            if (task.getStartedAt() != null) {
                task.setDurationMs(Duration.between(task.getStartedAt(), task.getFinishedAt()).toMillis());
            }
        }
        executionRepository.save(task);
        return task;
    }

    /** 累加 Token 消耗并回写（模型调用后立即落库，保证控制闸读数准确） */
    @Transactional
    public void addTokens(ExecutionEntity task, long tokens) {
        if (tokens <= 0) {
            return;
        }
        task.setUsedTokens(task.getUsedTokens() + tokens);
        executionRepository.save(task);
    }

    /* ============================================================
     * 工具方法
     * ============================================================ */

    /** 任务的产物输出格式（新建任务时选定，未指定返回空字符串） */
    public String outputFormat(ExecutionEntity task) {
        if (task == null) {
            return "";
        }
        JsonNode input = parse(task.getInputJson());
        if (input == null) {
            return "";
        }
        return input.path("outputFormat").asText("").strip();
    }

    /** 任务标题：取目标前 40 字，空目标给默认名 */
    public static String titleOf(String goal) {
        if (goal == null || goal.isBlank()) {
            return "未命名任务";
        }
        String trimmed = goal.strip().replaceAll("\\s+", " ");
        return trimmed.length() > 40 ? trimmed.substring(0, 40) + "…" : trimmed;
    }

    /** JSON 解析容错：异常返回 null，不让脏数据打断列表查询 */
    public JsonNode parse(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }

    /** 序列化：失败抛 500，因为落库内容错误必须尽早暴露 */
    public String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new BizException(500, "任务数据序列化失败：" + e.getMessage());
        }
    }

    private String truncate(String text, int limit) {
        return text.length() > limit ? text.substring(0, limit) + "…" : text;
    }
}

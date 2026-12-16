package com.omnisynth.planner;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.BizException;
import com.omnisynth.engine.ExecutionEntity;
import com.omnisynth.engine.ExecutionNodeEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 计划干预服务（T-M2-03）。
 *
 * <p>Planner 产出的计划默认是 <b>草稿</b>，用户必须显式确认后才会被执行。
 * 本服务提供三类干预能力，全部只作用于草稿/已确认计划，不允许在执行中改动：</p>
 * <ol>
 *   <li><b>修改（UPDATE）</b>：整体覆盖步骤清单（改内容、改参数、加删步骤）；</li>
 *   <li><b>重排（REORDER）</b>：只调整顺序，内容不变；</li>
 *   <li><b>确认（CONFIRM）</b>：把关，确认后才能进入执行。</li>
 * </ol>
 *
 * <h3>为什么要拦执行中的干预</h3>
 * <p>执行器按 seq 顺序推进并实时写节点行；若中途允许重排，
 * 「已完成第 3 步、新计划把第 3 步挪到第 1 位」会导致断点续跑语义全乱。
 * 因此执行中只允许「暂停 → 改 → 再续跑」这条路径（T-M2-11 / T-M2-13）。</p>
 */
@Service
public class PlanEditor {

    private final TaskStore taskStore;
    private final AuditService auditService;

    public PlanEditor(TaskStore taskStore, AuditService auditService) {
        this.taskStore = taskStore;
        this.auditService = auditService;
    }

    /**
     * 统一干预入口，按 {@code action} 分派。
     *
     * @throws BizException 400 参数非法 / 409 状态不允许
     */
    @Transactional
    public TaskPlan apply(ExecutionEntity task, TaskDtos.PlanEditRequest request) {
        if (request == null || request.action() == null || request.action().isBlank()) {
            throw BizException.badRequest("请指定干预动作：UPDATE / REORDER / CONFIRM");
        }
        TaskPlan current = taskStore.readPlan(task)
                .orElseThrow(() -> BizException.conflict("任务尚无计划，请先生成计划"));
        String action = request.action().strip().toUpperCase();
        TaskPlan next = switch (action) {
            case "UPDATE" -> update(task, current, request);
            case "REORDER" -> reorder(task, current, request);
            case "CONFIRM" -> confirm(task, current, request);
            default -> throw BizException.badRequest("不支持的干预动作：" + request.action());
        };
        return next;
    }

    /** 修改：用请求步骤整体覆盖，重新校验依赖与工具白名单 */
    private TaskPlan update(ExecutionEntity task, TaskPlan current, TaskDtos.PlanEditRequest request) {
        requireEditable(task);
        List<TaskPlan.PlanStep> steps = request.steps();
        if (steps == null || steps.isEmpty()) {
            throw BizException.badRequest("修改计划时步骤不能为空；如需清空请重新规划");
        }
        if (steps.size() > current.stepsOrEmpty().size() + 20) {
            throw BizException.badRequest("新增步骤过多，请分批修改或重新规划");
        }
        List<TaskPlan.PlanStep> normalized = normalize(steps);
        TaskPlan next = new TaskPlan(current.goal(), summary(current, normalized),
                current.version() + 1, normalized);
        taskStore.savePlan(task, next);
        // 改了计划必须重新确认：避免用户改完就自动跑起来
        if (!PlanStatus.DRAFT.equals(task.getPlanStatus())) {
            task.setPlanStatus(PlanStatus.DRAFT);
            // 回到待确认态时执行状态同步挂起，避免出现「运行中 + 待确认」的误导组合
            markWaitingConfirm(task);
            taskStore.save(task);
        }
        auditService.success("修改任务计划", task.getId(), "任务",
                "第 " + next.version() + " 版 · " + normalized.size() + " 步"
                        + (request.comment() == null ? "" : " · 备注：" + request.comment()));
        return next;
    }

    /** 重排：按 order 重新排序，未列出的步骤按原顺序追加在后 */
    private TaskPlan reorder(ExecutionEntity task, TaskPlan current, TaskDtos.PlanEditRequest request) {
        requireEditable(task);
        List<String> order = request.order();
        if (order == null || order.isEmpty()) {
            throw BizException.badRequest("重排计划时请提供目标顺序 order");
        }
        Map<String, TaskPlan.PlanStep> byId = new LinkedHashMap<>();
        for (TaskPlan.PlanStep step : current.stepsOrEmpty()) {
            byId.put(step.stepId(), step);
        }
        List<TaskPlan.PlanStep> sorted = new ArrayList<>();
        for (String stepId : order) {
            TaskPlan.PlanStep step = byId.remove(stepId);
            if (step == null) {
                throw BizException.badRequest("顺序中包含不存在的步骤：" + stepId);
            }
            sorted.add(step);
        }
        sorted.addAll(byId.values());
        // 重排后依赖可能变成「依赖后面的步骤」，必须重新修剪，保持依赖只能指向更早步骤
        List<TaskPlan.PlanStep> normalized = normalize(sorted);
        TaskPlan next = new TaskPlan(current.goal(), current.summary(), current.version() + 1, normalized);
        taskStore.savePlan(task, next);
        if (!PlanStatus.DRAFT.equals(task.getPlanStatus())) {
            task.setPlanStatus(PlanStatus.DRAFT);
            taskStore.save(task);
        }
        auditService.success("重排任务计划", task.getId(), "任务",
                "第 " + next.version() + " 版 · 新顺序：" + String.join(" → ",
                        normalized.stream().map(TaskPlan.PlanStep::stepId).toList()));
        return next;
    }

    /** 确认：草稿 → 已确认，这是「计划预览」到「可执行」的唯一闸门 */
    private TaskPlan confirm(ExecutionEntity task, TaskPlan current, TaskDtos.PlanEditRequest request) {
        if (!current.executable()) {
            throw BizException.conflict("计划不完整，无法确认：请保证至少一步且步骤 ID 唯一");
        }
        PlanStatus.requireTransition(task.getPlanStatus(), PlanStatus.CONFIRMED);
        task.setPlanStatus(PlanStatus.CONFIRMED);
        // 计划确认后解除「等待人工确认」：后续 TaskExecutor.start 才能推进步骤。
        // 创建任务时以 WAITING_HITL 落库，若不在此迁回 RUNNING，任务会一直停在待确认态。
        if (TaskStatus.WAITING_HITL.name().equals(task.getStatus())) {
            TaskStatus.requireTransition(task.getStatus(), TaskStatus.RUNNING.name());
            task.setStatus(TaskStatus.RUNNING.name());
        }
        taskStore.save(task);
        auditService.success("确认任务计划", task.getId(), "任务",
                "第 " + current.version() + " 版 · " + current.stepsOrEmpty().size() + " 步"
                        + (request == null || request.comment() == null ? "" : " · 意见：" + request.comment()));
        return current;
    }

    /** 计划回到待确认时，执行状态同步切到「等待人工确认」 */
    private void markWaitingConfirm(ExecutionEntity task) {
        if (TaskStatus.RUNNING.name().equals(task.getStatus())) {
            TaskStatus.requireTransition(task.getStatus(), TaskStatus.WAITING_HITL.name());
            task.setStatus(TaskStatus.WAITING_HITL.name());
        }
    }

    /** 可编辑守卫：只在草稿或已确认状态下允许改计划 */
    private void requireEditable(ExecutionEntity task) {
        String planStatus = task.getPlanStatus();
        if (PlanStatus.EXECUTING.equals(planStatus)) {
            throw BizException.conflict("任务执行中，请先暂停再修改计划");
        }
        if (TaskStatus.parse(task.getStatus()).terminal()) {
            throw BizException.conflict("任务已结束，无法修改计划");
        }
    }

    /**
     * 规范化：剔除重复 stepId、校验 stepType、工具白名单、依赖只指向更早步骤。
     *
     * <p>与 PlannerService 的规范化口径保持一致，因为用户手改的计划同样可能
     * 出现非法依赖或编造工具名。</p>
     */
    private List<TaskPlan.PlanStep> normalize(List<TaskPlan.PlanStep> steps) {
        List<TaskPlan.PlanStep> result = new ArrayList<>();
        Set<String> known = new LinkedHashSet<>();
        int index = 0;
        for (TaskPlan.PlanStep step : steps) {
            index++;
            if (step == null || step.title() == null || step.title().isBlank()) {
                continue;
            }
            String stepId = step.stepId() == null || step.stepId().isBlank() ? "s" + index : step.stepId().strip();
            if (!known.add(stepId)) {
                stepId = "s" + index;
                if (!known.add(stepId)) {
                    continue;
                }
            }
            String stepType = step.stepType();
            if (stepType == null || stepType.isBlank()) {
                stepType = TaskPlan.PlanStep.TYPE_MODEL;
            }
            String toolName = step.toolName();
            if (TaskPlan.PlanStep.TYPE_TOOL.equals(stepType)) {
                if (toolName == null || !PlannerService.BUILTIN_TOOLS.containsKey(toolName)) {
                    // 工具步骤但工具非法：降级为模型生成，避免执行期必然失败
                    stepType = TaskPlan.PlanStep.TYPE_MODEL;
                    toolName = null;
                }
            } else {
                toolName = null;
            }
            List<String> depends = new ArrayList<>();
            for (String dep : step.dependsOnOrEmpty()) {
                if (dep != null && known.contains(dep) && !dep.equals(stepId) && !depends.contains(dep)) {
                    depends.add(dep);
                }
            }
            result.add(new TaskPlan.PlanStep(stepId, step.title().strip(), step.detail(), stepType, toolName,
                    step.toolArgs(), step.modelRef(), step.prompt(), step.knowledgeIdsOrEmpty(), depends,
                    step.phase(), step.risky() || TaskPlan.PlanStep.TYPE_DELIVER.equals(stepType),
                    Math.max(0, Math.min(step.retries(), 4)),
                    normalizeFallback(step.fallback())));
        }
        if (result.isEmpty()) {
            throw BizException.badRequest("计划中没有一个合法步骤（需至少包含标题）");
        }
        return result;
    }

    /**
     * 降级方案规范化（T-M2-09）。
     *
     * <p>用户手改的计划同样可能写出非法的降级配置（例如降级到不存在的工具）。
     * 这里统一过滤：类型不合法、缺工具名、缺知识库的降级一律丢弃，
     * 由执行器按「无降级」处理 —— 宁可提前判死，也不要在执行期才发现降级也不可用。</p>
     */
    private TaskPlan.Fallback normalizeFallback(TaskPlan.Fallback fallback) {
        if (fallback == null || !fallback.usable()) {
            return null;
        }
        String type = fallback.type().strip().toLowerCase();
        String toolName = TaskPlan.PlanStep.TYPE_TOOL.equals(type) ? fallback.toolName().strip() : null;
        if (TaskPlan.PlanStep.TYPE_TOOL.equals(type) && !PlannerService.BUILTIN_TOOLS.containsKey(toolName)) {
            return null;
        }
        List<String> kbIds = TaskPlan.PlanStep.TYPE_KNOWLEDGE.equals(type)
                ? fallback.knowledgeIds().stream().filter(id -> id != null && !id.isBlank()).toList()
                : List.of();
        return new TaskPlan.Fallback(type, toolName, kbIds, fallback.prompt(), fallback.reason());
    }

    /** 摘要：用户手改后不信任模型摘要，按步骤数重新生成一句 */
    private String summary(TaskPlan current, List<TaskPlan.PlanStep> steps) {
        String phases = steps.stream()
                .map(TaskPlan.PlanStep::phase)
                .filter(p -> p != null && !p.isBlank())
                .distinct()
                .reduce((a, b) -> a + " → " + b)
                .orElse("");
        return phases.isBlank() ? "共 " + steps.size() + " 步" : phases + "（共 " + steps.size() + " 步）";
    }

    /** 供执行器校验：所有依赖步骤是否已成功（断点续跑前置检查，T-M2-13） */
    public List<String> unfinishedDependencies(List<ExecutionNodeEntity> nodes, String stepId) {
        ExecutionNodeEntity self = nodes.stream()
                .filter(n -> stepId.equals(n.getNodeId()))
                .findFirst().orElse(null);
        if (self == null) {
            return List.of();
        }
        List<String> pending = new ArrayList<>();
        for (String dep : TaskViewAssembler.splitDepends(self.getStepDependsOn())) {
            ExecutionNodeEntity depNode = nodes.stream()
                    .filter(n -> dep.equals(n.getNodeId()))
                    .findFirst().orElse(null);
            if (depNode == null || !"SUCCESS".equals(depNode.getStatus())) {
                pending.add(dep);
            }
        }
        return pending;
    }

    /* ============================================================
     * 人工确认决策（T-M2-08）
     * ============================================================ */

    /**
     * 人工确认「通过」：把挂起步骤置为成功，任务回到 RUNNING 等待执行器续跑。
     *
     * <p>为什么把步骤直接置成功而不是重新执行：这个步骤本身是「需要人确认才放行」
     * 的动作，人工点通过就已经完成了它的语义 —— 放行决策已由人做出。
     * 真正的对外动作如果还需要执行，应把它拆成确认步骤之后的下一个步骤。</p>
     *
     * <p>注意这里不启动执行线程：启停由 Controller 决定，
     * 保证「状态落库」与「线程调度」两步职责清晰、可以分别测试。</p>
     */
    @Transactional
    public void markHitlApproved(ExecutionEntity task, String stepId, String opinion) {
        ExecutionNodeEntity row = taskStore.node(task.getId(), stepId)
                .orElseThrow(() -> BizException.conflict("待确认步骤已不存在，无法放行：" + stepId));
        // 失败转人工（T-M2-09）与高风险确认（T-M2-08）共用本方法：
        // 前者节点可能已是 FAILED，续跑位点已在 escalate 时指向「下一步」；
        // 后者节点是 WAITING，放行后位点必须指向「下一步」而不是本步，
        // 否则会从原地重跑（状态已 SUCCESS 仍被再次执行）。
        boolean failedEscalation = "FAILED".equals(row.getStatus());
        boolean alreadyApproved = "SUCCESS".equals(row.getStatus());
        if (!failedEscalation && !alreadyApproved) {
            row.setStatus("SUCCESS");
            row.setOutputJson("人工确认通过" + (opinion == null || opinion.isBlank() ? "" : "：" + opinion));
            row.setFinishedAt(java.time.LocalDateTime.now());
            taskStore.nodeRepository().save(row);
        } else if (failedEscalation) {
            row.setErrorMessage(null);
            row.setOutputJson("人工确认放行" + (opinion == null || opinion.isBlank() ? "" : "：" + opinion)
                    + "（该步执行失败，已由人工决定继续后续步骤）");
            row.setFinishedAt(java.time.LocalDateTime.now());
            taskStore.nodeRepository().save(row);
        }
        // 清理挂起标记：步骤已放行，任务从该步之后继续
        // 计划状态必须回到 CONFIRMED：放行后紧接着调用 TaskExecutor.start 续跑，
        // 而 start 的守卫是「planStatus=EXECUTING 且 status=RUNNING 即视为重复启动」。
        // 这里若继续保留 EXECUTING，续跑会被 409 拒掉，任务就永远停在 RUNNING。
        task.setStatus(TaskStatus.RUNNING.name());
        task.setPlanStatus(PlanStatus.CONFIRMED);
        task.setHitlNodeId(null);
        task.setHitlApproved(true);
        task.setHitlOpinion(opinion);
        task.setCurrentNodeLabel(null);
        // 续跑位点必须显式指向挂起步骤的下一步：本方法与 TaskExecutor.start 处于同一事务，
        // start 内的 nextResumeSeq 读不到上面尚未提交的节点状态，会误判为「挂起步骤仍未完成」
        // 而把位点回落到该步自身。用 GREATEST 语义避免位点回退（确认放行多次时不会退回去）。
        task.setResumeSeq(Math.max(task.getResumeSeq(), row.getSeq() + 1));
        taskStore.save(task);
    }

    /**
     * 人工确认「驳回」：挂起步骤记失败，任务终止为已取消。
     *
     * <p>驳回不是系统故障，而是用户的主动决策，所以状态用 CANCELLED 而不是 FAILED ——
     * 前者在列表中代表「人决定不做了」，后者代表「出错了」，两者运维含义完全不同。
     * 驳回意见写入 stop_reason，前端能看到是谁因为什么驳回的。</p>
     */
    @Transactional
    public void markHitlRejected(ExecutionEntity task, String stepId, String opinion) {
        ExecutionNodeEntity row = taskStore.node(task.getId(), stepId)
                .orElseThrow(() -> BizException.conflict("待确认步骤已不存在，无法驳回：" + stepId));
        String reason = "人工确认驳回" + (opinion == null || opinion.isBlank() ? "" : "：" + opinion);
        row.setStatus("FAILED");
        row.setErrorMessage(reason);
        row.setFinishedAt(java.time.LocalDateTime.now());
        taskStore.nodeRepository().save(row);
        task.setStatus(TaskStatus.CANCELLED.name());
        task.setHitlApproved(false);
        task.setHitlOpinion(opinion);
        task.setHitlNodeId(null);
        task.setStopReason(reason);
        task.setFinishedAt(java.time.LocalDateTime.now());
        taskStore.save(task);
    }
}

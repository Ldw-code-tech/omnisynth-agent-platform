package com.omnisynth.planner;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.BizException;
import com.omnisynth.engine.ExecutionEntity;
import com.omnisynth.engine.ExecutionNodeEntity;
import com.omnisynth.workspace.WorkspaceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 任务分支（T-M2-12）。
 *
 * <h3>业务场景</h3>
 * <p>一个任务跑到第 5 步「制定推广方案」时，用户想换个方向试试，但又不敢在原任务上直接改
 * —— 原任务的结果还要留档对比。分支就是为此而生：<b>从已完成的部分派生出新任务</b>，
 * 前面的成果直接继承（不重跑、不重复烧 Token），后续步骤可以自由改方向。</p>
 *
 * <h3>继承关系</h3>
 * <ul>
 *   <li><b>计划继承</b>：父任务的计划原样复制，版本号从头计；</li>
 *   <li><b>成果继承</b>：{@code fromSeq} 之前的成功步骤直接以 SUCCESS 写入子任务节点行，
 *       输出与产物一并继承 —— 这就是「继承记忆」；</li>
 *   <li><b>文件继承</b>：子任务复用父任务的工作空间（不复制文件），
 *       保证继承的产物路径可直接读取，避免大文件在分支时被整体拷贝；</li>
 *   <li><b>血缘可追溯</b>：子任务记录 {@code parentExecutionId} 与 {@code branchFromSeq}，
 *       父任务可通过反向查询列出全部派生分支，形成完整的 lineage 链。</li>
 * </ul>
 *
 * <p>分支点必须落在「已完成步骤之后」：从中间某步切开会让后续步骤的依赖悬空，
 * 因此 {@code fromSeq} 会自动校正到从该序号起的第一个待执行步骤。</p>
 */
@Service
public class TaskBranchService {

    private static final Logger log = LoggerFactory.getLogger(TaskBranchService.class);

    private final TaskStore taskStore;
    private final WorkspaceService workspaceService;
    private final AuditService auditService;

    public TaskBranchService(TaskStore taskStore, WorkspaceService workspaceService, AuditService auditService) {
        this.taskStore = taskStore;
        this.workspaceService = workspaceService;
        this.auditService = auditService;
    }

    /**
     * 从父任务派生分支（T-M2-12）。
     *
     * @param parent  父任务（已通过 taskStore.require 校验租户）
     * @param request 分支请求：fromSeq 分叉点、title 分支标题
     * @return 新分支任务视图
     */
    @Transactional
    public ExecutionEntity branch(ExecutionEntity parent, TaskDtos.BranchTaskRequest request) {
        TaskPlan parentPlan = taskStore.readPlan(parent)
                .orElseThrow(() -> BizException.conflict("父任务尚无计划，无法派生分支"));
        List<ExecutionNodeEntity> parentRows = taskStore.nodes(parent.getId());
        if (parentRows.isEmpty()) {
            throw BizException.conflict("父任务尚未执行，没有可继承的成果");
        }

        // 分叉点：默认取「最后一个成功步骤之后」，即整段继承已完成成果
        int fromSeq = resolveFromSeq(parentRows, request == null ? null : request.fromSeq());
        String title = request == null || request.title() == null || request.title().isBlank()
                ? TaskStore.titleOf(parent.getGoal()) + "（分支）"
                : request.title().strip();
        String goal = parentPlan.goal() == null || parentPlan.goal().isBlank() ? parent.getGoal() : parentPlan.goal();

        // 1) 建任务骨架：复用同一工作空间，保证继承的产物路径可读
        ExecutionEntity child = taskStore.create(goal, readBudget(parent), parent.getWorkspaceId(), null);
        child.setWorkflowName(title);
        child.setParentExecutionId(parent.getId());
        child.setBranchFromSeq(fromSeq);
        child.setTriggerType("分支");
        // 分支沿用父任务的控制闸配置：避免分支绕开预算限制
        child.setBudgetJson(parent.getBudgetJson());
        taskStore.save(child);

        // 2) 继承计划：父计划原样复制，版本归零（子任务是独立的一条执行线）
        TaskPlan childPlan = new TaskPlan(goal, parentPlan.summary(), 1, parentPlan.stepsOrEmpty());
        taskStore.savePlan(child, childPlan);

        // 3) 继承成果：分叉点之前的成功步骤直接置 SUCCESS，下游保持 PENDING
        List<ExecutionNodeEntity> inherit = new ArrayList<>();
        int inherited = 0;
        for (ExecutionNodeEntity row : parentRows) {
            if (row.getSeq() >= fromSeq) {
                break;
            }
            if (!"SUCCESS".equals(row.getStatus())) {
                // 父任务该步本身没成功（失败/跳过），不继承其结果，子任务会重新执行
                continue;
            }
            ExecutionNodeEntity copy = new ExecutionNodeEntity();
            copy.setExecutionId(child.getId());
            copy.setNodeId(row.getNodeId());
            copy.setNodeLabel(row.getNodeLabel());
            copy.setSeq(row.getSeq());
            copy.setNodeType(row.getNodeType());
            copy.setStepType(row.getStepType());
            copy.setStepDependsOn(row.getStepDependsOn());
            copy.setPhase(row.getPhase());
            copy.setStatus("SUCCESS");
            copy.setOutputJson(row.getOutputJson());
            copy.setArtifactsJson(row.getArtifactsJson());
            copy.setDurationMs(0L);
            copy.setStartedAt(row.getStartedAt());
            copy.setFinishedAt(LocalDateTime.now());
            inherit.add(copy);
            inherited++;
        }
        if (!inherit.isEmpty()) {
            taskStore.nodeRepository().saveAll(inherit);
        }
        child.setFinishedNodes(inherited);
        child.setTotalNodes(parentPlan.stepsOrEmpty().size());
        // 续跑位点：从分叉点开始，继承的步骤不会再被执行
        child.setResumeSeq(fromSeq);
        taskStore.save(child);

        log.info("任务分支已创建：parent={} child={} fromSeq={} inherited={}",
                parent.getId(), child.getId(), fromSeq, inherited);
        auditService.success("派生任务分支", child.getId(), "任务",
                "源自父任务 " + parent.getId() + " · 分叉点第 " + fromSeq + " 步 · 继承 " + inherited + " 步成果");
        return child;
    }

    /**
     * 校正分叉点：确保它落在「已完成段之后」。
     *
     * <p>取值规则：请求值 ≤0 时取第一个未成功步骤的序号（即整段继承）；
     * 请求值本身落在已完成区间内时，向后推到第一个未成功的步骤 —— 否则继承段会出现空洞，
     * 下游步骤的依赖会悬空。</p>
     */
    private int resolveFromSeq(List<ExecutionNodeEntity> rows, Integer requested) {
        int firstPending = rows.get(rows.size() - 1).getSeq() + 1;
        for (ExecutionNodeEntity row : rows) {
            if (!"SUCCESS".equals(row.getStatus())) {
                firstPending = row.getSeq();
                break;
            }
        }
        if (requested == null || requested <= 0) {
            return firstPending;
        }
        // 请求落在已完成段内：推到第一个未成功步骤，避免继承出现空洞
        return requested < firstPending ? firstPending : requested;
    }

    /** 父任务的控制闸配置：解析失败回落默认值 */
    private TaskBudget readBudget(ExecutionEntity parent) {
        try {
            if (parent.getBudgetJson() != null && !parent.getBudgetJson().isBlank()) {
                com.fasterxml.jackson.databind.JsonNode node = taskStore.parse(parent.getBudgetJson());
                if (node != null && !node.isNull() && !node.isMissingNode()) {
                    return new TaskBudget(
                            node.path("maxSteps").asInt(TaskBudget.DEFAULT_MAX_STEPS),
                            node.path("tokenBudget").asLong(TaskBudget.DEFAULT_TOKEN_BUDGET),
                            node.path("timeoutSeconds").asInt(TaskBudget.DEFAULT_TIMEOUT_SECONDS));
                }
            }
        } catch (Exception e) {
            log.warn("解析父任务控制闸配置失败，使用默认值：{}", e.getMessage());
        }
        return TaskBudget.defaults();
    }

    /**
     * 查询派生血缘（T-M2-12 验收「分支与父任务 lineage 可追溯」）：
     * 列出所有从该任务派生出的分支，以及每个分支的分叉点。
     */
    public List<TaskDtos.BranchView> descendants(ExecutionEntity parent) {
        List<TaskDtos.BranchView> views = new ArrayList<>();
        for (ExecutionEntity child : taskStore.listChildren(parent.getId())) {
            views.add(new TaskDtos.BranchView(
                    child.getId(),
                    child.getWorkflowName(),
                    child.getGoal(),
                    child.getStatus(),
                    TaskStatus.parse(child.getStatus()).text(),
                    child.getBranchFromSeq(),
                    TaskViewAssembler.format(child.getStartedAt())));
        }
        return views;
    }
}

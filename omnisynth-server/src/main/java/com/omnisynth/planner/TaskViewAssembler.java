package com.omnisynth.planner;

import com.fasterxml.jackson.databind.JsonNode;
import com.omnisynth.engine.ExecutionEntity;
import com.omnisynth.engine.ExecutionNodeEntity;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 任务视图组装器（T-M2-01 / T-M2-03 / T-M2-06）。
 *
 * <p>把「任务主记录 + 计划定义 + 执行节点行」三者合并成前端可直接渲染的
 * {@link TaskDtos.TaskView}。合并逻辑集中在这里，Controller 与 SSE 推送
 * 共用同一份组装代码，避免两处口径不一致导致前端显示跳变。</p>
 */
@Component
public class TaskViewAssembler {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final TaskStore taskStore;

    public TaskViewAssembler(TaskStore taskStore) {
        this.taskStore = taskStore;
    }

    /**
     * 组装任务详情。
     *
     * <p>步骤视图的优先级：以执行节点行（真实运行态）为准，
     * 计划定义只提供「标题 / 说明 / 类型 / 依赖」等静态信息。
     * 节点行缺失的计划步骤也会被渲染出来（状态 PENDING），
     * 这样用户改完计划立刻能在预览页看到新增步骤。</p>
     */
    public TaskDtos.TaskView toView(ExecutionEntity task) {
        TaskPlan plan = taskStore.readPlan(task).orElse(null);
        List<ExecutionNodeEntity> rows = taskStore.nodes(task.getId());
        TaskBudget budget = readBudget(task);

        Map<String, TaskPlan.PlanStep> defined = new LinkedHashMap<>();
        if (plan != null) {
            for (TaskPlan.PlanStep step : plan.stepsOrEmpty()) {
                defined.put(step.stepId(), step);
            }
        }

        List<TaskDtos.StepView> steps = new ArrayList<>();
        int finished = 0;
        for (ExecutionNodeEntity row : rows) {
            TaskPlan.PlanStep def = defined.remove(row.getNodeId());
            TaskDtos.StepView view = toStepView(row, def);
            if (isStepFinished(row.getStatus())) {
                finished++;
            }
            steps.add(view);
        }
        // 计划里定义但尚无节点行的步骤（用户新加、尚未同步）：以 PENDING 展示
        int seq = steps.size();
        for (TaskPlan.PlanStep def : defined.values()) {
            steps.add(new TaskDtos.StepView(def.stepId(), null, ++seq, def.title(), def.detail(),
                    def.stepType(), def.toolName(), def.dependsOnOrEmpty(), def.phase(), def.risky(),
                    "PENDING", "待执行", 0L, 0, null, null, null, null));
        }

        return new TaskDtos.TaskView(
                task.getId(),
                task.getGoal(),
                plan == null ? null : plan.summary(),
                task.getStatus(),
                TaskStatus.parse(task.getStatus()).text(),
                task.getPlanStatus(),
                task.getTriggerType(),
                task.getInitiator(),
                progress(task, steps.size(), finished),
                steps.size(),
                finished,
                task.isTaskMode(),
                task.getWorkspaceId(),
                task.getParentExecutionId(),
                task.getBranchFromSeq(),
                task.getUsedTokens(),
                budget.tokenBudget(),
                budget.maxSteps(),
                budget.timeoutSeconds(),
                task.getStopReason(),
                task.getErrorMessage(),
                format(task.getStartedAt()),
                format(task.getFinishedAt()),
                task.getCurrentNodeLabel(),
                task.getHitlNodeId(),
                task.getHitlNodeId() != null && !task.getHitlNodeId().isBlank(),
                steps);
    }

    /** 单步视图：运行态取节点行，静态信息优先取计划定义 */
    private TaskDtos.StepView toStepView(ExecutionNodeEntity row, TaskPlan.PlanStep def) {
        String stepId = row.getNodeId();
        String title = def != null ? def.title() : row.getNodeLabel();
        String detail = def != null ? def.detail() : null;
        String stepType = def != null ? def.stepType() : row.getStepType();
        String toolName = def != null ? def.toolName() : null;
        List<String> dependsOn = def != null ? def.dependsOnOrEmpty() : splitDepends(row.getStepDependsOn());
        String phase = def != null ? def.phase() : row.getPhase();
        boolean risky = def != null && def.risky();
        return new TaskDtos.StepView(
                stepId,
                row.getId(),
                row.getSeq(),
                title,
                detail,
                stepType,
                toolName,
                dependsOn,
                phase,
                risky,
                row.getStatus(),
                stepStatusText(row.getStatus()),
                row.getDurationMs(),
                row.getRetryCount(),
                row.getOutputJson(),
                row.getErrorMessage(),
                format(row.getStartedAt()),
                format(row.getFinishedAt()));
    }

    /** 进度百分比：成功直接 100；其余按已完成步骤数计算，上限 99 避免「跑完显示 100 但未成功」 */
    private int progress(ExecutionEntity task, int total, int finished) {
        if ("SUCCESS".equals(task.getStatus())) {
            return 100;
        }
        if (total <= 0) {
            return 0;
        }
        return Math.min(99, (int) Math.round(finished * 100.0 / total));
    }

    /** 步骤状态中文文案 */
    public static String stepStatusText(String status) {
        if (status == null) {
            return "待执行";
        }
        return switch (status) {
            case "PENDING" -> "待执行";
            case "RUNNING" -> "执行中";
            case "SUCCESS" -> "已完成";
            case "WAITING" -> "待确认";
            case "FAILED" -> "已失败";
            case "SKIPPED" -> "已跳过";
            default -> status;
        };
    }

    /** 步骤是否算「已推进」（成功 / 跳过都算推进，失败不算） */
    private boolean isStepFinished(String status) {
        return "SUCCESS".equals(status) || "SKIPPED".equals(status);
    }

    /** 读取任务控制闸配置，解析失败回落默认值 */
    public TaskBudget readBudget(ExecutionEntity task) {
        JsonNode node = taskStore.parse(task.getBudgetJson());
        if (node == null || node.isMissingNode() || node.isNull()) {
            return TaskBudget.defaults();
        }
        return new TaskBudget(
                node.path("maxSteps").asInt(TaskBudget.DEFAULT_MAX_STEPS),
                node.path("tokenBudget").asLong(TaskBudget.DEFAULT_TOKEN_BUDGET),
                node.path("timeoutSeconds").asInt(TaskBudget.DEFAULT_TIMEOUT_SECONDS));
    }

    /** 依赖串拆列表 */
    public static List<String> splitDepends(String dependsOn) {
        if (dependsOn == null || dependsOn.isBlank()) {
            return List.of();
        }
        List<String> list = new ArrayList<>();
        for (String part : dependsOn.split(",")) {
            String trimmed = part.strip();
            if (!trimmed.isEmpty()) {
                list.add(trimmed);
            }
        }
        return list;
    }

    /** 时间格式化：null 安全 */
    public static String format(LocalDateTime time) {
        return time == null ? null : TIME_FMT.format(time);
    }
}

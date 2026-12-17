package com.omnisynth.planner;

import com.fasterxml.jackson.databind.JsonNode;
import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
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
    /** 智能体名称来源：任务绑定了智能体时回填 agentName 供前端展示（T-M3-01） */
    private final AgentRepository agentRepository;

    public TaskViewAssembler(TaskStore taskStore, AgentRepository agentRepository) {
        this.taskStore = taskStore;
        this.agentRepository = agentRepository;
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
                    "PENDING", "待执行", 0L, 0, null, null, null, null,
                    false, null, null, false, List.of()));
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
                taskStore.outputFormat(task),
                task.getAgentId(),
                agentName(task.getAgentId()),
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

    /** 绑定智能体名称：未绑定或智能体已删除时返回 null */
    private String agentName(String agentId) {
        if (agentId == null || agentId.isBlank()) {
            return null;
        }
        return agentRepository.findById(agentId).map(AgentEntity::getName).orElse(null);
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
        // 降级记录（T-M2-09）：解析失败不影响步骤展示，只是看不到降级路径
        JsonNode degrade = taskStore.parse(row.getDegradeJson());
        boolean degraded = degrade != null && !degrade.isMissingNode() && !degrade.isNull();
        String degradeReason = degraded ? degrade.path("reason").asText(null) : null;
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
                format(row.getFinishedAt()),
                degraded,
                degraded ? degrade.path("type").asText(null) : null,
                degradeReason,
                degraded && degrade.path("succeeded").asBoolean(false),
                artifacts(row, stepId, title));
    }

    /** 步骤产物清单（T-M2-10）：节点行里存的是产物数组的 JSON，这里还原成可下载的视图 */
    private List<TaskDtos.ArtifactView> artifacts(ExecutionNodeEntity row, String stepId, String stepTitle) {
        JsonNode node = taskStore.parse(row.getArtifactsJson());
        if (node == null || !node.isArray() || node.isEmpty()) {
            return List.of();
        }
        List<TaskDtos.ArtifactView> views = new ArrayList<>();
        for (JsonNode item : node) {
            String path = item.path("path").asText(null);
            String fileName = item.path("fileName").asText(path == null ? "产物" : path);
            views.add(new TaskDtos.ArtifactView(
                    stepId,
                    stepTitle,
                    fileName,
                    path,
                    item.path("size").asLong(0),
                    downloadUrl(row.getExecutionId(), path)));
        }
        return views;
    }

    /** 产物下载地址：走工作空间文件下载接口，path 作为查询参数以兼容多级目录 */
    private String downloadUrl(String taskId, String path) {
        if (path == null || path.isBlank()) {
            return null;
        }
        return "/api/v1/tasks/" + taskId + "/artifacts/download?path=" + encode(path);
    }

    /** 查询参数编码：文件名可能含中文与空格，必须编码后再拼 URL */
    private String encode(String value) {
        return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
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

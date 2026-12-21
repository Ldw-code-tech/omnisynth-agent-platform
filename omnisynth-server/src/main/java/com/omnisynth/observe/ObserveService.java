package com.omnisynth.observe;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.developer.DevUsageEntity;
import com.omnisynth.developer.DevUsageRepository;
import com.omnisynth.engine.ExecutionEntity;
import com.omnisynth.engine.ExecutionNodeEntity;
import com.omnisynth.engine.ExecutionRepository;
import com.omnisynth.planner.TaskStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 可观测中心查询服务（T-M10-03 / T-M10-04）。
 *
 * <p>数据全部来自既有的 {@code os_execution} + {@code os_execution_node}：
 * 一个执行是一棵「步骤时间轴」，每一步的调用明细（模型 / 工具 / 知识 / 交付）
 * 挂在同一条节点行上。因此不新建 trace 表，也不存在两套数据对不上的问题。</p>
 */
@Service
public class ObserveService {

    private static final Logger log = LoggerFactory.getLogger(ObserveService.class);
    private static final DateTimeFormatter PERIOD_FMT = DateTimeFormatter.ofPattern("yyyy-MM");
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    /** 单次查询返回的执行条数上限，避免一次拉全表 */
    private static final int MAX_RUNS = 50;

    private final ExecutionRepository executionRepository;
    private final TaskStore taskStore;
    private final DevUsageRepository usageRepository;
    private final ObjectMapper objectMapper;

    public ObserveService(ExecutionRepository executionRepository, TaskStore taskStore,
                          DevUsageRepository usageRepository, ObjectMapper objectMapper) {
        this.executionRepository = executionRepository;
        this.taskStore = taskStore;
        this.usageRepository = usageRepository;
        this.objectMapper = objectMapper;
    }

    /**
     * 查询最近执行列表（任务 + 工作流两个维度）。
     *
     * @param kind   维度过滤：task / workflow / 空表示全部
     * @param status 状态过滤，空表示全部
     */
    @Transactional(readOnly = true)
    public List<ObserveDtos.TraceRun> runs(String kind, String status) {
        List<ExecutionEntity> rows = executionRepository.findTop50ByOrderByStartedAtDesc();
        List<ObserveDtos.TraceRun> result = new ArrayList<>();
        for (ExecutionEntity row : rows) {
            String rowKind = kindOf(row);
            if (kind != null && !kind.isBlank() && !kind.equalsIgnoreCase(rowKind)) {
                continue;
            }
            if (status != null && !status.isBlank() && !status.equalsIgnoreCase(row.getStatus())) {
                continue;
            }
            result.add(toRun(row, List.of()));
            if (result.size() >= MAX_RUNS) {
                break;
            }
        }
        return result;
    }

    /** 单个执行的完整 trace：顶部摘要 + 步骤时间轴 + 每步调用明细 */
    @Transactional(readOnly = true)
    public ObserveDtos.TraceRun detail(String executionId) {
        ExecutionEntity execution = executionRepository.findById(executionId)
                .orElseThrow(() -> com.omnisynth.common.BizException.notFound("执行记录不存在：" + executionId));
        return toRun(execution, steps(executionId));
    }

    /** 成本归因看板：按账期取各维度汇总 */
    @Transactional(readOnly = true)
    public ObserveDtos.CostSummary cost(String period, String dimension) {
        String target = period == null || period.isBlank()
                ? LocalDate.now().format(PERIOD_FMT) : period;
        List<DevUsageEntity> rows = usageRepository.findByPeriodAndDimension(target,
                dimension == null || dimension.isBlank() ? "tenant" : dimension);
        List<ObserveDtos.CostRow> views = rows.stream()
                .map(row -> new ObserveDtos.CostRow(row.getDimension(), row.getDimensionId(),
                        row.getCalls(), row.getTokens()))
                .toList();
        long calls = views.stream().mapToLong(ObserveDtos.CostRow::calls).sum();
        long tokens = views.stream().mapToLong(ObserveDtos.CostRow::tokens).sum();
        return new ObserveDtos.CostSummary(target, calls, tokens, views);
    }

    private List<ObserveDtos.TraceStep> steps(String executionId) {
        List<ExecutionNodeEntity> rows = new ArrayList<>(taskStore.nodes(executionId));
        rows.sort((a, b) -> Integer.compare(a.getSeq(), b.getSeq()));
        List<ObserveDtos.TraceStep> steps = new ArrayList<>(rows.size());
        for (ExecutionNodeEntity row : rows) {
            JsonNode meta = readMeta(row.getTraceMetaJson());
            steps.add(new ObserveDtos.TraceStep(
                    row.getNodeId(),
                    row.getNodeLabel(),
                    // 未采集到的老节点按节点类型降级展示，前端不必区分「有没有 trace」
                    row.getTraceType() == null ? row.getNodeType() : row.getTraceType(),
                    row.getTraceTarget(),
                    row.getStatus(),
                    textOf(meta, "input"),
                    textOf(meta, "output") != null ? textOf(meta, "output") : row.getOutputJson(),
                    row.getErrorMessage() != null ? row.getErrorMessage() : textOf(meta, "error"),
                    textOf(meta, "traceId"),
                    row.getDurationMs(),
                    // 存量节点 tokens 列为 NULL（M10 之前执行的行），按 0 降级展示
                    row.getPromptTokens() != null ? row.getPromptTokens() : 0L,
                    row.getCompletionTokens() != null ? row.getCompletionTokens() : 0L,
                    row.getStartedAt() == null ? null : row.getStartedAt().format(TIME_FMT)));
        }
        return steps;
    }

    private ObserveDtos.TraceRun toRun(ExecutionEntity execution, List<ObserveDtos.TraceStep> steps) {
        String kind = kindOf(execution);
        String name = "task".equals(kind) && execution.getGoal() != null && !execution.getGoal().isBlank()
                ? execution.getGoal() : execution.getWorkflowName();
        long tokens = steps.isEmpty() ? execution.getUsedTokens()
                : steps.stream().mapToLong(step -> step.promptTokens() + step.completionTokens()).sum();
        return new ObserveDtos.TraceRun(
                execution.getId(),
                name,
                kind,
                execution.getStatus(),
                execution.getTenantId(),
                execution.getInitiator(),
                execution.getAgentId(),
                execution.getStartedAt() == null ? null : execution.getStartedAt().format(TIME_FMT),
                execution.getDurationMs(),
                tokens,
                steps);
    }

    /** 执行形态：任务与工作流共用一张表，以 execMode 区分 */
    private String kindOf(ExecutionEntity execution) {
        return "TASK".equalsIgnoreCase(execution.getExecMode()) ? "task" : "workflow";
    }

    private JsonNode readMeta(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            log.debug("trace 明细 JSON 解析失败，按空处理：{}", e.getMessage());
            return null;
        }
    }

    private String textOf(JsonNode node, String field) {
        if (node == null || !node.hasNonNull(field)) {
            return null;
        }
        JsonNode value = node.get(field);
        return value.isValueNode() ? value.asText() : value.toString();
    }

    /** 账期格式，供控制层校验入参 */
    static String currentPeriod() {
        return LocalDate.now().format(PERIOD_FMT);
    }

    /** 供前端展示「最后一次采集时间」的口径说明 */
    static String nowText() {
        return LocalDateTime.now().format(TIME_FMT);
    }
}

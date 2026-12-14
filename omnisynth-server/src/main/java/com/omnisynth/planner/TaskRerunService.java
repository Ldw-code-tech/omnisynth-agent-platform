package com.omnisynth.planner;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.BizException;
import com.omnisynth.engine.ExecutionEntity;
import com.omnisynth.engine.ExecutionNodeEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * 任务内编辑重跑（T-M2-11）。
 *
 * <h3>要解决的问题</h3>
 * <p>任务执行到一半发现「第三阶段的分析方向不对」，用户既不想推翻整个任务重来，
 * 也不能直接重跑整条流程 —— 前面阶段的成果已经付过 Token 了。正确做法是：
 * <b>在同一任务内，从某个阶段（phase）起重跑后面的步骤</b>，前面阶段的产物保持不动。</p>
 *
 * <h3>重跑语义</h3>
 * <ul>
 *   <li><b>按阶段定位</b>：命中 phase 的第一个步骤即为重跑起点；
 *       也支持直接指定 stepId（精确到步）；</li>
 *   <li><b>状态回滚</b>：起点及之后的节点一律重置为 PENDING 并清空输出/产物/错误，
 *       起点之前的节点保持 SUCCESS 不动 —— 这就是「不重复已成功步骤」的核心（兼容 T-M2-13）；</li>
 *   <li><b>产物覆盖</b>：交付步骤写文件时走工作空间的覆盖语义（同一路径复用记录），
 *       因此重跑不会产生「结果.md / 结果(1).md / 结果(2).md」这类重复产物。</li>
 * </ul>
 *
 * <p>执行中不允许重跑：必须先取消，避免「一边跑一边改状态」造成状态机错乱。</p>
 */
@Service
public class TaskRerunService {

    private static final Logger log = LoggerFactory.getLogger(TaskRerunService.class);

    private final TaskStore taskStore;
    private final AuditService auditService;

    public TaskRerunService(TaskStore taskStore, AuditService auditService) {
        this.taskStore = taskStore;
        this.auditService = auditService;
    }

    /**
     * 编辑重跑：把指定阶段（或步骤）及其下游回滚为待执行。
     *
     * <p>只做「状态回滚」，不直接拉起执行：回滚后由用户点「开始执行」再跑，
     * 与计划确认闸的节奏一致，也避免误点后立刻消耗 Token。</p>
     *
     * @param task    任务（已通过 taskStore.require 校验租户）
     * @param request 重跑请求：phase 或 stepId 二选一
     * @return 回滚后的任务主记录（视图由 Controller 统一组装）
     */
    @Transactional
    public ExecutionEntity rerunStage(ExecutionEntity task, TaskDtos.RerunStageRequest request) {
        if (request == null || (isBlank(request.phase()) && isBlank(request.stepId()))) {
            throw BizException.badRequest("请指定要重跑的阶段（phase）或步骤（stepId）");
        }
        // 执行中不允许重跑：先取消再改，防止与后台线程竞争写同一批节点行
        if (TaskStatus.RUNNING.name().equals(task.getStatus())) {
            throw BizException.conflict("任务正在执行中，请先取消任务再重跑阶段");
        }
        TaskPlan plan = taskStore.readPlan(task)
                .orElseThrow(() -> BizException.conflict("任务尚无计划，无法重跑"));

        List<ExecutionNodeEntity> rows = taskStore.nodes(task.getId());
        if (rows.isEmpty()) {
            throw BizException.conflict("任务尚未执行，没有可重跑的阶段");
        }
        int startSeq = resolveStartSeq(plan, rows, request);
        List<ExecutionNodeEntity> reset = new ArrayList<>();
        for (ExecutionNodeEntity row : rows) {
            if (row.getSeq() < startSeq) {
                // 起点之前：保持成功态不重跑（若此前失败/跳过，说明依赖链已断，一并重置更安全）
                if ("SUCCESS".equals(row.getStatus())) {
                    continue;
                }
            }
            resetNode(row);
            reset.add(row);
        }
        taskStore.nodeRepository().saveAll(reset);

        // 回滚后任务回到「可执行」状态：清空终态痕迹，续跑位点指向起点，
        // 这样用户点「开始执行」时执行器会从起点继续，前面的成功步骤不再重跑。
        //
        // 这里刻意不走 TaskStatus.requireTransition：状态机是「单向推进」的语义，
        // 终态（SUCCESS/FAILED/CANCELLED）没有出口；而「编辑重跑」本质上是在同一任务内
        // 开启一轮新的执行，是唯一被允许的终态复位场景，因此在此就地复位并清理终态痕迹。
        task.setStatus(TaskStatus.RUNNING.name());
        task.setPlanStatus(PlanStatus.CONFIRMED);
        task.setResumeSeq(startSeq);
        task.setHitlNodeId(null);
        task.setHitlApproved(null);
        task.setHitlOpinion(null);
        task.setStopReason(null);
        task.setErrorMessage(null);
        task.setCurrentNodeLabel(null);
        task.setFinishedAt(null);
        task.setDurationMs(0L);
        taskStore.save(task);

        String target = isBlank(request.stepId()) ? "阶段「" + request.phase() + "」" : "步骤 " + request.stepId();
        log.info("任务阶段重跑已回滚：taskId={} target={} startSeq={} reset={}",
                task.getId(), target, startSeq, reset.size());
        auditService.success("重跑任务阶段", task.getId(), "任务",
                target + " · 回滚 " + reset.size() + " 步 · 从第 " + startSeq + " 步开始"
                        + (isBlank(request.reason()) ? "" : " · 原因：" + request.reason()));
        return task;
    }

    /**
     * 计算重跑起点序号。
     *
     * <p>优先精确到步骤；否则按阶段名匹配。阶段名匹配不到时，退回「按步骤标题模糊匹配」，
     * 因为用户在前端看到的是步骤标题，未必记得 phase 名。</p>
     */
    private int resolveStartSeq(TaskPlan plan, List<ExecutionNodeEntity> rows, TaskDtos.RerunStageRequest request) {
        if (!isBlank(request.stepId())) {
            String stepId = request.stepId().strip();
            ExecutionNodeEntity row = rows.stream()
                    .filter(r -> stepId.equals(r.getNodeId()))
                    .findFirst()
                    .orElseThrow(() -> BizException.badRequest("步骤不存在：" + stepId));
            return row.getSeq();
        }
        String phase = request.phase().strip();
        for (ExecutionNodeEntity row : rows) {
            if (phase.equals(row.getPhase())) {
                return row.getSeq();
            }
        }
        // 阶段名没命中：再用计划里的 phase 与标题做一次宽松匹配
        for (TaskPlan.PlanStep step : plan.stepsOrEmpty()) {
            boolean phaseHit = step.phase() != null && step.phase().contains(phase);
            boolean titleHit = step.title() != null && step.title().contains(phase);
            if (phaseHit || titleHit) {
                return rows.stream()
                        .filter(r -> step.stepId().equals(r.getNodeId()))
                        .map(ExecutionNodeEntity::getSeq)
                        .findFirst()
                        .orElseThrow(() -> BizException.conflict("阶段对应步骤尚未同步，请先启动一次任务"));
            }
        }
        throw BizException.badRequest("未找到阶段「" + phase + "」，请从任务详情里选择要重跑的步骤");
    }

    /**
     * 节点回滚：清空运行态但保留「静态定义」。
     *
     * <p>清空范围刻意包含 {@code retryCount} 与降级记录：重跑是一次新的执行，
     * 上一轮的「重试 3 次」「已降级」不应污染这一轮的展示。</p>
     */
    private void resetNode(ExecutionNodeEntity row) {
        row.setStatus("PENDING");
        row.setRetryCount(0);
        row.setOutputJson(null);
        row.setArtifactsJson(null);
        row.setDegradeJson(null);
        row.setErrorMessage(null);
        row.setStartedAt(null);
        row.setFinishedAt(null);
        row.setDurationMs(0L);
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}

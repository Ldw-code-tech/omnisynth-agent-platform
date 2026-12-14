package com.omnisynth.planner;

import com.omnisynth.engine.ExecutionEntity;
import com.omnisynth.engine.ExecutionEventHub;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 任务步骤流事件推送器（T-M2-06）。
 *
 * <h3>为什么复用一期事件中心</h3>
 * <p>任务与工作流本质都是「一条主记录 + 若干节点行」，实时推送需求完全一致：
 * 前端只要能在状态变化时收到一条消息即可。因此这里不新建事件中心，
 * 而是复用 {@link ExecutionEventHub}（SSE 通道），以任务 ID 作为通道键
 * （任务存在 {@code os_execution} 主表，ID 全局唯一，不会与工作流执行撞车）。</p>
 *
 * <h3>事件协议</h3>
 * <ul>
 *   <li>{@code snapshot}：连接建立时整包快照（{@link TaskDtos.TaskView}），前端据此全量渲染；</li>
 *   <li>{@code task}：任务级状态变化（启动 / 收口 / 取消 / 等待确认），附带轻量摘要；</li>
 *   <li>{@code step}：步骤级状态变化（开始 / 成功 / 失败 / 跳过），附带该步最新视图；</li>
 *   <li>{@code done}：任务进入终态，服务端关闭连接，前端不再重连。</li>
 * </ul>
 *
 * <p><b>降级原则</b>：任何推送异常都只记日志、不向上抛。推送是「锦上添花」，
 * 绝不能因为某个浏览器断线导致任务执行失败 —— 前端还有 GET 详情接口兜底。</p>
 */
@Component
public class TaskEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(TaskEventPublisher.class);

    /** 事件名：全量快照 */
    public static final String EVENT_SNAPSHOT = "snapshot";
    /** 事件名：任务级状态变化 */
    public static final String EVENT_TASK = "task";
    /** 事件名：步骤级状态变化 */
    public static final String EVENT_STEP = "step";
    /** 事件名：任务终态，连接关闭 */
    public static final String EVENT_DONE = "done";

    private final ExecutionEventHub eventHub;
    private final TaskViewAssembler assembler;
    private final TaskStore taskStore;

    public TaskEventPublisher(ExecutionEventHub eventHub, TaskViewAssembler assembler, TaskStore taskStore) {
        this.eventHub = eventHub;
        this.assembler = assembler;
        this.taskStore = taskStore;
    }

    /**
     * 推送任务级事件。
     *
     * <p>只带摘要字段而不是整包视图：任务级事件触发频繁（每步都会改 currentNodeLabel），
     * 整包视图包含全部步骤输出，体积可能达到几十 KB；前端需要细节时用 step 事件即可。</p>
     *
     * @param taskId   任务 ID（同时是 SSE 通道键）
     * @param reason   本次变化的说明（「开始执行第 3 步」等），前端可直接展示
     */
    public void task(String taskId, String reason) {
        try {
            ExecutionEntity task = taskStore.find(taskId).orElse(null);
            if (task == null) {
                return;
            }
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("taskId", taskId);
            payload.put("status", task.getStatus());
            payload.put("statusText", TaskStatus.parse(task.getStatus()).text());
            payload.put("planStatus", task.getPlanStatus());
            payload.put("progress", progressOf(taskId));
            payload.put("currentNodeLabel", task.getCurrentNodeLabel());
            payload.put("hitlStepId", task.getHitlNodeId());
            payload.put("usedTokens", task.getUsedTokens());
            payload.put("stopReason", task.getStopReason());
            payload.put("errorMessage", task.getErrorMessage());
            payload.put("reason", reason);
            payload.put("at", TaskViewAssembler.format(LocalDateTime.now()));
            eventHub.publish(taskId, EVENT_TASK, payload);
        } catch (Exception e) {
            log.debug("任务事件推送失败（忽略）：taskId={} 原因={}", taskId, e.getMessage());
        }
    }

    /**
     * 推送步骤级事件：附带该步最新视图，前端可直接替换对应步骤卡片，无需重新拉全量。
     *
     * @param taskId 任务 ID
     * @param stepId 步骤 ID
     * @param status 步骤最新状态（RUNNING / SUCCESS / FAILED / SKIPPED / WAITING）
     */
    public void step(String taskId, String stepId, String status) {
        try {
            ExecutionEntity task = taskStore.find(taskId).orElse(null);
            if (task == null) {
                return;
            }
            TaskDtos.TaskView view = assembler.toView(task);
            TaskDtos.StepView stepView = view.steps().stream()
                    .filter(s -> stepId.equals(s.stepId()))
                    .findFirst()
                    .orElse(null);
            if (stepView == null) {
                return;
            }
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("taskId", taskId);
            payload.put("status", status);
            payload.put("progress", view.progress());
            payload.put("finishedSteps", view.finishedSteps());
            payload.put("totalSteps", view.totalSteps());
            payload.put("step", stepView);
            eventHub.publish(taskId, EVENT_STEP, payload);
        } catch (Exception e) {
            log.debug("步骤事件推送失败（忽略）：taskId={} stepId={} 原因={}", taskId, stepId, e.getMessage());
        }
    }

    /**
     * 推送终态并关闭连接。
     *
     * <p>先补一条任务事件（让前端拿到最终 status 与失败原因），再 complete 关闭通道；
     * 关闭后前端 EventSource 会收到流结束，不再自动重连。</p>
     */
    public void done(String taskId, String reason) {
        try {
            task(taskId, reason);
        } finally {
            eventHub.complete(taskId);
        }
    }

    /** 进度百分比：与 {@link TaskViewAssembler} 口径一致，避免前端两个来源显示不一致 */
    private int progressOf(String taskId) {
        try {
            return assembler.toView(taskStore.require(taskId)).progress();
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * 订阅任务事件流（T-M2-06）。
     *
     * <p>连接建立后立刻推送一次 {@code snapshot}，前端首屏不必再发一次详情请求；
     * 若任务已是终态，推完快照直接关闭连接，避免前端为「已结束的任务」长期占着长连接。</p>
     */
    public SseEmitter subscribe(String taskId) {
        ExecutionEntity task = taskStore.require(taskId);
        SseEmitter emitter = eventHub.subscribe(taskId);
        boolean finished = TaskStatus.parse(task.getStatus()).terminal();
        try {
            emitter.send(SseEmitter.event()
                    .name(EVENT_SNAPSHOT)
                    .data(assembler.toView(task)));
        } catch (Exception e) {
            log.debug("任务快照推送失败：taskId={} 原因={}", taskId, e.getMessage());
        }
        if (finished) {
            eventHub.complete(taskId);
        }
        return emitter;
    }
}

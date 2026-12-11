package com.omnisynth.planner;

import com.omnisynth.common.BizException;

import java.util.Set;

/**
 * 任务状态机（T-M2-01）。
 *
 * <p>设计要点：</p>
 * <ol>
 *   <li><b>复用一期状态值</b>：执行主状态沿用 {@code os_execution.status} 的
 *       RUNNING / WAITING_HITL / SUCCESS / FAILED / CANCELLED，不新增数据库枚举，
 *       避免与一期执行引擎的状态判定（{@code isTerminal} 等）产生语义分裂；</li>
 *   <li><b>计划状态独立</b>：任务特有的「计划待确认」不属于执行状态，而是
 *       {@code planStatus} = DRAFT / CONFIRMED / EXECUTING，
 *       因此「计划预览阶段」的执行状态保持 RUNNING 但尚未开始跑步骤；</li>
 *   <li><b>集中守卫</b>：所有状态变更必须经 {@link #requireTransition}，
 *       非法迁移直接抛 409，防止并发点击导致状态错乱。</li>
 * </ol>
 *
 * <p>合法迁移图：</p>
 * <pre>
 *   RUNNING ──┬─→ WAITING_HITL ──┬─→ RUNNING（人工通过，继续推进）
 *             │                  └─→ CANCELLED（人工驳回）
 *             ├─→ SUCCESS
 *             ├─→ FAILED
 *             └─→ CANCELLED
 *   WAITING_HITL 为可逆中间态；SUCCESS / FAILED / CANCELLED 为终态，不可再迁移。
 * </pre>
 */
public enum TaskStatus {

    /** 运行中（含计划待确认、步骤执行中） */
    RUNNING("运行中"),
    /** 等待人工确认（HITL 停点，未确认不推进下游） */
    WAITING_HITL("待人工确认"),
    /** 成功（全部步骤完成且产物已交付） */
    SUCCESS("成功"),
    /** 失败（重试与降级均未挽回） */
    FAILED("失败"),
    /** 已取消（用户主动取消或人工驳回） */
    CANCELLED("已取消");

    private final String text;

    TaskStatus(String text) {
        this.text = text;
    }

    /** 中文展示名（前端步骤流、任务列表直接使用） */
    public String text() {
        return text;
    }

    /** 终态：成功 / 失败 / 已取消，进入后不再接受任何迁移 */
    public boolean terminal() {
        return this == SUCCESS || this == FAILED || this == CANCELLED;
    }

    /** 可从当前状态迁移到的目标状态集合（穷举，便于新增状态时编译期暴露遗漏） */
    public Set<TaskStatus> allowedNext() {
        return switch (this) {
            case RUNNING -> Set.of(WAITING_HITL, SUCCESS, FAILED, CANCELLED);
            case WAITING_HITL -> Set.of(RUNNING, CANCELLED, FAILED);
            // 终态无出口
            case SUCCESS, FAILED, CANCELLED -> Set.of();
        };
    }

    /** 由数据库字符串还原；未知值按 RUNNING 处理（防御历史脏数据导致页面空白） */
    public static TaskStatus parse(String value) {
        if (value == null || value.isBlank()) {
            return RUNNING;
        }
        for (TaskStatus status : values()) {
            if (status.name().equalsIgnoreCase(value)) {
                return status;
            }
        }
        return RUNNING;
    }

    /**
     * 状态迁移守卫。
     *
     * @param from 当前状态
     * @param to   目标状态
     * @throws BizException 409 —— 非法迁移（例如对已成功的任务再执行取消）
     */
    public static void requireTransition(String from, String to) {
        TaskStatus current = parse(from);
        TaskStatus target = parse(to);
        if (current == target) {
            return;
        }
        if (!current.allowedNext().contains(target)) {
            throw BizException.conflict("任务状态不允许从「" + current.text() + "」变更为「" + target.text() + "」");
        }
    }
}

package com.omnisynth.planner;

import com.omnisynth.common.BizException;

/**
 * 计划状态机（T-M2-01）。
 *
 * <p>与执行状态 {@link TaskStatus} 分开：计划是「要不要跑、跑哪一版」的控制面，
 * 执行状态是「跑到哪了」的数据面。两者组合出任务生命周期：</p>
 *
 * <pre>
 *   DRAFT（规划完成，等用户确认/干预）
 *     └─→ CONFIRMED（用户确认，可执行）
 *           └─→ EXECUTING（已提交执行线程）
 *                 ├─→ CONFIRMED（人工暂停 / 断点中断，可再续跑）
 *                 └─→ DRAFT（用户要求重新规划）
 * </pre>
 *
 * <p>约束：未确认的计划（DRAFT）不允许执行，这是「计划预览与干预」的强制闸门。</p>
 */
public final class PlanStatus {

    /** 草稿：规划已产出，等待用户确认或干预 */
    public static final String DRAFT = "DRAFT";
    /** 已确认：用户认可计划，允许执行 */
    public static final String CONFIRMED = "CONFIRMED";
    /** 执行中：已提交执行线程，正在逐步推进 */
    public static final String EXECUTING = "EXECUTING";

    private PlanStatus() {
    }

    /** 中文文案 */
    public static String text(String status) {
        if (status == null) {
            return "草稿";
        }
        return switch (status) {
            case DRAFT -> "待确认";
            case CONFIRMED -> "已确认";
            case EXECUTING -> "执行中";
            default -> status;
        };
    }

    /** 合法迁移守卫：非法迁移抛 409 */
    public static void requireTransition(String from, String to) {
        String current = from == null || from.isBlank() ? DRAFT : from;
        if (current.equals(to)) {
            return;
        }
        boolean allowed = switch (current) {
            // 草稿可确认、可直接进入执行（自动确认模式）
            case DRAFT -> CONFIRMED.equals(to) || EXECUTING.equals(to);
            // 已确认可执行；也可回到草稿重新规划
            case CONFIRMED -> EXECUTING.equals(to) || DRAFT.equals(to);
            // 执行中可回到已确认（暂停/中断）或草稿（重新规划）
            case EXECUTING -> CONFIRMED.equals(to) || DRAFT.equals(to);
            default -> false;
        };
        if (!allowed) {
            throw BizException.conflict("计划状态不允许从「" + text(current) + "」变更为「" + text(to) + "」");
        }
    }
}

package com.omnisynth.engine;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 工作流执行记录（一次运行的快照）。
 *
 * <p>关键设计：执行时把当时的 DSL 冻结到 {@code dslJson}，即使流程后续被修改，
 * 历史执行仍可完整回放，满足审计与问题定位要求。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_execution")
public class ExecutionEntity {

    @Id
    @Column(length = 64)
    private String id;

    /** 关联工作流；内联调试执行（未保存的画布）为 inline-xxx */
    @Column(nullable = false, length = 64)
    private String workflowId;

    @Column(nullable = false, length = 120)
    private String workflowName;

    /**
     * 执行状态：
     * RUNNING 运行中 / WAITING_HITL 待人工确认 / SUCCESS 成功 / FAILED 失败 / CANCELLED 已取消
     */
    @Column(nullable = false, length = 20)
    private String status = "RUNNING";

    @Column(length = 20)
    private String triggerType = "手动";

    @Column(length = 40)
    private String initiator;

    /** 发起入参 JSON */
    @Column(columnDefinition = "TEXT")
    private String inputJson;

    /** 最终输出 JSON */
    @Column(columnDefinition = "TEXT")
    private String outputJson;

    /** 执行时的 DSL 快照 */
    @Column(columnDefinition = "TEXT")
    private String dslJson;

    @Column(length = 16)
    private String currentNodeId;

    @Column(length = 120)
    private String currentNodeLabel;

    /** 当前挂起的 HITL 节点 ID */
    @Column(length = 64)
    private String hitlNodeId;

    /** 人工确认结论：null 未确认 / true 通过 / false 驳回 */
    private Boolean hitlApproved;

    @Column(length = 300)
    private String hitlOpinion;

    @Column(length = 500)
    private String errorMessage;

    private int totalNodes;

    private int finishedNodes;

    @Column(nullable = false)
    private LocalDateTime startedAt;

    private LocalDateTime finishedAt;

    /** 总耗时（毫秒） */
    private long durationMs;

    @Column(length = 40)
    private String tenantId;

    /* ============================================================
     * M2 通用任务智能体运行时扩展字段（T-M2-01）
     * 约束：不新建执行表，任务与工作流共用本表，以 execMode 区分形态。
     * ============================================================ */

    /**
     * 执行形态：WORKFLOW 工作流执行（一期默认） / TASK 自主规划任务（M2）。
     * 非空且有默认值，保证一期存量数据平滑兼容（数据一体验收口径）。
     */
    @Column(nullable = false, length = 12)
    private String execMode = "WORKFLOW";

    /** 任务目标：用户自然语言输入（仅 TASK 形态使用） */
    @Column(columnDefinition = "TEXT")
    private String goal;

    /** Planner 产出的结构化步骤计划 JSON（含步骤、依赖、所需技能） */
    @Column(columnDefinition = "TEXT")
    private String planJson;

    /** 计划状态机：DRAFT 草稿（待用户确认） / CONFIRMED 已确认 / EXECUTING 执行中 */
    @Column(nullable = false, length = 16)
    private String planStatus = "DRAFT";

    /** 控制闸配置 JSON：{maxSteps, tokenBudget, timeoutSeconds}（T-M2-07） */
    @Column(columnDefinition = "TEXT")
    private String budgetJson;

    /** 已消耗 Token 累计值：每次模型调用后回写，用于 Token 预算控制闸 */
    private long usedTokens;

    /** 派生分支的父任务 ID（T-M2-12 分支 lineage 追溯；根任务为空） */
    @Column(length = 64)
    private String parentExecutionId;

    /** 从父任务第几步派生（0 表示从头派生，T-M2-12） */
    private int branchFromSeq;

    /** 断点续跑起始序号：恢复执行时从该步开始，不重复已成功步骤（T-M2-13） */
    private int resumeSeq;

    /** 任务专属工作空间 ID：产物归档落点（T-M2-10） */
    @Column(length = 64)
    private String workspaceId;

    /** 绑定的智能体 ID：规划时注入角色定位 / 绑定知识库 / MCP 工具（空表示平台通用规划） */
    @Column(length = 64)
    private String agentId;

    /** 停止原因：触顶/中断时写入明确结论，禁止静默中断（T-M2-07 验收口径） */
    @Column(length = 300)
    private String stopReason;

    /** 是否为自主规划任务（前端据此选择「任务流」而非「工作流画布」视图） */
    public boolean isTaskMode() {
        return "TASK".equals(execMode);
    }

    /** 数据加载完成后计算进度百分比，避免前端重复计算 */
    public int progress() {
        if (totalNodes <= 0) {
            return 0;
        }
        if ("SUCCESS".equals(status)) {
            return 100;
        }
        return Math.min(99, (int) Math.round(finishedNodes * 100.0 / totalNodes));
    }
}

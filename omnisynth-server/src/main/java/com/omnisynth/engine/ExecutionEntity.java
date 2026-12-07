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

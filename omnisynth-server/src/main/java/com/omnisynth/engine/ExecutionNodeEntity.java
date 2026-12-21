package com.omnisynth.engine;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 执行节点明细：工作流中每个节点每一次运行的状态与耗时。
 *
 * <p>这是节点级 Trace 的数据基础：前端画布可按 nodeId 还原状态，
 * 观测中心后续可基于该表聚合节点瓶颈。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_execution_node")
public class ExecutionNodeEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 64)
    private String executionId;

    /** 对应 DSL 中的节点 id */
    @Column(nullable = false, length = 64)
    private String nodeId;

    @Column(length = 20)
    private String nodeType;

    @Column(length = 120)
    private String nodeLabel;

    /** 拓扑执行序号，从 1 开始 */
    private int seq;

    /** PENDING / RUNNING / SUCCESS / WAITING / FAILED / SKIPPED */
    @Column(nullable = false, length = 12)
    private String status = "PENDING";

    private LocalDateTime startedAt;

    private LocalDateTime finishedAt;

    private long durationMs;

    private int retryCount;

    @Column(columnDefinition = "TEXT")
    private String outputJson;

    @Column(length = 500)
    private String errorMessage;

    /* ============================================================
     * M2 任务步骤扩展字段（T-M2-01）
     * 约束：一个计划步骤 = 一个执行节点，不新建步骤表。
     * ============================================================ */

    /**
     * 步骤类型：model 模型生成 / tool 工具调用 / knowledge 知识检索
     * / hitl 人工确认 / deliver 产物交付。
     * 与 nodeType 并存：nodeType 保留一期工作流节点类型语义。
     */
    @Column(length = 20)
    private String stepType;

    /** 该步骤的输入快照 JSON（供前端步骤流展示「喂给模型的到底是什么」） */
    @Column(columnDefinition = "TEXT")
    private String stepInputJson;

    /** 依赖的上游节点 ID，逗号分隔（Planner 计划中的依赖关系，执行前据此校验前置完成） */
    @Column(length = 500)
    private String stepDependsOn;

    /** 所属阶段名：同一阶段的步骤可整体重跑（T-M2-11 任务编辑） */
    @Column(length = 120)
    private String phase;

    /** 降级方案执行记录 JSON（T-M2-09：重试耗尽后走了哪条降级路径） */
    @Column(columnDefinition = "TEXT")
    private String degradeJson;

    /** 该步骤产物清单 JSON（工作空间相对路径 + 文件名，T-M2-10） */
    @Column(columnDefinition = "TEXT")
    private String artifactsJson;

    /* ============================================================
     * M10 全链路可观测扩展字段（T-M10-01）
     * 约束：不新建 trace 表，节点行同时承载调用明细；
     * 存量节点这些列全为 null，前端按「无 trace 数据」降级展示。
     * ============================================================ */

    /** 调用类型：model 模型 / tool 工具 / skill 技能 / knowledge 知识 / deliver 交付 */
    @Column(length = 20)
    private String traceType;

    /** 本次调用命中的模型名、工具名或技能别名 */
    @Column(length = 120)
    private String traceTarget;

    /**
     * 输入 tokens（模型调用），非模型调用为 0。
     * 使用包装类型 Long：存量节点该列为 NULL，基本类型会在读取时抛异常。
     */
    private Long promptTokens;

    /** 输出 tokens（模型调用），非模型调用为 0。同上，兼容存量 NULL 值 */
    private Long completionTokens;

    /** 成本归因维度：租户 */
    @Column(length = 40)
    private String traceTenantId;

    /** 成本归因维度：用户 */
    @Column(length = 64)
    private String traceUserId;

    /** 成本归因维度：智能体 */
    @Column(length = 64)
    private String traceAgentId;

    /**
     * trace 汇总 JSON：入参出参摘要、失败原因、调用链 traceId、调用参数等。
     * 需要跨表聚合的字段已单独建列，这里只放非结构化内容。
     */
    @Column(columnDefinition = "TEXT")
    private String traceMetaJson;
}

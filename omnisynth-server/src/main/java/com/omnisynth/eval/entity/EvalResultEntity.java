package com.omnisynth.eval.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 评测结果明细。
 *
 * <p>一条记录 = 某次评测运行中某条用例的判定。带上 agentId + agentVersion 是为了
 * 与智能体版本对账（同一版本可反复回归，历史不覆盖），不复制智能体配置。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_eval_result")
public class EvalResultEntity {

    @Id
    @Column(length = 64)
    private String id;

    /** 运行批次号：一次评测（含 A/B 的每一侧）共用一个 runId */
    @Column(nullable = false, length = 64)
    private String runId;

    @Column(nullable = false, length = 64)
    private String caseId;

    /** 用例名快照：用例改名后仍能看懂当时比的是什么 */
    @Column(length = 200)
    private String caseName;

    @Column(length = 64)
    private String agentId;

    /** 被评测的智能体版本，门禁与看板都按它聚合 */
    @Column(length = 32)
    private String agentVersion;

    /** 1 通过 / 0 未通过：用 int 而非 boolean，便于跨库聚合求平均 */
    @Column(nullable = false)
    private int passed;

    /** 0-100 得分，规则评分给出通过/不通过，LLM 评分可给出部分分 */
    @Column(nullable = false)
    private int score;

    @Column(columnDefinition = "TEXT")
    private String actualText;

    @Column(length = 500)
    private String reason;

    /** 实际使用的评分器：规则 / LLM */
    @Column(length = 16)
    private String scorer;

    /** LLM 评分时使用的评委模型；规则评分为空 */
    @Column(length = 80)
    private String judgeModel;

    /** 1 表示模型不可用已降级为规则评分，前端据此提示结果口径 */
    @Column(nullable = false)
    private int degraded;

    @Column(nullable = false)
    private int latencyMs;

    @Column(nullable = false)
    private int tokens;

    @Column(nullable = false, precision = 12, scale = 6)
    private java.math.BigDecimal cost = java.math.BigDecimal.ZERO;

    /** 未通过时的失败原因分类：含入参缺失 / 断言不匹配 / 模型调用失败 */
    @Column(length = 500)
    private String failReason;

    /** 运行类型：回归 / A/B / 手工 */
    @Column(nullable = false, length = 16)
    private String runType = "回归";

    @Column(length = 40)
    private String owner;

    @Column(length = 40)
    private String tenantId = "t-1";

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}

package com.omnisynth.eval.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 评测用例。
 *
 * <p>一条用例 = 一个可重复执行的断言：输入、期望输出、评分标准与权重。
 * 通过 sourceType + sourceId 反向定位来源（MCP Builder 项目的评估集），
 * dedupKey 唯一键保证同一题面只导入一次，导入动作可重复执行。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_eval_case")
public class EvalCaseEntity {

    @Id
    @Column(length = 64)
    private String id;

    /** 用例集分组，为空表示未分组 */
    @Column(length = 64)
    private String suiteId;

    @Column(nullable = false, length = 200)
    private String name;

    /** 绑定智能体：为空表示通用用例，可被任意智能体引用 */
    @Column(length = 64)
    private String agentId;

    @Column(length = 40)
    private String category;

    @Column(columnDefinition = "TEXT")
    private String inputText;

    @Column(columnDefinition = "TEXT")
    private String expectText;

    /** 评分标准：精确 / 包含 / 正则 / LLM */
    @Column(nullable = false, length = 16)
    private String scoring = "包含";

    /** 权重：看板加权准确率按此累计，默认 1 */
    @Column(nullable = false)
    private int weight = 1;

    /** 难度：简单 / 中等 / 困难，用于分层看板 */
    @Column(length = 16)
    private String difficulty;

    /** 来源类型：manual（手工新建）/ mcp（MCP Builder 评估集导入） */
    @Column(nullable = false, length = 24)
    private String sourceType = "manual";

    @Column(length = 64)
    private String sourceId;

    /** 启用 / 停用：停用用例不参与回归门禁 */
    @Column(nullable = false, length = 16)
    private String status = "启用";

    @Column(nullable = false, length = 64)
    private String dedupKey;

    @Column(length = 40)
    private String owner;

    @Column(length = 40)
    private String tenantId = "t-1";

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}

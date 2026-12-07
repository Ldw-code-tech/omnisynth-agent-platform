package com.omnisynth.knowledge;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 知识库（P2-B）。
 *
 * <p>一个知识库对应一类业务知识资产，例如「会议管理制度库」「合同模板与条款库」。
 * 知识库自身只保存元数据与统计口径，文档与切片分别落在
 * {@link KnowledgeDocEntity} 与 {@link KnowledgeChunkEntity}。</p>
 *
 * <p>数据分级：可见性（公开 / 内部 / 机密）决定检索权限，
 * 机密库的检索行为会被强制记录审计。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_knowledge_base")
public class KnowledgeBaseEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(length = 500)
    private String description;

    /** 负责人（账号姓名），新建时默认为当前操作人 */
    @Column(length = 40)
    private String owner;

    /** 归属部门，用于权限与检索范围展示 */
    @Column(length = 60)
    private String department;

    /** 数据分级：公开 / 内部 / 机密 */
    @Column(nullable = false, length = 8)
    private String visibility = "内部";

    /** 检索方式：混合检索 / 向量检索 / 关键词检索 */
    @Column(nullable = false, length = 16)
    private String retrieval = "混合检索";

    /** 向量化模型；为空表示仅使用关键词检索 */
    @Column(length = 80)
    private String embeddingModel = "text-embedding-v3";

    /** 文档数量（上传成功即累计） */
    private int docs;

    /** 切片数量（文档入库后按窗口切分） */
    private int chunks;

    /** 是否已完成向量化：演示环境按 embeddingModel 与切片数量推导 */
    @Column(nullable = false)
    private boolean vectorized;

    /** 绑定智能体数量：引擎中使用该知识库的流程数，演示环境为静态值 */
    private int boundAgents;

    /** 命中率（百分比）：检索测试与引擎调用后按命中次数加权，初始为 0 */
    private double hitRate;

    /** 启用 / 停用：停用后不可被检索 */
    @Column(nullable = false, length = 8)
    private String status = "启用";

    @Column(length = 40)
    private String tenantId = "t-1";

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}

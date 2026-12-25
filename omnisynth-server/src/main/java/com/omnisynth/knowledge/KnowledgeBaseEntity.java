package com.omnisynth.knowledge;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 知识库（P2-B / M17 扩展）。
 *
 * <p>一个知识库对应一个检索域：文档、切片、向量集合都挂在库下。
 * M17 只做「存量表加字段」，不新建知识库表，保证一期数据平滑升级。</p>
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

    @Column(length = 40)
    private String owner;

    @Column(length = 60)
    private String department;

    /** 可见性：公开 / 内部 / 机密 */
    @Column(length = 8)
    private String visibility = "内部";

    /** 检索方式：关键词检索 / 向量检索 / 混合检索 */
    @Column(length = 16)
    private String retrieval = "混合检索";

    @Column(length = 80)
    private String embeddingModel = "text-embedding-v3";

    private int docs;

    private int chunks;

    private boolean vectorized;

    private int boundAgents;

    private double hitRate;

    @Column(length = 8)
    private String status = "启用";

    @Column(length = 32)
    private String tenantId = "t-1";

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    /* ============================================================
     * M17 扩展字段（T-M17-01 / T-M17-09 / T-M17-20）：均可空，存量零迁移
     * ============================================================ */

    /** 默认切分策略（T-M17-09）：fixed / heading / semantic / table */
    @Column(length = 20)
    private String chunkStrategy;

    /** 默认切分窗口大小（字符），为空取全局配置 */
    private Integer chunkSize;

    /** 默认切分重叠字符数，为空取全局配置 */
    private Integer chunkOverlap;

    /** 向量后端覆盖（T-M17-16）：为空跟随全局配置；milvus / memory 二选一 */
    @Column(length = 20)
    private String vectorBackend;

    /** 向量集合名（T-M17-11）：入库时一次性生成并固定，避免改名后向量失联 */
    @Column(length = 120)
    private String vectorCollection;

    /** 机密等级（T-M17-20）：普通 / 机密 / 绝密；与可见性配合做库级权限 */
    @Column(length = 12)
    private String secretLevel = "普通";

    /** 授权部门列表（逗号分隔，T-M17-20）：为空表示不限部门 */
    @Column(length = 500)
    private String allowedDepartments;

    /** 授权角色列表（逗号分隔，T-M17-20）：为空表示不限角色 */
    @Column(length = 200)
    private String allowedRoles;

    /** 父子块检索开关（T-KB-14）：开启后入库额外生成父块，命中子块返回父块上下文 */
    private boolean parentChild;

    /** 最近一次检索时间：统计看板「检索次数」与「活跃知识库」依据 */
    private LocalDateTime lastRetrievedAt;

    /** 累计检索次数（T-M17-24 统计看板） */
    private long retrieveCount;

    /** 累计命中次数（至少召回 1 条即计为命中），用于计算命中率 */
    private long hitCount;
}

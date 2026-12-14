package com.omnisynth.knowledge;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import lombok.Getter;
import lombok.Setter;

/**
 * 知识切片（P2-B）。
 *
 * <p>切片是检索的最小单元：文档按固定长度滑动窗口切分，
 * 每个切片保存正文与抽取出的关键词。演示环境使用关键词倒排评分；
 * 接入 Milvus / pgvector 后，这里会增加向量列或外部向量 ID。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_knowledge_chunk", indexes = {
        @Index(name = "idx_kb_chunk_kb", columnList = "kbId"),
        @Index(name = "idx_kb_chunk_doc", columnList = "docId")
})
public class KnowledgeChunkEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 64)
    private String kbId;

    @Column(nullable = false, length = 64)
    private String docId;

    /** 冗余文档名：检索结果直接返回，避免逐条回查文档表 */
    @Column(length = 200)
    private String docName;

    /** 切片序号，从 1 开始 */
    private int seq;

    @Column(columnDefinition = "TEXT")
    private String content;

    /** 关键词，逗号分隔，用于关键词检索加权 */
    @Column(columnDefinition = "TEXT")
    private String keywords;

    /**
     * 向量化结果：JSON 数组文本（如 [0.12,-0.03,...]）。
     *
     * <p>演示环境使用内存向量 + 余弦相似度检索，不依赖 Milvus / pgvector；
     * 接入外部向量库后，本字段可替换为向量 ID，检索走 ANN 查询。
     * 为空表示该切片尚未完成向量化，由启动补齐或异步入库任务回填。</p>
     */
    @Column(columnDefinition = "TEXT")
    private String embedding;

    /* ============================================================
     * M17 检索增强字段（T-M17-01 / T-M17-17 / T-M17-19）
     *
     * <p>以下字段全部标注 {@link Transient}：<b>不落库</b>，只在内存中参与
     * 入库与检索计算。切片表沿用一期结构（id / kb_id / doc_id / doc_name /
     * seq / content / keywords / embedding），这样切分策略与向量库方案调整时
     * 无需变更表结构，也不会出现「代码有列、库无列」导致的启动期查询失败。</p>
     * <p>其中 BM25 词频、字符偏移、页码、标题路径均由入库时的切片器即时计算
     * 并随切片对象一路传递到检索层；检索命中后原样回填给前端做溯源定位。</p>
     * ============================================================ */

    /**
     * 外部向量库主键（T-M17-12）。
     *
     * <p>与 {@link #id} 保持一致即可对齐 Milvus 主键，此处单列是为了
     * 未来更换向量库（pgvector / ES）时保留「MySQL 主键 ≠ 向量主键」的余地。</p>
     */
    @Transient
    private String vectorId;

    /** 所属向量集合（每个知识库一个 collection），空表示尚未写入向量库 */
    @Transient
    private String vectorCollection;

    /** 是否已同步到外部向量库：false 表示待补偿（T-M17-12 补偿队列据此扫描） */
    @Transient
    private boolean vectorSynced;

    /** 向量维度，写入向量库时登记，检索时校验维度一致性 */
    @Transient
    private int embeddingDim;

    /** 词频总和：BM25 打分所需的切片长度归一化因子（T-M17-17） */
    @Transient
    private int termCount;

    /** 正文词项表（词 -> 词频 JSON），BM25 打分直接读取，避免每次重新分词 */
    @Transient
    private String termFreqJson;

    /** 起始页码（PDF/PPTX 等分页文档有效），1 开始；0 表示不适用 */
    @Transient
    private int pageFrom;

    /** 结束页码：跨页切片时大于起始页，便于前端定位原文位置（T-M17-19） */
    @Transient
    private int pageTo;

    /** 标题路径：按标题层级切分时记录「一级 > 二级 > 三级」，检索结果可展示上下文 */
    @Transient
    private String headingPath;

    /** 切片在原文中的起始字符偏移，用于「跳转原文位置」 */
    @Transient
    private int charStart;

    /** 切片在原文中的结束字符偏移 */
    @Transient
    private int charEnd;

    /**
     * 向量化模型快照（T-M17-14 增量重建依据）。
     *
     * <p>与知识库当前 {@code embeddingModel} 不一致时，说明模型已更换，
     * 该切片需要重新向量化；为空表示历史数据，同样需要补齐。</p>
     */
    @Transient
    private String embeddingModel;
}

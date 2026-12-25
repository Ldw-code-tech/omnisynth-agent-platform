package com.omnisynth.knowledge;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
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
     * <p>这些字段与 V39__knowledge_m17_columns.sql 一一对应，<b>已落库</b>。
     * 早期版本标注为瞬时字段不落库，导致进程重启后页码、标题路径、
     * 字符偏移、BM25 词频、向量同步状态全部丢失：检索溯源信息失效，
     * BM25 每次都要按正文重新分词。T-KB-02 已补列并改为持久化。</p>
     * ============================================================ */

    /**
     * 外部向量库主键（T-M17-12）。
     *
     * <p>与 {@link #id} 保持一致即可对齐 Milvus 主键，此处单列是为了
     * 未来更换向量库（pgvector / ES）时保留「MySQL 主键 ≠ 向量主键」的余地。</p>
     */
    @Column(length = 64)
    private String vectorId;

    /** 所属向量集合（每个知识库一个 collection），空表示尚未写入向量库 */
    @Column(length = 120)
    private String vectorCollection;

    /** 是否已同步到外部向量库：false 表示待补偿（T-M17-12 补偿队列据此扫描） */
    private boolean vectorSynced;

    /** 向量维度，写入向量库时登记，检索时校验维度一致性 */
    private int embeddingDim;

    /** 词频总和：BM25 打分所需的切片长度归一化因子（T-M17-17） */
    private int termCount;

    /** 正文词项表（词 -> 词频 JSON），BM25 打分直接读取，避免每次重新分词 */
    @Column(columnDefinition = "TEXT")
    private String termFreqJson;

    /** 起始页码（PDF/PPTX 等分页文档有效），1 开始；0 表示不适用 */
    private int pageFrom;

    /** 结束页码：跨页切片时大于起始页，便于前端定位原文位置（T-M17-19） */
    private int pageTo;

    /** 标题路径：按标题层级切分时记录「一级 > 二级 > 三级」，检索结果可展示上下文 */
    @Column(length = 500)
    private String headingPath;

    /** 切片在原文中的起始字符偏移，用于「跳转原文位置」 */
    private int charStart;

    /** 切片在原文中的结束字符偏移 */
    private int charEnd;

    /**
     * 向量化模型快照（T-M17-14 增量重建依据）。
     *
     * <p>与知识库当前 {@code embeddingModel} 不一致时，说明模型已更换，
     * 该切片需要重新向量化；为空表示历史数据，同样需要补齐。</p>
     */
    @Column(length = 80)
    private String embeddingModel;

    /**
     * 切片类型（T-KB-05）：text / table。
     *
     * <p>表格策略产出的切片标记为 table，检索时可单独提权或单独展示，
     * 也让「表格策略是否真的生效」变成可观测的事实。</p>
     */
    @Column(length = 20)
    private String chunkType = "text";

    /**
     * 切片当前版本号（T-KB-07）：初始 1，每次编辑/回滚 +1。
     *
     * <p>同时作为并发编辑的乐观锁依据：编辑请求必须携带 expectedVersion，
     * 与当前版本不一致说明期间有人改过，返回 409 让调用方刷新后重试。</p>
     */
    private int versionNo = 1;

    /* ============================================================
     * 多模态与父子块字段（T-KB-13 / T-KB-14，V45 / V46 迁移落库）
     * ============================================================ */

    /** 图片原图相对路径：图片切片有效，画廊与检索缩略图据此读取二进制 */
    @Column(length = 500)
    private String mediaUrl;

    /** 图片 MIME 类型，例如 image/png */
    @Column(length = 40)
    private String mediaType;

    /** 图片描述：视觉模型生成；模型不可用时降级为文件名 + 页码描述 */
    @Column(columnDefinition = "TEXT")
    private String imageDesc;

    /** 图片 OCR 文本：扫描件正文以图片形式存在时，检索命中靠它兜底 */
    @Column(columnDefinition = "TEXT")
    private String ocrText;

    /**
     * 父块 ID（T-KB-14 父子块检索）。
     *
     * <p>子块参与向量化与召回，父块只承载完整上下文不向量化；
     * 命中子块时由服务层回填父块正文，让模型看到更完整的段落。</p>
     */
    @Column(length = 64)
    private String parentId;
}

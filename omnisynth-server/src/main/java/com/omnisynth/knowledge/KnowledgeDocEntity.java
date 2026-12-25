package com.omnisynth.knowledge;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 知识库文档（P2-B）。
 *
 * <p>演示环境以纯文本 / Markdown 内容入库：上传后立即切分为切片并落库，
 * 状态直接置为「已完成」。接入对象存储与异步解析队列后，
 * 这里会先写「处理中」，再由解析任务回写切片数。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_knowledge_doc")
public class KnowledgeDocEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 64)
    private String kbId;

    /** 原始文件名，检索结果用于展示引用来源 */
    @Column(nullable = false, length = 200)
    private String fileName;

    /** 文件类型：txt / md / pdf / docx 等 */
    @Column(length = 20)
    private String fileType;

    /** 文件大小（字节）：文本内容按 UTF-8 计算 */
    private long sizeBytes;

    /** 解析状态：待处理 / 处理中 / 已完成 / 失败（T-M17-01 状态机） */
    @Column(nullable = false, length = 12)
    private String status = "已完成";

    /** 切片数量 */
    private int chunks;

    /** 解析失败原因：仅在状态为「失败」时展示，便于运营人员定位问题 */
    @Column(length = 300)
    private String errorMessage;

    private LocalDateTime uploadedAt;

    /* ============================================================
     * M17 扩展字段（T-M17-01）：均为可空列，存量数据零迁移
     * ============================================================ */

    /**
     * 来源类型：upload（本地上传）/ workspace（工作空间）/ url（网页抓取）/
     * datasource（第三方数据源）。
     *
     * <p>用于区分「文档从哪来」，决定重试与版本重建时是否需要回到原始位置取数。</p>
     */
    @Column(length = 20)
    private String sourceType;

    /** 来源地址：URL 原始链接、工作空间相对路径或数据源标识，便于溯源与重新解析 */
    @Column(length = 500)
    private String sourceUri;

    /** 数据源编码（sourceType=datasource 时有效），对应 SourceAdapter#code() */
    @Column(length = 40)
    private String sourceCode;

    /** 解析进度百分比 0~100，异步解析中前端据此展示进度条 */
    private int progress;

    /** 解析耗时（毫秒），用于统计看板展示平均处理时长 */
    private long parseCostMs;

    /** 文档版本号，从 1 开始；重建索引时递增，便于回滚到上一版本（T-M17-14） */
    private int versionNo = 1;

    /** 切分策略快照（T-M17-09）：fixed / heading / semantic / table */
    @Column(length = 20)
    private String chunkStrategy;

    /** 切分窗口大小（字符）快照，保证重建索引用同一口径 */
    private int chunkSize;

    /** 切分重叠字符数快照 */
    private int chunkOverlap;

    /** 向量化模型快照：更换模型后据此判断是否需要重建向量 */
    @Column(length = 80)
    private String embeddingModel;

    /** 最近一次解析开始时间：超时未完成的任务据此判定为「僵尸任务」并可重试 */
    private LocalDateTime parsedAt;

    /**
     * 原始文件留存路径（T-KB-04）。
     *
     * <p>本地上传的文档此前失败后无法重试，因为原始文件随请求结束即丢弃。
     * 上传时把文件落到本地卷（按内容哈希命名），这里记录相对路径，
     * 重试时直接读回即可重新解析，用户无需重新找文件上传。</p>
     */
    @Column(length = 500)
    private String sourcePath;

    /**
     * 内容哈希（SHA-256 前 32 位，T-KB-04）。
     *
     * <p>两个用途：① 留存文件按哈希命名，相同内容只落一份；
     * ② 同一知识库内重复上传可识别并提示，避免重复入库占用配额。</p>
     */
    @Column(length = 64)
    private String contentHash;

    /**
     * 表格块留存（T-KB-05）：解析阶段抽出的表格，JSON 数组字符串。
     *
     * <p>此前解析结果里的 {@code tables} 只在内存中传递，进入异步切分时
     * 被写成 {@code List.of()}，导致表格策略永远拿不到表格、形同空转。
     * 这里随文档记录落库，异步切分与重建索引都能取回。</p>
     */
    @Column(columnDefinition = "TEXT")
    private String tablesJson;

    /**
     * 抽图清单（T-KB-13）：JSON 数组，元素为 {path,name,mime,page}。
     *
     * <p>图片在解析阶段按内容哈希落盘，异步入库时按清单逐张生成描述与 OCR，
     * 再产出图片切片；正文为空但含图片的文档（纯图片 PDF / 直接上传图片）
     * 也依赖本字段完成入库。</p>
     */
    @Column(columnDefinition = "TEXT")
    private String imagesJson;

    /**
     * 所属文件夹 ID（T-KB-06）：为空表示根目录。
     *
     * <p>文件夹树形结构与路径由 {@code os_knowledge_folder} 维护，
     * 文档只记归属，移动文件夹不需要改写文档路径。</p>
     */
    @Column(length = 64)
    private String folderId;

    /**
     * 自定义元数据 JSON（T-KB-06）：如 {"部门":"研发部","密级":"内部","版本号":"v1.2"}。
     *
     * <p>最多 20 项，检索命中时随 HitView 一并返回，便于业务侧按部门/密级/版本号过滤或展示。</p>
     */
    @Column(columnDefinition = "TEXT")
    private String metadataJson;

    /**
     * 解析阶段时间线（T-KB-15）：JSON 数组，记录 受理 / 解析 / 切分 / 向量化 / 完成
     * 各阶段的起止时间、耗时与失败原因，供解析详情弹窗展示。
     *
     * <p>历史文档为空，前端按「无阶段明细」展示，不影响既有解析链路。</p>
     */
    @Column(columnDefinition = "LONGTEXT")
    private String stageLogJson;

    /** 最近一次阶段更新时间（T-KB-15）：处理中超过阈值无进展判定为「疑似卡住」 */
    private LocalDateTime lastStageAt;
}

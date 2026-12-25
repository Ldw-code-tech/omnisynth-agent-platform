package com.omnisynth.knowledge;

import jakarta.validation.constraints.NotBlank;

import java.util.List;

/**
 * 知识库对外 DTO 集合（P2-B / M17 扩展）。
 *
 * <p>字段名与前端 {@code src/types/index.ts} 保持 camelCase 一致，
 * 前端切换真实接口时无需改页面。M17 新增字段全部追加在末尾，
 * 一期前端即使不升级也能正常反序列化。</p>
 */
public final class KnowledgeDtos {

    private KnowledgeDtos() {
    }

    /* ============================================================
     * 知识库
     * ============================================================ */

    /** 知识库视图：列表、详情与下拉选择共用 */
    public record KbView(
            String id,
            String name,
            String description,
            String owner,
            String department,
            String visibility,
            String retrieval,
            String embeddingModel,
            int docs,
            int chunks,
            boolean vectorized,
            int boundAgents,
            double hitRate,
            String status,
            String updatedAt,
            /* ---- M17 追加 ---- */
            String chunkStrategy,
            Integer chunkSize,
            Integer chunkOverlap,
            String vectorBackend,
            String vectorCollection,
            String secretLevel,
            String allowedDepartments,
            String allowedRoles,
            long retrieveCount,
            long hitCount,
            String lastRetrievedAt,
            /* ---- T-KB-14 追加：父子块检索开关 ---- */
            boolean parentChild,
            /* ---- T-KB-18 追加：当前用户收藏与最近访问 ---- */
            boolean favorite,
            String visitedAt
    ) {
    }

    /** 新建知识库：仅采集名称与可见性，其余字段由后端补默认值 */
    public record KbCreateRequest(
            @NotBlank(message = "知识库名称不能为空") String name,
            String description,
            String department,
            String visibility,
            String retrieval,
            String embeddingModel,
            /* ---- M17 追加：切分与权限配置，均可空 ---- */
            String chunkStrategy,
            Integer chunkSize,
            Integer chunkOverlap,
            String vectorBackend,
            String secretLevel,
            String allowedDepartments,
            String allowedRoles,
            /* ---- T-KB-14 追加：父子块检索 ---- */
            Boolean parentChild
    ) {
    }

    /**
     * 更新知识库配置（T-M17-23）。
     *
     * <p>只允许调整「会影响后续解析与检索」的配置项；名称、负责人等
     * 身份属性不在本请求内，避免误改造成权限漂移。</p>
     */
    public record KbUpdateRequest(
            String description,
            String retrieval,
            String embeddingModel,
            String chunkStrategy,
            Integer chunkSize,
            Integer chunkOverlap,
            String vectorBackend,
            String visibility,
            String secretLevel,
            String allowedDepartments,
            String allowedRoles,
            String status,
            /* ---- T-KB-14 追加：父子块检索 ---- */
            Boolean parentChild
    ) {
    }

    /* ============================================================
     * 文档
     * ============================================================ */

    /** 文档视图：详情抽屉与文档管理共用；errorMessage 仅在解析失败时返回 */
    public record DocView(
            String id,
            String kbId,
            String fileName,
            String fileType,
            long sizeBytes,
            String status,
            int chunks,
            String uploadedAt,
            String errorMessage,
            /* ---- M17 追加 ---- */
            String sourceType,
            String sourceUri,
            int progress,
            long parseCostMs,
            int versionNo,
            String chunkStrategy,
            String embeddingModel,
            String parsedAt,
            /* ---- T-KB-06 追加：治理字段 ---- */
            String folderId,
            java.util.Map<String, String> metadata,
            java.util.List<TagView> tags,
            /* ---- T-KB-15 追加：文档行「疑似卡住」标记与停留阶段 ---- */
            boolean stalled,
            String currentStage,
            long stalledMinutes
    ) {
    }

    /* ============================================================
     * 文件夹 / 标签 / 自定义元数据（T-KB-06）
     * ============================================================ */

    /** 文件夹视图：path 为完整路径，docCount 为直属文档数 */
    public record FolderView(
            String id,
            String kbId,
            String parentId,
            String path,
            String name,
            int sortNo,
            long docCount
    ) {
    }

    /** 新建文件夹：parentId 为空表示根目录 */
    public record FolderCreateRequest(
            @NotBlank(message = "文件夹名称不能为空") String name,
            String parentId,
            Integer sortNo
    ) {
    }

    /** 更新/移动文件夹：name、parentId、sortNo 均可选 */
    public record FolderUpdateRequest(
            String name,
            String parentId,
            Integer sortNo,
            Boolean moveToRoot
    ) {
    }

    /** 标签视图：docCount 为该标签覆盖的文档数 */
    public record TagView(
            String id,
            String name,
            String color,
            long docCount
    ) {
    }

    /** 新建标签 */
    public record TagCreateRequest(
            @NotBlank(message = "标签名称不能为空") String name,
            String color
    ) {
    }

    /** 更新标签 */
    public record TagUpdateRequest(
            String name,
            String color
    ) {
    }

    /** 批量移动文档到文件夹：folderId 为空表示移到根目录 */
    public record DocBatchMoveRequest(
            java.util.List<String> docIds,
            String folderId
    ) {
    }

    /** 批量设置文档标签：以传入列表覆盖原标签，空列表表示清空 */
    public record DocBatchTagRequest(
            java.util.List<String> docIds,
            java.util.List<String> tagIds
    ) {
    }

    /** 设置文档自定义元数据：整体覆盖，最多 20 项 */
    public record DocMetadataRequest(
            java.util.Map<String, String> metadata
    ) {
    }

    /* ============================================================
     * 切片编辑 / 版本快照 / 回滚（T-KB-07）
     * ============================================================ */

    /** 切片视图：文档详情抽屉的分块编辑区 */
    public record ChunkView(
            String id,
            String kbId,
            String docId,
            String docName,
            int seq,
            String content,
            String chunkType,
            int pageFrom,
            int pageTo,
            String headingPath,
            int charStart,
            int charEnd,
            int versionNo,
            /* ---- T-KB-13 追加：图片切片字段 ---- */
            String mediaUrl,
            String mediaType,
            String imageDesc,
            String ocrText,
            /* ---- T-KB-14 追加：所属父块 ---- */
            String parentId
    ) {
    }

    /** 图片画廊条目（T-KB-13）：详情抽屉「图片」页签与检索缩略图共用 */
    public record ImageItem(
            String chunkId,
            String docId,
            String docName,
            int seq,
            int page,
            String imageDesc,
            String ocrText,
            String mediaUrl,
            String mediaType,
            /* ---- T-KB-17 追加：乐观锁版本号，图片文本校对时回传 ---- */
            int versionNo
    ) {
    }

    /** 图片画廊分页响应（T-KB-17）：items + total + 来源文档聚合 */
    public record ImagePageView(
            List<ImageItem> items,
            long total,
            int page,
            int size,
            List<ImageDocFacet> docs
    ) {
    }

    /** 图片来源文档聚合：来源文档多选筛选用 */
    public record ImageDocFacet(
            String docId,
            String docName,
            long count
    ) {
    }

    /** 图片描述 / OCR 人工校对请求（T-KB-17） */
    public record ImageTextUpdateRequest(
            String imageDesc,
            String ocrText,
            Integer expectedVersion
    ) {
    }

    /** 编辑切片：expectedVersion 为乐观锁版本号，不一致返回 409 */
    public record ChunkUpdateRequest(
            @NotBlank(message = "切片内容不能为空") String content,
            Integer expectedVersion
    ) {
    }

    /** 切片历史版本 */
    public record ChunkVersionView(
            int versionNo,
            String content,
            String editor,
            String createdAt
    ) {
    }

    /** 回滚切片到指定历史版本（生成新版本，不删除历史） */
    public record ChunkRollbackRequest(
            Integer targetVersion,
            Integer expectedVersion
    ) {
    }

    /* ============================================================
     * 存储配额与检索限流（T-KB-08）
     * ============================================================ */

    /**
     * 知识库配额与用量视图。
     *
     * <p>上限为 0 表示不限量；对应剩余额度返回 -1，前端据此显示「不限」。</p>
     */
    public record QuotaView(
            String tenantId,
            long storageLimitBytes,
            long storageUsedBytes,
            long storageRemainingBytes,
            int storagePercent,
            int docLimit,
            int docUsed,
            int docRemaining,
            int docPercent,
            int retrievePerDay,
            int retrieveUsedToday,
            int retrieveRemainingToday
    ) {
    }

    /** 调整当前租户知识库配额：字段为空表示不改，0 表示不限量 */
    public record QuotaUpdateRequest(
            Long storageBytes,
            Integer docCount,
            Integer retrievePerDay
    ) {
    }

    /* ============================================================
     * 知识库活动流（T-KB-10）
     * ============================================================ */

    /** 知识库活动条目：按时间倒序聚合建库/改配置/上传/删除/重建索引/检索等事件 */
    public record ActivityView(
            String id,
            String time,
            String actor,
            String action,
            String result,
            String resource,
            String detail
    ) {
    }

    /** 文档上传：演示环境直接提交 UTF-8 文本内容 */
    public record DocUploadRequest(
            String fileName,
            @NotBlank(message = "文档内容不能为空") String content,
            String fileType,
            /* ---- M17 追加：可选，为空则继承知识库配置 ---- */
            String chunkStrategy,
            Integer chunkSize,
            Integer chunkOverlap
    ) {
    }

    /**
     * 文件上传（T-M17-02 / T-M17-04 / T-M17-05）。
     *
     * <p>真实文件以 multipart 提交，服务端落原始字节后异步解析；
     * 与 {@link DocUploadRequest} 的区别是「传二进制而不是文本」。</p>
     */
    public record DocFileUploadRequest(
            String fileName,
            String fileType,
            String chunkStrategy,
            Integer chunkSize,
            Integer chunkOverlap,
            byte[] content
    ) {
    }

    /**
     * URL 抓取入库（T-M17-06）。
     *
     * @param url        网页地址，仅允许 http / https
     * @param title      自定义标题，为空时取网页 title
     * @param maxChars   正文字符上限，防止超长网页打爆切片表
     */
    public record UrlIngestRequest(
            @NotBlank(message = "网页地址不能为空") String url,
            String title,
            Integer maxChars,
            String chunkStrategy
    ) {
    }

    /**
     * 工作空间文件接入（T-M17-07 / T-M17-25）。
     *
     * @param path 工作空间相对路径，与本地上传走同一条解析管线
     */
    public record WorkspaceIngestRequest(
            @NotBlank(message = "工作空间文件路径不能为空") String path,
            String chunkStrategy,
            Integer chunkSize,
            Integer chunkOverlap
    ) {
    }

    /**
     * 知识库文档回写工作空间（T-M17-25 反向链路）。
     *
     * @param workspaceId 目标工作空间；为空时写入当前用户默认空间
     * @param docIds      要回写的文档 ID；为空表示该知识库全部已完成文档
     * @param dirPath     目标目录，默认 {@code /知识库回写}
     * @param overwrite   true 表示同名文件已存在时覆盖（否则跳过并在回执里说明）
     */
    public record ExportToWorkspaceRequest(
            String workspaceId,
            java.util.List<String> docIds,
            String dirPath,
            Boolean overwrite
    ) {
    }

    /**
     * 回写结果回执：逐条说明成功/跳过/失败，避免用户只看到「成功 N 条」却不知道漏了哪些。
     *
     * @param items 逐文档结果
     */
    public record ExportToWorkspaceResponse(
            String workspaceId,
            String dirPath,
            int exported,
            int skipped,
            int failed,
            java.util.List<ExportItem> items
    ) {
    }

    /**
     * 单条回写结果。
     *
     * @param status exported / skipped / failed
     */
    public record ExportItem(
            String docId,
            String fileName,
            String path,
            String status,
            String message
    ) {
    }

    /**
     * 第三方数据源接入（T-M17-08）。
     *
     * @param sourceCode 适配器编码，对应 SourceAdapter#code()
     * @param params     适配器自定义参数（如空间 ID、条目路径）
     */
    public record DatasourceIngestRequest(
            @NotBlank(message = "数据源编码不能为空") String sourceCode,
            String kbId,
            java.util.Map<String, String> params,
            String chunkStrategy
    ) {
    }

    /** 切分预览（T-M17-09）：上传前先看切片效果，避免切坏了才发现 */
    public record ChunkPreviewRequest(
            @NotBlank(message = "预览内容不能为空") String content,
            String strategy,
            Integer chunkSize,
            Integer chunkOverlap,
            Integer limit
    ) {
    }

    /** 切片预览条目：包含序号、正文、页码与标题路径 */
    public record ChunkPreviewItem(
            int seq,
            String content,
            int chars,
            int pageFrom,
            int pageTo,
            String headingPath,
            /** 切片类型（T-KB-05）：text / table，表格策略产出的切片标记为 table */
            String chunkType
    ) {
        /** 兼容旧调用：不显式指定类型时按普通文本切片处理 */
        public ChunkPreviewItem(int seq, String content, int chars,
                                int pageFrom, int pageTo, String headingPath) {
            this(seq, content, chars, pageFrom, pageTo, headingPath, "text");
        }
    }

    /** 切分预览响应 */
    public record ChunkPreviewResponse(
            String strategy,
            int chunkSize,
            int chunkOverlap,
            int total,
            List<ChunkPreviewItem> items
    ) {
    }

    /* ============================================================
     * 检索
     * ============================================================ */

    /** 检索请求：kbIds 为空表示检索全部可见知识库 */
    public record RetrieveRequest(
            @NotBlank(message = "检索问题不能为空") String query,
            List<String> kbIds,
            Integer topK,
            /* ---- M17 追加：检索测试台参数（T-M17-22），均可空 ---- */
            Double keywordWeight,
            Boolean rerankEnabled,
            Boolean compareRerank,
            Boolean includeVector
    ) {
    }

    /**
     * 命中片段（T-M17-19 溯源引用）。
     *
     * <p>除正文外补充「文档 / 页码 / 标题路径 / 字符偏移 / 来源地址」，
     * 前端据此实现「跳转原文位置」。</p>
     */
    public record HitView(
            String kbId,
            String kbName,
            String docId,
            String docName,
            int chunkNo,
            double similarity,
            String text,
            /* ---- M17 追加 ---- */
            String chunkId,
            int pageFrom,
            int pageTo,
            String headingPath,
            int charStart,
            int charEnd,
            String sourceUri,
            String sourceType,
            /* ---- T-KB-06 追加：文档自定义元数据（部门/密级/版本号等） ---- */
            java.util.Map<String, String> metadata,
            /* ---- T-KB-13 追加：命中图片切片时的原图地址 ---- */
            String mediaUrl,
            /* ---- T-KB-14 追加：父子块模式下命中子块时回填的父块正文 ---- */
            String parentContent
    ) {
        /** 兼容一期构造：只给基础字段时，扩展字段填默认值 */
        public HitView(String kbId, String kbName, String docId, String docName,
                       int chunkNo, double similarity, String text) {
            this(kbId, kbName, docId, docName, chunkNo, similarity, text,
                    null, 0, 0, null, 0, 0, null, null, null, null, null);
        }

        /** 兼容 M17 构造：不带文档元数据 */
        public HitView(String kbId, String kbName, String docId, String docName,
                       int chunkNo, double similarity, String text, String chunkId,
                       int pageFrom, int pageTo, String headingPath, int charStart, int charEnd,
                       String sourceUri, String sourceType) {
            this(kbId, kbName, docId, docName, chunkNo, similarity, text, chunkId,
                    pageFrom, pageTo, headingPath, charStart, charEnd, sourceUri, sourceType,
                    null, null, null);
        }
    }

    /** 检索响应：附带耗时与扫描规模，便于评估检索质量 */
    public record RetrieveResponse(
            String query,
            List<String> kbIds,
            List<HitView> hits,
            int costMs,
            int scannedChunks,
            int totalChunks,
            /* ---- M17 追加：检索测试台可观测信息 ---- */
            String backend,
            String keywordMode,
            double keywordWeight,
            boolean rerankApplied,
            List<HitView> beforeRerank,
            List<String> engines
    ) {
        /** 兼容一期构造 */
        public RetrieveResponse(String query, List<String> kbIds, List<HitView> hits,
                                int costMs, int scannedChunks, int totalChunks) {
            this(query, kbIds, hits, costMs, scannedChunks, totalChunks,
                    "memory", "bm25", 0.4, false, List.of(), List.of());
        }
    }

    /* ============================================================
     * 解析任务与向量同步
     * ============================================================ */

    /** 解析任务视图（T-M17-02）：状态、进度、失败原因与可重试标记 */
    public record ParseJobView(
            String docId,
            String kbId,
            String fileName,
            String status,
            String stage,
            int progress,
            long costMs,
            String errorMessage,
            boolean retryable,
            String updatedAt,
            /* ---- T-KB-15 追加：阶段时间线、排队中与疑似卡住派生状态 ---- */
            List<StageEntry> stageLog,
            boolean queued,
            boolean stalled,
            /* ---- 原型还原追加：任务尝试次数 ---- */
            int attempts,
            int maxAttempts
    ) {
    }

    /** 解析阶段时间线条目（T-KB-15）：受理 / 解析 / 切分 / 向量化 / 完成 */
    public record StageEntry(
            String stage,
            String status,
            String startedAt,
            String endedAt,
            long costMs,
            String message
    ) {
    }

    /** 知识库任务视图（T-KB-16）：上传任务面板数据源 */
    public record TaskView(
            String id,
            String kbId,
            String kbName,
            String docId,
            String docName,
            String type,
            String status,
            int attempts,
            int maxAttempts,
            String nextRunAt,
            String lastError,
            boolean cancelRequested,
            String cancelledAt,
            String createdAt,
            String updatedAt,
            /* ---- 关联文档当前状态：面板展示解析进展 ---- */
            String docStatus,
            int docProgress
    ) {
    }

    /** 批量重新解析请求（T-KB-15 追加）：docIds 为空表示整库 */
    public record BatchReparseRequest(
            List<String> docIds
    ) {
    }

    /** 批量重新解析结果条目 */
    public record BatchReparseItem(
            String docId,
            String fileName,
            String status,
            String message
    ) {
    }

    /** 批量重新解析结果：提交 / 跳过 / 失败计数 */
    public record BatchReparseResponse(
            int total,
            int queued,
            int skipped,
            int failed,
            List<BatchReparseItem> items
    ) {
    }

    /** 批量下载原始文件请求：docIds 为空表示整库 */
    public record DocBatchRequest(
            List<String> docIds
    ) {
    }

    /** 重建索引请求（T-M17-14）：指定文档或整库 */
    public record ReindexRequest(
            String docId,
            Boolean async,
            Boolean dryRun
    ) {
    }

    /** 迁移请求（T-M17-15）：把存量切片灌入外部向量库 */
    public record MigrateRequest(
            String kbId,
            Integer batchSize,
            Boolean dryRun
    ) {
    }

    /** 迁移结果：成功 / 跳过 / 失败数量与耗时 */
    public record MigrateResponse(
            String kbId,
            int total,
            int migrated,
            int skipped,
            int failed,
            int embedded,
            boolean dryRun,
            long costMs,
            String message
    ) {
    }

    /** 向量后端状态（T-M17-16）：前端「检索测试」页展示当前生效后端与健康度 */
    public record VectorBackendView(
            String backend,
            String configured,
            boolean milvusAvailable,
            String milvusUrl,
            String collectionPrefix,
            int dimension,
            String embeddingModel,
            boolean embeddingMock,
            long pendingSync,
            String checkedAt,
            /* ---- T-KB-14 追加：pgvector 后端状态 ---- */
            boolean pgvectorAvailable,
            String pgvectorUrl
    ) {
    }

    /* ============================================================
     * 统计与数据源
     * ============================================================ */

    /** 统计看板（T-M17-24）：文档量、切片量、检索次数与命中率 */
    public record StatsView(
            int kbCount,
            int activeKbCount,
            long docCount,
            long chunkCount,
            long processingCount,
            long failedCount,
            long retrieveCount,
            long hitCount,
            double hitRate,
            long pendingVectorSync,
            int mvCount,
            int urlDocCount,
            int workspaceDocCount,
            List<StatItem> topKbs
    ) {
    }

    /** 单库统计条目 */
    public record StatItem(
            String kbId,
            String name,
            int docs,
            int chunks,
            long retrieveCount,
            double hitRate
    ) {
    }

    /** 数据源适配器描述（T-M17-08）：前端据此渲染配置表单 */
    public record SourceView(
            String code,
            String name,
            String description,
            List<SourceParam> params,
            boolean available
    ) {
    }

    /** 数据源参数定义 */
    public record SourceParam(
            String key,
            String label,
            boolean required,
            String placeholder,
            String defaultValue
    ) {
    }

    /** 数据源拉取到的条目（T-M17-08） */
    public record SourceItem(
            String id,
            String title,
            String uri,
            String mimeType,
            String updatedAt
    ) {
    }

    /** 解析结果（T-M17-03~06 解析器统一返回） */
    public record ParsedContent(
            String text,
            int pages,
            List<PageSpan> pageSpans,
            List<String> tables,
            List<String> warnings,
            String title
    ) {
    }

    /** 页码区间：记录每页正文在全文中的字符偏移，用于反查页码 */
    public record PageSpan(
            int page,
            int start,
            int end
    ) {
    }
}

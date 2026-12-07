package com.omnisynth.knowledge;

import jakarta.validation.constraints.NotBlank;

import java.util.List;

/**
 * 知识库对外 DTO 集合（P2-B）。
 *
 * <p>字段名与前端 {@code src/types/index.ts} 的 KnowledgeBase 保持 camelCase 一致，
 * 前端切换真实接口时无需改页面。</p>
 */
public final class KnowledgeDtos {

    private KnowledgeDtos() {
    }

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
            String updatedAt
    ) {
    }

    /** 新建知识库：仅采集名称与可见性，其余字段由后端补默认值 */
    public record KbCreateRequest(
            @NotBlank(message = "知识库名称不能为空") String name,
            String description,
            String department,
            String visibility,
            String retrieval,
            String embeddingModel
    ) {
    }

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
            String errorMessage
    ) {
    }

    /** 文档上传：演示环境直接提交 UTF-8 文本内容 */
    public record DocUploadRequest(
            String fileName,
            @NotBlank(message = "文档内容不能为空") String content,
            String fileType
    ) {
    }

    /** 检索请求：kbIds 为空表示检索全部可见知识库 */
    public record RetrieveRequest(
            @NotBlank(message = "检索问题不能为空") String query,
            List<String> kbIds,
            Integer topK
    ) {
    }

    /** 命中片段：包含引用来源（文档名 + 切片序号） */
    public record HitView(
            String kbId,
            String kbName,
            String docId,
            String docName,
            int chunkNo,
            double similarity,
            String text
    ) {
    }

    /** 检索响应：附带耗时与扫描规模，便于评估检索质量 */
    public record RetrieveResponse(
            String query,
            List<String> kbIds,
            List<HitView> hits,
            int costMs,
            int scannedChunks,
            int totalChunks
    ) {
    }
}

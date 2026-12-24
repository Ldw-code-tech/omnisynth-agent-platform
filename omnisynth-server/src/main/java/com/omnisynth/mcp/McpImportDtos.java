package com.omnisynth.mcp;

import java.util.List;

/**
 * MCP 工具导入对外 DTO 集合。
 */
public final class McpImportDtos {

    private McpImportDtos() {
    }

    /** 仓库文件：路径 + 内容（已截断） */
    public record RepoFile(String path, String content) {
    }

    /** 仓库上下文：抓取到的元信息与关键文件内容 */
    public record RepoContext(
            String repoUrl,
            String repoType,
            String owner,
            String repo,
            String branch,
            String description,
            List<RepoFile> files) {
    }

    /** 候选工具：解析结果，可由用户编辑后确认入库 */
    public record CandidateTool(
            String name,
            String description,
            String method,
            String sample,
            String inputSchema,
            boolean selected,
            String source) {
    }

    /** 解析请求：仓库链接 */
    public record ParseRequest(@jakarta.validation.constraints.NotBlank(message = "仓库链接不能为空") String repoUrl) {
    }

    /** 仓库技能文件：SKILL.md 路径 + 原文 */
    public record RepoSkillFile(String path, String content) {
    }

    /** 仓库技能扫描结果 */
    public record RepoSkillsResult(
            String repoUrl,
            String repoType,
            String owner,
            String repo,
            String branch,
            int scannedFiles,
            List<RepoSkillFile> skills) {
    }

    /** 批量导入仓库技能请求 */
    public record RepoSkillImportRequest(String repoUrl, List<RepoSkillFile> skills) {
    }

    /** 单个技能的导入结果 */
    public record RepoSkillImportItem(String path, boolean ok, String alias, String message) {
    }

    /** 批量导入结果 */
    public record RepoSkillImportResult(int okCount, List<RepoSkillImportItem> items) {
    }

    /** 解析结果：任务信息 + 候选工具清单 */
    public record ParseResult(
            String jobId,
            String repoUrl,
            String repoType,
            String owner,
            String repo,
            String branch,
            String repoDescription,
            String parseMode,
            String summary,
            int filesAnalyzed,
            String suggestedServiceName,
            String suggestedEndpoint,
            List<CandidateTool> tools) {
    }

    /** 确认导入请求：目标服务配置 + 用户筛选后的工具清单 */
    public record ConfirmRequest(
            @jakarta.validation.constraints.NotBlank(message = "导入任务不能为空") String jobId,
            @jakarta.validation.constraints.NotBlank(message = "服务名称不能为空") String serviceName,
            String system,
            String transport,
            String auth,
            @jakarta.validation.constraints.NotBlank(message = "服务端点不能为空") String endpoint,
            String secretRef,
            String description,
            List<CandidateTool> tools) {
    }

    /** 确认导入结果 */
    public record ConfirmResult(
            String jobId,
            String serviceId,
            String serviceName,
            int toolCount,
            String status) {
    }

    /** 导入任务视图（历史记录） */
    public record JobView(
            String id,
            String repoUrl,
            String repoType,
            String repo,
            String branch,
            String status,
            String parseMode,
            String summary,
            int filesAnalyzed,
            int toolCount,
            String importedServiceId,
            String ownerActor,
            String error,
            String updatedAt) {
    }
}

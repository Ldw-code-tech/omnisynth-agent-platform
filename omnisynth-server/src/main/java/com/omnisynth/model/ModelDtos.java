package com.omnisynth.model;

import java.util.List;

/**
 * 模型路由对外 DTO 集合（P2-D）。
 *
 * <p>字段与前端 {@code ModelItem} 保持 camelCase 一致；调用结果额外返回
 * 使用量、耗时、是否降级与知识库引用，便于工作流节点与调试台直接展示。</p>
 */
public final class ModelDtos {

    private ModelDtos() {
    }

    /** 模型视图：密钥仅返回是否配置与掩码，明文永不出服务端 */
    public record ModelView(
            String id,
            String provider,
            String name,
            String modelId,
            String apiFormat,
            String baseUrl,
            String modelSeries,
            String contextWindow,
            String contextWindowIn,
            String contextWindowOut,
            List<String> capabilities,
            double priceIn,
            double priceOut,
            String status,
            boolean privateDeploy,
            String compliance,
            long callsToday,
            long avgLatency,
            int priority,
            String fallbackModelId,
            boolean hasApiKey,
            String apiKeyMasked,
            long tokenQuota,
            long tokensUsed,
            long tokensIn,
            long tokensOut
    ) {
    }

    /** 单个模型的 Token 与成本用量 */
    public record ModelUsageView(
            String id,
            String name,
            String provider,
            String modelId,
            long callsToday,
            long tokensIn,
            long tokensOut,
            long tokensUsed,
            long tokenQuota,
            double quotaUsedPercent,
            double cost
    ) {
    }

    /** 成本报表：按模型 + 汇总 */
    public record CostReportView(
            List<ModelUsageView> models,
            long totalTokens,
            long totalCalls,
            double totalCost,
            String currency
    ) {
    }

    /** 自定义模型接入请求 */
    public record ModelCreateRequest(
            String provider,
            String name,
            String modelId,
            String apiFormat,
            String baseUrl,
            String apiKey,
            String modelSeries,
            String contextWindowIn,
            String contextWindowOut,
            List<String> capabilities,
            Double priceIn,
            Double priceOut,
            Boolean privateDeploy,
            String compliance,
            Integer priority,
            String fallbackModelId,
            Long tokenQuota
    ) {
    }

    /**
     * 已接入模型的配置修改请求：全部字段可选，空值表示保持原配置不变；
     * apiKey 留空表示沿用原密钥（密钥明文仍不回传、不回显）。
     */
    public record ModelUpdateRequest(
            String provider,
            String name,
            String modelId,
            String apiFormat,
            String baseUrl,
            String apiKey,
            String modelSeries,
            String contextWindowIn,
            String contextWindowOut,
            List<String> capabilities,
            Double priceIn,
            Double priceOut,
            Boolean privateDeploy,
            String compliance,
            Integer priority,
            String fallbackModelId,
            Long tokenQuota
    ) {
    }

    /** 接入前连通性测试请求 */
    public record ModelConnectionRequest(
            String baseUrl,
            String apiKey,
            String modelId,
            String apiFormat
    ) {
    }

    /** 连通性测试结果 */
    public record ConnectionResult(
            boolean ok,
            int status,
            String message,
            long latencyMs
    ) {
    }

    /** 聊天消息：与 OpenAI Chat Completions 角色一致 */
    public record ChatMessage(String role, String content) {
    }

    /** 调试台 / 试跑请求；输出长度不由平台限制，由模型自身上下文窗口决定 */
    public record ChatRequest(
            String model,
            String prompt,
            String systemPrompt,
            Double temperature,
            Double topP,
            Double frequencyPenalty,
            List<String> knowledgeBaseIds,
            Integer topK
    ) {
    }

    /** Token 使用量 */
    public record Usage(int promptTokens, int completionTokens, int totalTokens) {
    }

    /** 知识引用片段：用于证明回答「有依据」 */
    public record ContextHit(
            String kbId,
            String kbName,
            String docName,
            int chunkNo,
            double similarity,
            String text
    ) {
    }

    /** 聊天结果（thinking 为模型思考过程，可能为空） */
    public record ChatResult(
            String modelId,
            String modelName,
            String content,
            String thinking,
            Usage usage,
            long latencyMs,
            boolean fallback,
            List<String> attemptedModels,
            List<ContextHit> contextHits
    ) {
    }

    /** 连通性检查结果 */
    public record PingResult(
            boolean ok,
            String mode,
            String baseUrl,
            int modelCount,
            String message
    ) {
    }

    /** 批量删除请求 */
    public record BatchDeleteRequest(List<String> ids) {
    }

    /** 调整 Token 配额 */
    public record QuotaRequest(Long tokenQuota) {
    }

    /** 模型路由总览指标 */
    public record StatsView(
            int total,
            int enabled,
            long callsToday,
            double avgLatency,
            double costToday
    ) {
    }
}

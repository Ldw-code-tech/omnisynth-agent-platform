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

    /** 模型视图 */
    public record ModelView(
            String id,
            String provider,
            String name,
            String modelId,
            String contextWindow,
            List<String> capabilities,
            double priceIn,
            double priceOut,
            String status,
            boolean privateDeploy,
            String compliance,
            long callsToday,
            long avgLatency,
            int priority,
            String fallbackModelId
    ) {
    }

    /** 聊天消息：与 OpenAI Chat Completions 角色一致 */
    public record ChatMessage(String role, String content) {
    }

    /** 调试台 / 试跑请求 */
    public record ChatRequest(
            String model,
            String prompt,
            String systemPrompt,
            Double temperature,
            Integer maxTokens,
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

    /** 聊天结果 */
    public record ChatResult(
            String modelId,
            String modelName,
            String content,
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

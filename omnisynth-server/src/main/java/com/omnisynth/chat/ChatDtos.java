package com.omnisynth.chat;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 会话接口的请求与响应模型。
 */
public final class ChatDtos {

    private ChatDtos() {
    }

    /**
     * 消息视图。
     *
     * <p>thinking 为模型思考过程，tokens/latencyMs 为本次回复的用量与耗时，
     * feedback 为点赞（up{$content}）/ 点踩（down）结果，feedbackText 为点踩原因，
     * sources 为该回答引用的知识库片段。</p>
     */
    public record MessageView(String id, String role, String content, String time,
                              String thinking, int tokens, long latencyMs,
                              String feedback, String feedbackText,
                              List<SourceView> sources) {
    }

    /** 知识库引用片段 */
    public record SourceView(String kbId, String kbName, String docName,
                             int chunkNo, double similarity, String text) {
    }

    public record SessionView(String id, String agentId, String agentName, String title,
                              String updatedAt, String status, List<MessageView> messages) {
    }

    public record SessionRequest(
            String agentId,
            @Size(max = 120) String agentName,
            @Size(max = 160) String title,
            @Size(max = 120) String modelId,
            List<String> knowledgeBaseIds
    ) {
    }

    public record SendRequest(@NotBlank String content) {
    }

    public record StreamRequest(
            String sessionId,
            String agentId,
            @Size(max = 120) String agentName,
            @Size(max = 120) String modelId,
            String systemPrompt,
            List<String> knowledgeBaseIds,
            @NotBlank String content
    ) {
    }

    public record ReplyView(String sessionId, MessageView message, int tokens, long latencyMs) {
    }

    /** 消息反馈请求：rating 取 up / down，原因选填 */
    public record FeedbackRequest(@NotBlank String rating, @Size(max = 500) String reason) {
    }

    /**
     * 智能体提示词只读视图。
     *
     * <p>用于前端「系统提示词」面板展示，只读不可编辑，编辑仍走智能体配置页。</p>
     */
    public record AgentPromptView(String agentId, String agentName, String modelId,
                                  String systemPrompt, List<String> knowledgeBaseIds,
                                  boolean inherited) {
    }
}

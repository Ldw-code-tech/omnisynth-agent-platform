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

    public record MessageView(String role, String content, String time) {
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
}

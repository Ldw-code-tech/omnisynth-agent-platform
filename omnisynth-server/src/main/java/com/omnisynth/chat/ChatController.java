package com.omnisynth.chat;

import com.omnisynth.common.ApiResult;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

/**
 * 会话接口。
 *
 * <p>普通请求返回完整回复；{@code /stream} 以 SSE 推送 start / delta / done / error 事件，
 * 前端可用 EventSource 或 fetch 流式读取。</p>
 */
@RestController
@RequestMapping("/api/v1/chat")
public class ChatController {

    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    @GetMapping("/sessions")
    public ApiResult<List<ChatDtos.SessionView>> listSessions() {
        return ApiResult.ok(chatService.listSessions());
    }

    @PostMapping("/sessions")
    public ApiResult<ChatDtos.SessionView> createSession(@Valid @RequestBody ChatDtos.SessionRequest request) {
        return ApiResult.ok(chatService.create(request));
    }

    @GetMapping("/sessions/{id}")
    public ApiResult<ChatDtos.SessionView> detail(@PathVariable String id) {
        return ApiResult.ok(chatService.detail(id));
    }

    @PostMapping("/sessions/{id}/messages")
    public ApiResult<ChatDtos.ReplyView> send(@PathVariable String id,
                                              @Valid @RequestBody ChatDtos.SendRequest request) {
        return ApiResult.ok(chatService.send(id, request.content()));
    }

    @PostMapping("/sessions/{id}/close")
    public ApiResult<ChatDtos.SessionView> close(@PathVariable String id) {
        return ApiResult.ok(chatService.close(id));
    }

    @DeleteMapping("/sessions/{id}")
    public ApiResult<Void> delete(@PathVariable String id) {
        chatService.delete(id);
        return ApiResult.ok();
    }

    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@Valid @RequestBody ChatDtos.StreamRequest request) {
        return chatService.stream(request);
    }

    /** 消息反馈：点赞 / 点踩（可带原因） */
    @PostMapping("/messages/{id}/feedback")
    public ApiResult<ChatDtos.MessageView> feedback(@PathVariable String id,
                                                    @Valid @RequestBody ChatDtos.FeedbackRequest request) {
        return ApiResult.ok(chatService.feedback(id, request));
    }

    /** 重新生成：以上一条用户提问为准覆盖该助手回答 */
    @PostMapping("/messages/{id}/regenerate")
    public ApiResult<ChatDtos.MessageView> regenerate(@PathVariable String id) {
        return ApiResult.ok(chatService.regenerate(id));
    }

    /** 智能体提示词只读视图：供对话页展开查看系统提示词与知识库绑定 */
    @GetMapping("/agents/{agentId}/prompt")
    public ApiResult<ChatDtos.AgentPromptView> agentPrompt(@PathVariable String agentId) {
        return ApiResult.ok(chatService.agentPrompt(agentId));
    }

    /** 会话内附件上传：抽取文本后作为用户消息进入上下文 */
    @PostMapping(value = "/sessions/{id}/attachments",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResult<ChatDtos.MessageView> uploadAttachment(
            @PathVariable String id,
            @org.springframework.web.bind.annotation.RequestPart("file")
            org.springframework.web.multipart.MultipartFile file) {
        return ApiResult.ok(chatService.uploadAttachment(id, file));
    }
}

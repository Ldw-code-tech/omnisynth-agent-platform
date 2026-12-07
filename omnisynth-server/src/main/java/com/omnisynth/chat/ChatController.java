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
}

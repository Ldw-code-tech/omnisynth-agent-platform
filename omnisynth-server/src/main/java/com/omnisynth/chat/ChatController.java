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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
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

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ChatController.class);

    private final ChatService chatService;
    /** 对话附件上传（T-M5-02）：文件先落工作空间再以 @ 引用 */
    private final ChatUploadService uploadService;
    /** 输入约束（T-M5-05）：前端据此做前置校验 */
    private final InputValidator inputValidator;

    public ChatController(ChatService chatService,
                          ChatUploadService uploadService,
                          InputValidator inputValidator) {
        this.chatService = chatService;
        this.uploadService = uploadService;
        this.inputValidator = inputValidator;
    }

    /**
     * 输入约束（T-M5-05）：单文件上限、文件数上限、允许的图片与文件类型。
     * 前端进入对话页时拉一次即可，避免两端口径漂移。
     */
    @GetMapping("/input-limits")
    public ApiResult<ChatDtos.InputLimits> inputLimits() {
        return ApiResult.ok(inputValidator.limits());
    }

    /**
     * 上传对话附件（T-M5-02）。
     *
     * <p>多文件输入走「上传工作空间 → 返回可引用片段 → 用户 @ 引用」链路，
     * 消息里只存路径与元信息，不回传本体。</p>
     */
    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResult<ChatDtos.UploadResult> upload(@RequestParam("file") MultipartFile file) {
        try {
            return ApiResult.ok(uploadService.upload(file.getOriginalFilename(), file.getBytes()));
        } catch (java.io.IOException e) {
            throw com.omnisynth.common.BizException.badRequest("文件读取失败：" + e.getMessage());
        }
    }

    /**
     * 语音输入转写（T-M5-04）。
     *
     * <p>服务端未配置 ASR 时返回 {@code degraded=true} 的结构化结果，
     * 前端据此自动回退到浏览器 Web Speech 识别，用户无感知中断。</p>
     *
     * <p>已配置但识别失败（网络/鉴权/超限）时同样返回 {@code degraded=true}，
     * 但把真实原因放进 {@code message}，既不阻断用户输入，也不掩盖故障。</p>
     */
    @PostMapping(value = "/asr", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResult<ChatDtos.AsrResult> asr(@RequestParam("file") MultipartFile file) {
        try {
            ChatDtos.UploadResult uploaded = uploadService.upload(file.getOriginalFilename(), file.getBytes());
            ChatDtos.ContentPart part = uploaded.part();
            String text = chatService.transcribeAudio(part);
            if (text == null || text.isBlank()) {
                return ApiResult.ok(new ChatDtos.AsrResult(null, "browser", true,
                        "服务端语音识别未配置，已切换为浏览器识别，请直接说话"));
            }
            return ApiResult.ok(new ChatDtos.AsrResult(text, "asr", false, null));
        } catch (AsrClient.AsrException e) {
            // 识别服务异常：保留降级能力，同时把原因透出给用户与日志
            log.warn("语音识别失败，回退浏览器识别：{}", e.getMessage());
            return ApiResult.ok(new ChatDtos.AsrResult(null, "browser", true,
                    "语音识别失败（" + e.getMessage() + "），已切换为浏览器识别"));
        } catch (java.io.IOException e) {
            throw com.omnisynth.common.BizException.badRequest("语音文件读取失败：" + e.getMessage());
        }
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
        return ApiResult.ok(chatService.send(id, request));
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

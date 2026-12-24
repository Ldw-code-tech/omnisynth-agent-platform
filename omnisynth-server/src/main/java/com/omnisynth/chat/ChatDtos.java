package com.omnisynth.chat;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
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
     *
     * <p>{@code parts} 是多模态内容数组（T-M5-01）；纯文本消息返回空数组，
     * 前端只按 {@code content} 渲染即可，存量消息天然兼容。</p>
     */
    public record MessageView(String id, String role, String content, String time,
                              String thinking, int tokens, long latencyMs,
                              String feedback, String feedbackText,
                              List<SourceView> sources,
                              List<ContentPart> parts) {
    }

    /**
     * 多模态内容片段（T-M5-01）。
     *
     * <p>只保留「模型与前端都需要」的最小字段集：</p>
     * <ul>
     *   <li>{@code type}：text / image / file / audio；</li>
     *   <li>{@code text}：text 类型必填，其余类型可放用户的补充说明；</li>
     *   <li>{@code url}：图片与音频的可访问地址（工作空间下载地址）；</li>
     *   <li>{@code name} / {@code mimeType} / {@code size}：文件类片段的元信息，用于前端回显；</li>
     *   <li>{@code workspacePath}：片段对应的文件在工作空间内的路径，便于溯源与复用。</li>
     * </ul>
     */
    public record ContentPart(String type,
                              String text,
                              String url,
                              String name,
                              String mimeType,
                              Long size,
                              String workspacePath) {

        /** 是否为纯文本片段 */
        public boolean isText() {
            return "text".equalsIgnoreCase(type);
        }
    }

    /** 知识库引用片段 */
    public record SourceView(String kbId, String kbName, String docName,
                             int chunkNo, double similarity, String text) {
    }

    public record SessionView(String id, String agentId, String agentName, String title,
                              String updatedAt, String status, List<MessageView> messages) {
    }

    /**
     * 建会话请求。
     *
     * <p>生成参数（温度 / Top P / 最大 Token / 频率惩罚）随会话一起落下，
     * 后续每条消息都按这份参数调用模型，这样工作台「调参 → 再试运行」才有实际效果。
     * 传 null 表示走平台默认值。</p>
     */
    public record SessionRequest(
            String agentId,
            @Size(max = 120) String agentName,
            @Size(max = 160) String title,
            @Size(max = 120) String modelId,
            List<String> knowledgeBaseIds,
            @DecimalMin("0.0") @DecimalMax("2.0") Double temperature,
            @DecimalMin("0.0") @DecimalMax("1.0") Double topP,
            @Min(1) @Max(32768) Integer maxTokens,
            @DecimalMin("-2.0") @DecimalMax("2.0") Double frequencyPenalty
    ) {
        /** 兼容旧调用：只带会话基本信息，生成参数走平台默认 */
        public SessionRequest(String agentId, String agentName, String title, String modelId,
                              List<String> knowledgeBaseIds) {
            this(agentId, agentName, title, modelId, knowledgeBaseIds, null, null, null, null);
        }
    }

    /**
     * 发送消息请求（T-M5-01 多模态）。
     *
     * <p>{@code content} 与 {@code parts} 二选一或同时传：
     * 纯文本沿用 {@code content}；带图片 / 文件 / 语音时传 {@code parts}，
     * 其中 text 片段自动拼成给模型的提问。</p>
     *
     * @param workspaceId 工作空间 ID（T-M1-11）：传了才启用 {@code @文件} 引用解析，
     *                    未传时 {@code @} 字符按普通文本处理，避免误伤邮箱等写法
     */
    public record SendRequest(String content, List<ContentPart> parts, String workspaceId) {
    }

    /* ============================================================
     * 多模态辅助视图（T-M5-01 / T-M5-02 / T-M5-04 / T-M5-05）
     * ============================================================ */

    /**
     * 上传结果：文件先落工作空间（T-M5-02），再以 {@code @} 引用进入对话。
     *
     * @param part     可直接塞进下一次 {@code SendRequest.parts} 的内容片段
     * @param reference 建议插入输入框的引用文本，如 {@code @报告.pdf}
     */
    public record UploadResult(ContentPart part, String reference) {
    }

    /**
     * 输入约束（T-M5-05）：前端据此做前置校验，避免用户上传后才报错。
     *
     * @param maxBytes        单文件大小上限（字节）
     * @param maxFiles        单条消息可带文件数上限
     * @param allowedImageTypes 允许的图片 MIME 类型
     * @param allowedFileTypes  允许的文件扩展名（小写、不含点）
     * @param maxParts        单条消息内容片段数上限
     */
    public record InputLimits(long maxBytes,
                              int maxFiles,
                              List<String> allowedImageTypes,
                              List<String> allowedFileTypes,
                              int maxParts) {
    }

    /**
     * 语音转写结果（T-M5-04）。
     *
     * @param text      转写后的文本（已去语气词）
     * @param provider  实际使用的识别通道：asr（服务端）/ browser（浏览器兜底）
     * @param degraded  true 表示服务端 ASR 未配置，前端应改用浏览器识别
     * @param message   降级时的中文提示，前端可直接展示
     */
    public record AsrResult(String text, String provider, boolean degraded, String message) {
    }

    public record StreamRequest(
            String sessionId,
            String agentId,
            @Size(max = 120) String agentName,
            @Size(max = 120) String modelId,
            String systemPrompt,
            List<String> knowledgeBaseIds,
            String content,
            /* ---- T-M5-01 多模态：content 可为空，改为传 parts 数组 ---- */
            List<ContentPart> parts,
            /* ---- T-M1-11 @文件 引用：限定解析范围的工作空间 ---- */
            String workspaceId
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

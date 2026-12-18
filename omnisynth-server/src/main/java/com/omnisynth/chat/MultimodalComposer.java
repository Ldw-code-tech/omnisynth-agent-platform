package com.omnisynth.chat;

import com.omnisynth.common.BizException;
import com.omnisynth.model.ModelDtos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

/**
 * 多模态内容装配器（T-M5-01 / T-M5-03）。
 *
 * <p>把前端上送的 {@link ChatDtos.ContentPart} 数组翻译成模型能吃的东西：</p>
 * <ul>
 *   <li><b>文本片段</b>：按顺序拼成用户提问正文；</li>
 *   <li><b>图片片段</b>：若模型支持视觉输入，转成 OpenAI 兼容的
 *       {@code image_url}（内联 base64）随消息上送；不支持时<b>明确提示</b>用户，
 *       而不是静默把图片丢掉（T-M5-03 验收口径）；</li>
 *   <li><b>文件片段</b>：文本类文件抽取正文拼进提问；二进制格式给出明确引导；</li>
 *   <li><b>语音片段</b>：走 ASR 转写，转写结果作为文本进入提问。</li>
 * </ul>
 *
 * <p>设计取舍：图片走 base64 内联而非公网 URL，避免内网工作空间地址模型侧不可达；
 * 单图大小由 {@link InputValidator} 前置限制，不会撑爆请求体。</p>
 */
@Component
public class MultimodalComposer {

    private static final Logger log = LoggerFactory.getLogger(MultimodalComposer.class);

    /** 装配结果：提问正文 + 图片数据（模型侧可用的完整 data URL 列表） */
    public record Composed(String prompt, List<String> imageDataUrls, List<String> warnings) {
    }

    private final InputValidator inputValidator;
    private final ChatAttachmentService attachmentService;

    public MultimodalComposer(InputValidator inputValidator, ChatAttachmentService attachmentService) {
        this.inputValidator = inputValidator;
        this.attachmentService = attachmentService;
    }

    /**
     * 装配消息。
     *
     * @param text  纯文本提问（可能是空，带 parts 时以 parts 的文本片段为准）
     * @param parts 多模态片段
     */
    public Composed compose(String text, List<ChatDtos.ContentPart> parts) {
        inputValidator.validateText(text);
        if (parts == null || parts.isEmpty()) {
            String prompt = text == null ? "" : text.trim();
            if (prompt.isEmpty()) {
                throw BizException.badRequest("消息内容不能为空");
            }
            return new Composed(prompt, List.of(), List.of());
        }
        inputValidator.validateParts(parts);

        StringBuilder prompt = new StringBuilder();
        List<String> images = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        // 纯文本提问作为首段，保持用户原始表达顺序
        if (text != null && !text.isBlank()) {
            prompt.append(text.trim());
        }

        for (ChatDtos.ContentPart part : parts) {
            String type = part.type().strip().toLowerCase(Locale.ROOT);
            switch (type) {
                case "text" -> {
                    if (part.text() != null && !part.text().isBlank()) {
                        appendLine(prompt, part.text().trim());
                    }
                }
                case "image" -> {
                    // 图片本体转 data URL：模型侧按 OpenAI 视觉格式直接读取
                    images.add(toDataUrl(part));
                    appendLine(prompt, "【图片】" + label(part));
                    if (part.text() != null && !part.text().isBlank()) {
                        appendLine(prompt, "图片说明：" + part.text().trim());
                    }
                }
                case "file" -> {
                    String extracted = attachmentService.extractText(part);
                    if (extracted == null || extracted.isBlank()) {
                        warnings.add("文件「" + label(part) + "」未能提取到文本内容，已跳过");
                    } else {
                        appendLine(prompt, "【文件】" + label(part) + "\n" + extracted);
                    }
                }
                case "audio" -> {
                    // 识别服务异常不应打断整条消息：降级为 warning，其余内容照常发送
                    String transcript;
                    try {
                        transcript = attachmentService.transcribe(part);
                    } catch (AsrClient.AsrException e) {
                        warnings.add("语音「" + label(part) + "」识别失败：" + e.getMessage());
                        continue;
                    }
                    if (transcript == null || transcript.isBlank()) {
                        warnings.add("语音「" + label(part) + "」未能识别出内容，已跳过");
                    } else {
                        appendLine(prompt, "【语音转写】" + transcript);
                    }
                }
                default -> throw BizException.badRequest("不支持的内容类型：" + part.type());
            }
        }
        if (prompt.toString().isBlank()) {
            throw BizException.badRequest("消息内容不能为空（请补充文字说明或重新选择文件）");
        }
        return new Composed(prompt.toString().trim(), images, warnings);
    }

    /**
     * 判断模型是否支持视觉输入，并据此决定图片是否真的送给模型。
     *
     * <p>判断依据是模型名关键词：主流多模态模型（gpt-4o / gpt-4.1 / qwen-vl / glm-4v /
     * doubao-vision / claude-3 / gemini 等）包含视觉能力标识。拿不准时按「不支持」处理并提示，
     * 宁可让用户知道图片没被理解，也不制造「模型已看图」的错觉。</p>
     */
    public boolean supportsVision(String modelName) {
        if (modelName == null || modelName.isBlank()) {
            return false;
        }
        String name = modelName.toLowerCase(Locale.ROOT);
        return name.contains("vision") || name.contains("-vl") || name.contains("4o")
                || name.contains("4.1") || name.contains("glm-4v") || name.contains("claude-3")
                || name.contains("gemini") || name.contains("omni");
    }

    /**
     * 组装给模型的消息列表：在纯文本消息基础上补充图片内容。
     *
     * <p>模型支持视觉时，把图片以 {@code content} 数组形式追加到用户消息中
     * （OpenAI 兼容格式）；不支持时返回原消息列表，并由调用方把 warnings 回给前端。</p>
     */
    public List<ModelDtos.ChatMessage> withImages(List<ModelDtos.ChatMessage> messages,
                                                  List<String> imageDataUrls,
                                                  boolean visionSupported) {
        if (imageDataUrls == null || imageDataUrls.isEmpty() || !visionSupported) {
            return messages;
        }
        List<ModelDtos.ChatMessage> result = new ArrayList<>(messages.size());
        for (ModelDtos.ChatMessage message : messages) {
            boolean last = message == messages.get(messages.size() - 1);
            if (last && "user".equals(message.role())) {
                // 用隐藏标记把图片附在文本后：LiteLlmClient 识别该前缀后转为 content 数组
                result.add(new ModelDtos.ChatMessage("user",
                        message.content() + "\n" + IMAGE_MARKER + String.join(IMAGE_SEPARATOR, imageDataUrls)));
            } else {
                result.add(message);
            }
        }
        return result;
    }

    /**
     * 图片消息标记：LiteLlmClient 见到该标记后把正文切成
     * {@code [{type:text},{type:image_url}...]} 的标准多模态结构。
     *
     * <p>用标记串联而不改 {@link ModelDtos.ChatMessage} 的结构，是为了让所有既有
     * 调用方（工作流、任务、调试台）零改动，只有聊天链路会带上标记。</p>
     */
    public static final String IMAGE_MARKER = "\u0000IMAGES\u0000";
    /** 多张图片之间的分隔符 */
    public static final String IMAGE_SEPARATOR = "\u0000|\u0000";

    /** 图片转 data URL：{@code data:image/png;base64,xxxx} */
    private String toDataUrl(ChatDtos.ContentPart part) {
        byte[] bytes = attachmentService.readBytes(part);
        String mime = part.mimeType() == null || part.mimeType().isBlank()
                ? guessMime(part.name()) : part.mimeType();
        log.debug("装配图片到模型消息：{} · {} 字节", label(part), bytes.length);
        return "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(bytes);
    }

    private String guessMime(String fileName) {
        String name = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        if (name.endsWith(".png")) {
            return "image/png";
        }
        if (name.endsWith(".gif")) {
            return "image/gif";
        }
        if (name.endsWith(".webp")) {
            return "image/webp";
        }
        if (name.endsWith(".bmp")) {
            return "image/bmp";
        }
        return "image/jpeg";
    }

    private void appendLine(StringBuilder builder, String line) {
        if (builder.length() > 0) {
            builder.append("\n");
        }
        builder.append(line);
    }

    private String label(ChatDtos.ContentPart part) {
        return part.name() == null || part.name().isBlank() ? "未命名附件" : part.name();
    }
}

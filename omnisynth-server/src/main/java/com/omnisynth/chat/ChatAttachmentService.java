package com.omnisynth.chat;

import com.omnisynth.common.BizException;
import com.omnisynth.workspace.WorkspaceDtos;
import com.omnisynth.workspace.WorkspaceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * 对话附件服务（T-M5-02 / T-M5-04）。
 *
 * <p>多模态片段的「取内容」统一走这里，避免各处重复处理路径、编码与异常：</p>
 * <ul>
 *   <li>{@link #readBytes}：按工作空间路径读取原始字节，图片与音频都走这条；</li>
 *   <li>{@link #extractText}：文本类文件抽取正文，二进制格式给出明确引导；</li>
 *   <li>{@link #transcribe}：语音片段转写，未配置 ASR 时明确提示降级，不静默返回空。</li>
 * </ul>
 *
 * <p>片段来源统一是工作空间（T-M5-02：本地文件先上传工作空间再引用），
 * 因此这里只认 {@code workspacePath}，不接受任意外部 URL，避免 SSRF 与越权读取。</p>
 */
@Component
public class ChatAttachmentService {

    private static final Logger log = LoggerFactory.getLogger(ChatAttachmentService.class);
    /** 文本抽取上限：超出截断，避免单文件把上下文打爆 */
    private static final int MAX_CHARS = 60_000;

    private final WorkspaceService workspaceService;
    private final AttachmentTextExtractor attachmentTextExtractor;
    private final AsrClient asrClient;

    public ChatAttachmentService(WorkspaceService workspaceService,
                                 AttachmentTextExtractor attachmentTextExtractor,
                                 AsrClient asrClient) {
        this.workspaceService = workspaceService;
        this.attachmentTextExtractor = attachmentTextExtractor;
        this.asrClient = asrClient;
    }

    /**
     * 读取片段对应的原始字节。
     *
     * @param part 必须是带 workspacePath 与 workspaceId 的片段
     */
    public byte[] readBytes(ChatDtos.ContentPart part) {
        String path = part.workspacePath();
        if (path == null || path.isBlank()) {
            throw BizException.badRequest("附件缺少工作空间路径，无法读取：" + displayName(part));
        }
        String workspaceId = workspaceIdOf(part);
        WorkspaceDtos.FileContent content = workspaceService.read(workspaceId, path);
        return content.data();    }

    /**
     * 文本抽取：仅支持文本类格式，二进制格式明确引导走知识库。
     *
     * <p>与一期 {@link AttachmentTextExtractor} 同口径，扩展名判断一致，
     * 保证「直接上传附件」与「工作空间引用」两种入口体验相同。</p>
     */
    public String extractText(ChatDtos.ContentPart part) {
        String name = displayName(part);
        try {
            byte[] bytes = readBytes(part);
            return attachmentTextExtractor.extract(name, bytes);
        } catch (BizException e) {
            throw e;
        } catch (IllegalArgumentException e) {
            // 不支持的格式：转成 400 并带上引导语，前端可直接弹出
            throw BizException.badRequest(e.getMessage());
        } catch (Exception e) {
            log.warn("对话附件文本抽取失败：{} {}", name, e.getMessage());
            throw BizException.badRequest("附件解析失败：" + name + "（" + e.getMessage() + "）");
        }
    }

    /**
     * 语音转写（T-M5-04）。
     *
     * <p>走 {@link AsrClient} 调用已配置的真实识别服务；未配置识别服务时返回 null，
     * 由上层以结构化提示引导前端改用浏览器 Web Speech 识别，
     * 从而满足「未配置降级浏览器识别」的验收口径。</p>
     *
     * <p>已配置但调用失败时不吞异常：抛 {@link AsrClient.AsrException}，
     * 上层转成带原因的错误回执，避免用户以为「录音没声音」。</p>
     */
    public String transcribe(ChatDtos.ContentPart part) {
        String name = displayName(part);
        if (!asrClient.available()) {
            log.info("语音片段待转写：{}（服务端 ASR 未配置，前端将回退浏览器识别）", name);
            return null;
        }
        byte[] bytes = readBytes(part);
        if (bytes.length == 0) {
            return null;
        }
        String text = asrClient.transcribe(name, part.mimeType(), bytes);
        log.info("语音片段转写完成：{} · {} 字节 · 模型 {} · {} 字",
                name, bytes.length, asrClient.model(), text == null ? 0 : text.length());
        return text;
    }

    /** 片段若未带 workspaceId，回落到当前用户默认工作空间 */
    private String workspaceIdOf(ChatDtos.ContentPart part) {
        // ContentPart 不直接带 workspaceId：URL 里由上层拼好，路径即可定位；
        // 这里统一用默认工作空间，因为上传接口（T-M5-02）就是往默认空间写的。
        return workspaceService.ensureDefaultWorkspace().id();
    }

    private String displayName(ChatDtos.ContentPart part) {
        return part.name() == null || part.name().isBlank() ? "未命名附件" : part.name();
    }

    /** 扩展名小写（供上层判断素材类型） */
    static String extensionOf(String fileName) {
        if (fileName == null) {
            return "";
        }
        int dot = fileName.lastIndexOf('.');
        return dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}

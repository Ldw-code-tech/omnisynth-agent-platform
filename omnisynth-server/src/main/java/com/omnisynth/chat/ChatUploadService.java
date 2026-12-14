package com.omnisynth.chat;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.BizException;
import com.omnisynth.workspace.WorkspaceDtos;
import com.omnisynth.workspace.WorkspaceService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 对话附件上传服务（T-M5-02）。
 *
 * <p>多文件输入的正确姿势是「先落工作空间，再 {@code @} 引用」：</p>
 * <ol>
 *   <li>文件上传到当前用户默认工作空间的固定目录 {@code /对话附件}；</li>
 *   <li>返回可直接放进 {@code parts} 的内容片段 + 建议的 {@code @文件名} 引用文本；</li>
 *   <li>对话消息里只存路径与元信息，不回传文件本体，避免消息表膨胀。</li>
 * </ol>
 *
 * <p>同一会话里连续引用多个文件时，每个文件独立落一个片段，顺序即用户选择顺序，
 * {@link MultimodalComposer} 按顺序拼接，保证「多文件连续引用正确解析」。</p>
 */
@Service
public class ChatUploadService {

    /** 对话附件统一目录：与任务产物目录区分，便于配额统计与清理 */
    private static final String ATTACH_DIR = "/对话附件";
    /** 工作空间文件路径前缀：前端据此拼下载地址（与工作空间接口同源） */
    private static final String DOWNLOAD_PREFIX = "/api/v1/workspace/";
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final WorkspaceService workspaceService;
    private final InputValidator inputValidator;
    private final AuditService auditService;

    public ChatUploadService(WorkspaceService workspaceService,
                             InputValidator inputValidator,
                             AuditService auditService) {
        this.workspaceService = workspaceService;
        this.inputValidator = inputValidator;
        this.auditService = auditService;
    }

    /**
     * 上传单个文件到工作空间并返回可引用的内容片段。
     *
     * @param originalName 原始文件名
     * @param bytes        文件内容
     */
    @Transactional
    public ChatDtos.UploadResult upload(String originalName, byte[] bytes) {
        String name = originalName == null || originalName.isBlank() ? "附件" : originalName.trim();
        // T-M5-05：大小与类型前置校验，超限直接给出结构化错误
        inputValidator.validateUpload(name, bytes == null ? 0 : bytes.length);

        String workspaceId = workspaceService.ensureDefaultWorkspace().id();
        workspaceService.ensureDir(workspaceId, ATTACH_DIR);
        // 同名文件会冲突（工作空间语义），这里加时间戳前缀保证可重复上传同名文件
        String storedName = LocalDateTime.now().format(TS_FMT) + "_" + sanitize(name);
        WorkspaceDtos.FileView file = workspaceService.upload(workspaceId, ATTACH_DIR, storedName, bytes);

        String mime = mimeOf(name);
        String type = typeOf(mime, name);
        // 下载地址带工作空间 ID 与路径，前端点击即可预览/下载原文件
        String url = DOWNLOAD_PREFIX + workspaceId + "/files/download?path="
                + urlEncode(file.path());
        ChatDtos.ContentPart part = new ChatDtos.ContentPart(type, null, url, name, mime,
                (long) (bytes == null ? 0 : bytes.length), file.path());
        auditService.success("上传对话附件", name, "会话附件",
                "工作空间 " + workspaceId + " · " + (bytes == null ? 0 : bytes.length) + " 字节");
        return new ChatDtos.UploadResult(part, "@" + name);
    }

    /** 素材类型判定：图片走视觉通道，音频走 ASR，其余按文件处理 */
    private String typeOf(String mime, String fileName) {
        if (mime.startsWith("image/")) {
            return "image";
        }
        String ext = ChatAttachmentService.extensionOf(fileName);
        if ("wav".equals(ext) || "mp3".equals(ext) || "m4a".equals(ext)
                || "webm".equals(ext) || "ogg".equals(ext) || "amr".equals(ext)) {
            return "audio";
        }
        return "file";
    }

    /** 按扩展名推断 MIME：图片精确到格式，其余给通用二进制类型 */
    private String mimeOf(String fileName) {
        String ext = ChatAttachmentService.extensionOf(fileName);
        return switch (ext) {
            case "png" -> "image/png";
            case "jpg", "jpeg" -> "image/jpeg";
            case "gif" -> "image/gif";
            case "webp" -> "image/webp";
            case "bmp" -> "image/bmp";
            case "wav" -> "audio/wav";
            case "mp3" -> "audio/mpeg";
            case "m4a" -> "audio/mp4";
            case "webm" -> "audio/webm";
            case "ogg" -> "audio/ogg";
            case "amr" -> "audio/amr";
            case "pdf" -> "application/pdf";
            case "txt", "md", "markdown", "csv", "tsv", "log" -> "text/plain";
            case "json" -> "application/json";
            default -> "application/octet-stream";
        };
    }

    /** 文件名净化：去掉路径分隔符与控制字符，避免目录穿越 */
    private String sanitize(String name) {
        String cleaned = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        return cleaned.length() > 80 ? cleaned.substring(cleaned.length() - 80) : cleaned;
    }

    private String urlEncode(String value) {
        try {
            return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8)
                    .replace("+", "%20");
        } catch (Exception e) {
            throw BizException.badRequest("附件路径编码失败");
        }
    }
}

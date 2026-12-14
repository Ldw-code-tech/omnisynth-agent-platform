package com.omnisynth.chat;

import com.omnisynth.common.BizException;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 对话输入校验器（T-M5-05）。
 *
 * <p>多模态输入把「一段文字」扩展成「文字 + 图片 + 文件 + 语音」，风险面随之扩大：
 * 用户可能上传超大文件打满磁盘、传可执行文件绕过安全策略、或一条消息塞上百个附件
 * 把模型上下文打爆。本组件把这些规则集中到一处，保证：</p>
 * <ul>
 *   <li><b>结构化错误</b>：超限一律抛 400 + 中文可读原因，不静默失败；</li>
 *   <li><b>类型白名单</b>：图片只认 png/jpg/gif/webp/bmp，文档只认文本类与常见办公格式，
 *       可执行文件、脚本、压缩包一律拒绝；</li>
 *   <li><b>数量与总量双控</b>：单文件大小 + 单条消息片段数，避免上下文爆掉。</li>
 * </ul>
 *
 * <p>前端拿到的 {@link ChatDtos.InputLimits} 与这里完全同源，避免两端口径漂移。</p>
 */
@Component
public class InputValidator {

    /** 单文件大小上限：10MB（与知识库解析侧对齐，便于后续迁移） */
    private static final long MAX_BYTES = 10L * 1024 * 1024;
    /** 单条消息最多带的非文本片段数 */
    private static final int MAX_FILES = 6;
    /** 单条消息内容片段总数上限（含文本片段） */
    private static final int MAX_PARTS = 12;
    /** 文本输入字符上限：超出直接拒绝，避免提示词注入检测被长文拖慢 */
    private static final int MAX_TEXT_CHARS = 60_000;

    /** 图片 MIME 白名单 */
    private static final List<String> IMAGE_TYPES = List.of(
            "image/png", "image/jpeg", "image/jpg", "image/gif", "image/webp", "image/bmp");
    /** 文件扩展名白名单：文本类 + 常见办公格式 + 音频（语音输入） */
    private static final List<String> FILE_TYPES = List.of(
            "txt", "md", "markdown", "csv", "tsv", "json", "yml", "yaml", "log", "xml",
            "html", "htm", "sql", "properties", "ini", "conf",
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
            "wav", "mp3", "m4a", "webm", "ogg", "amr");
    /** 明确拒绝的危险扩展名（即使误加进白名单也不放行） */
    private static final Set<String> BLOCKED = Set.of(
            "exe", "bat", "cmd", "com", "msi", "dll", "so", "sh", "ps1", "jar",
            "zip", "rar", "7z", "tar", "gz", "apk", "dmg", "vbs", "js");

    /** 对外暴露的约束快照 */
    public ChatDtos.InputLimits limits() {
        return new ChatDtos.InputLimits(MAX_BYTES, MAX_FILES, IMAGE_TYPES, FILE_TYPES, MAX_PARTS);
    }

    /**
     * 校验整条消息的片段列表。
     *
     * @param parts 内容片段；为空表示纯文本消息，直接放行
     */
    public void validateParts(List<ChatDtos.ContentPart> parts) {
        if (parts == null || parts.isEmpty()) {
            return;
        }
        if (parts.size() > MAX_PARTS) {
            throw BizException.badRequest("单条消息最多包含 " + MAX_PARTS + " 个内容片段，当前 "
                    + parts.size() + " 个，请精简后重试");
        }
        int files = 0;
        for (ChatDtos.ContentPart part : parts) {
            if (part == null || part.type() == null || part.type().isBlank()) {
                throw BizException.badRequest("内容片段缺少类型（text / image / file / audio）");
            }
            String type = part.type().strip().toLowerCase(Locale.ROOT);
            switch (type) {
                case "text" -> {
                    if (part.text() != null && part.text().length() > MAX_TEXT_CHARS) {
                        throw BizException.badRequest("文本内容超过 " + MAX_TEXT_CHARS + " 字符，请分段发送");
                    }
                }
                case "image" -> {
                    files++;
                    requireUrl(part);
                    checkMime(part.mimeType(), IMAGE_TYPES, "图片", "png / jpg / gif / webp / bmp");
                }
                case "file" -> {
                    files++;
                    requireUrl(part);
                    checkExtension(part.name());
                }
                case "audio" -> {
                    files++;
                    requireUrl(part);
                    checkExtension(part.name());
                }
                default -> throw BizException.badRequest("不支持的内容类型：" + part.type()
                        + "（仅支持 text / image / file / audio）");
            }
            if (part.size() != null && part.size() > MAX_BYTES) {
                throw BizException.badRequest("单个附件不能超过 " + (MAX_BYTES / 1024 / 1024)
                        + "MB：" + displayName(part));
            }
        }
        if (files > MAX_FILES) {
            throw BizException.badRequest("单条消息最多附带 " + MAX_FILES + " 个文件，当前 "
                    + files + " 个，请分批发送");
        }
    }

    /**
     * 校验单个上传文件（T-M5-02 上传工作空间前的准入检查）。
     *
     * @param fileName 原始文件名
     * @param size     字节数
     */
    public void validateUpload(String fileName, long size) {
        if (size <= 0) {
            throw BizException.badRequest("文件内容为空，请重新选择");
        }
        if (size > MAX_BYTES) {
            throw BizException.badRequest("文件超过 " + (MAX_BYTES / 1024 / 1024) + "MB 上限："
                    + fileName + "（" + (size / 1024 / 1024 + 1) + "MB）");
        }
        checkExtension(fileName);
    }

    /** 校验纯文本提问长度 */
    public void validateText(String text) {
        if (text != null && text.length() > MAX_TEXT_CHARS) {
            throw BizException.badRequest("提问内容超过 " + MAX_TEXT_CHARS + " 字符，请分段发送");
        }
    }

    /** 图片 MIME 必须在白名单内；MIME 缺失时按文件名兜底推断 */
    private void checkMime(String mimeType, List<String> allowed, String label, String hint) {
        String mime = mimeType == null ? "" : mimeType.strip().toLowerCase(Locale.ROOT);
        if (!mime.isEmpty() && allowed.contains(mime)) {
            return;
        }
        throw BizException.badRequest(label + "格式不支持"
                + (mime.isEmpty() ? "" : "：" + mime) + "，仅支持 " + hint);
    }

    /** 扩展名白名单 + 危险类型黑名单 */
    private void checkExtension(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            throw BizException.badRequest("附件缺少文件名，无法识别类型");
        }
        String ext = extension(fileName);
        if (ext.isEmpty()) {
            throw BizException.badRequest("附件缺少扩展名，无法识别类型：" + fileName);
        }
        if (BLOCKED.contains(ext)) {
            throw BizException.badRequest("出于安全考虑，不支持上传 ." + ext + " 文件");
        }
        if (!FILE_TYPES.contains(ext)) {
            throw BizException.badRequest("不支持 ." + ext + " 格式，支持：" + String.join(" / ", FILE_TYPES));
        }
    }

    /** 非文本片段必须带可访问地址，否则前端无法回显、服务端也无法取内容 */
    private void requireUrl(ChatDtos.ContentPart part) {
        if (part.url() == null || part.url().isBlank()) {
            throw BizException.badRequest("内容片段缺少文件地址：" + displayName(part));
        }
    }

    private String extension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot < 0 || dot == fileName.length() - 1
                ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private String displayName(ChatDtos.ContentPart part) {
        return part.name() == null || part.name().isBlank() ? "未命名附件" : part.name();
    }
}

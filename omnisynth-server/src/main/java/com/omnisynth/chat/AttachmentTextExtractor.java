package com.omnisynth.chat;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 会话附件文本抽取。
 *
 * <p>对话场景的附件只用于给模型提供上下文，不做格式保真，因此仅处理纯文本类：
 * txt / md / csv / json / yml / log / html 按 UTF-8 解码（非法字节以替换符兜底），
 * 其余二进制格式明确报错，避免把乱码喂给模型。台账文件可引导用户走知识库导入，
 * 由知识库侧做分片与检索。</p>
 */
final class AttachmentTextExtractor {

    private static final int MAX_CHARS = 60_000;

    private AttachmentTextExtractor() {
    }

    static String extract(String fileName, byte[] bytes) {
        String lower = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        String ext = lower.contains(".") ? lower.substring(lower.lastIndexOf('.') + 1) : "";
        boolean textLike = switch (ext) {
            case "txt", "md", "markdown", "csv", "tsv", "json", "yml", "yaml",
                 "log", "xml", "html", "htm", "sql", "properties", "ini", "conf" -> true;
            default -> false;
        };
        if (!textLike) {
            throw new IllegalArgumentException("暂不支持 ." + (ext.isEmpty() ? "未知" : ext)
                    + " 格式，请上传 txt / md / csv / json 等文本文件；"
                    + "PDF、Word、Excel 请先导入知识库再在对话中检索");
        }
        String text = new String(bytes, StandardCharsets.UTF_8);
        // 去除 BOM，避免首个字符影响模型理解
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }
        return text.length() > MAX_CHARS ? text.substring(0, MAX_CHARS) + "\n…（附件过长，已截断）" : text;
    }
}

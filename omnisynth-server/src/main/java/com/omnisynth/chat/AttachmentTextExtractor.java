package com.omnisynth.chat;

import com.omnisynth.common.BizException;
import com.omnisynth.knowledge.KnowledgeDtos;
import com.omnisynth.knowledge.parse.DocumentParserRegistry;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 会话附件文本抽取。
 *
 * <p>对话场景的附件用于给模型提供上下文，不做格式保真：</p>
 * <ul>
 *   <li>文本类：txt / md / csv / json / yml / log / html 按 UTF-8 解码（非法字节以替换符兜底）；</li>
 *   <li>文档类：pdf / doc / docx / xlsx / pptx 复用知识库解析器抽取正文；</li>
 *   <li>旧版二进制（xls / ppt）明确提示另存为新格式。</li>
 * </ul>
 */
@Component
public class AttachmentTextExtractor {

    private static final int MAX_CHARS = 60_000;

    private final DocumentParserRegistry parserRegistry;

    public AttachmentTextExtractor(DocumentParserRegistry parserRegistry) {
        this.parserRegistry = parserRegistry;
    }

    /**
     * 抽取附件正文，超出上限截断。
     *
     * @throws IllegalArgumentException 格式不支持或正文为空
     */
    public String extract(String fileName, byte[] bytes) {
        String lower = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        String ext = lower.contains(".") ? lower.substring(lower.lastIndexOf('.') + 1) : "";
        boolean textLike = switch (ext) {
            case "txt", "md", "markdown", "csv", "tsv", "json", "yml", "yaml",
                 "log", "xml", "html", "htm", "sql", "properties", "ini", "conf" -> true;
            default -> false;
        };
        if (textLike) {
            String text = new String(bytes, StandardCharsets.UTF_8);
            // 去除 BOM，避免首个字符影响模型理解
            if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
                text = text.substring(1);
            }
            return truncate(text);
        }
        boolean officeLike = switch (ext) {
            case "pdf", "doc", "docx", "xlsx", "pptx" -> true;
            default -> false;
        };
        if (officeLike) {
            String text;
            try {
                KnowledgeDtos.ParsedContent parsed = parserRegistry.parse(fileName, ext, bytes);
                text = parsed == null ? "" : parsed.text();
            } catch (BizException e) {
                throw new IllegalArgumentException(e.getMessage());
            } catch (Exception e) {
                throw new IllegalArgumentException("附件解析失败：" + e.getMessage());
            }
            if (text == null || text.isBlank()) {
                throw new IllegalArgumentException("未从 ." + ext + " 文件中解析出文本，可能是扫描件或空文档，请上传带文本层的文件");
            }
            return truncate(text);
        }
        boolean legacyOffice = switch (ext) {
            case "xls", "ppt" -> true;
            default -> false;
        };
        if (legacyOffice) {
            throw new IllegalArgumentException("暂不支持旧版 ." + ext + " 格式，请另存为 ." + ext + "x 后重新上传");
        }
        throw new IllegalArgumentException("暂不支持 ." + (ext.isEmpty() ? "未知" : ext)
                + " 格式，请上传 txt / md / csv / json / pdf / doc / docx / xlsx / pptx 等文件");
    }

    private String truncate(String text) {
        return text.length() > MAX_CHARS ? text.substring(0, MAX_CHARS) + "\n…（附件过长，已截断）" : text;
    }
}

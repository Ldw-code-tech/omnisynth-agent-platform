package com.omnisynth.knowledge;

import com.omnisynth.common.BizException;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 文档文本抽取器。
 *
 * <p>支持三类输入：</p>
 * <ul>
 *   <li>纯文本 / Markdown / CSV：按 UTF-8 解码；</li>
 *   <li>DOCX：解压 OOXML，读取 {@code word/document.xml} 并提取段落文本；</li>
 *   <li>DOC：委托 {@code LegacyDocParser} 按 Word 97-2003 二进制格式解析；</li>
 *   <li>PDF：解析内容流中的文本绘制指令（Tj / TJ），对 Flate 压缩流先解压。</li>
 * </ul>
 *
 * <p>不引入额外依赖，适合内网离线部署；扫描版 PDF 需要 OCR，不在本抽取器范围内。</p>
 */
@Component
public class DocumentTextExtractor {

    private static final Pattern PDF_TEXT = Pattern.compile(
            "\\(((?:[^()\\\\]|\\\\.)*)\\)\\s*(?:Tj|')|\\[((?:[^\\[\\]]|\\\\.)*)\\]\\s*TJ");
    private static final Pattern PDF_STRING = Pattern.compile("\\(((?:[^()\\\\]|\\\\.)*)\\)");

    /** 根据文件名或类型抽取正文 */
    public String extract(String fileName, String fileType, byte[] content) {
        if (content == null || content.length == 0) {
            throw BizException.badRequest("文档内容不能为空");
        }
        String type = resolveType(fileName, fileType);
        String text = switch (type) {
            case "docx" -> extractDocx(content);
            case "pdf" -> extractPdf(content);
            case "doc" -> new com.omnisynth.knowledge.parse.LegacyDocParser()
                    .parse(fileName, "doc", content).text();
            default -> new String(content, StandardCharsets.UTF_8);
        };
        String cleaned = text == null ? "" : text.replace("\u0000", "").trim();
        if (cleaned.isBlank()) {
            throw new BizException(422, "未能从 " + type.toUpperCase(Locale.ROOT)
                    + " 文档中解析出文本，请确认文件不是扫描件或加密文档");
        }
        return cleaned;
    }

    private String resolveType(String fileName, String fileType) {
        String candidate = fileType == null || fileType.isBlank() ? fileName : fileType;
        if (candidate == null) {
            return "txt";
        }
        String lower = candidate.toLowerCase(Locale.ROOT);
        int dot = lower.lastIndexOf('.');
        if (dot >= 0) {
            lower = lower.substring(dot + 1);
        }
        if (lower.contains("wordprocessingml")) {
            return "docx";
        }
        if (lower.contains("pdf")) {
            return "pdf";
        }
        if (lower.equals("doc")) {
            return "doc";
        }
        if (lower.equals("docx") || lower.equals("xml")) {
            return lower.equals("xml") ? "txt" : "docx";
        }
        return lower;
    }

    /** DOCX：解压并提取 document.xml 的段落文本 */
    private String extractDocx(byte[] content) {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(content))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (!"word/document.xml".equals(entry.getName())) {
                    continue;
                }
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                zip.transferTo(buffer);
                String xml = buffer.toString(StandardCharsets.UTF_8);
                return xml.replaceAll("</w:p>", "\n")
                        .replaceAll("<w:tab[^>]*/>", "\t")
                        .replaceAll("<w:br[^>]*/>", "\n")
                        .replaceAll("<[^>]+>", "")
                        .replace("&amp;", "&")
                        .replace("&lt;", "<")
                        .replace("&gt;", ">")
                        .replace("&quot;", "\"")
                        .replace("&apos;", "'");
            }
            return "";
        } catch (Exception e) {
            throw BizException.badRequest("DOCX 解析失败：" + e.getMessage());
        }
    }

    /** PDF：逐段尝试解压内容流，提取 Tj / TJ 文本 */
    private String extractPdf(byte[] content) {
        String raw = new String(content, StandardCharsets.ISO_8859_1);
        StringBuilder text = new StringBuilder();
        int cursor = 0;
        while (true) {
            int stream = raw.indexOf("stream", cursor);
            if (stream < 0) {
                break;
            }
            int end = raw.indexOf("endstream", stream);
            if (end < 0) {
                break;
            }
            int start = stream + "stream".length();
            if (start < raw.length() && raw.charAt(start) == '\r') {
                start++;
            }
            if (start < raw.length() && raw.charAt(start) == '\n') {
                start++;
            }
            byte[] segment = java.util.Arrays.copyOfRange(content, start, Math.min(end, content.length));
            String decoded = decodePdfSegment(segment);
            appendPdfText(decoded, text);
            cursor = end + "endstream".length();
        }
        // 未压缩 PDF 直接扫描全文
        if (text.toString().isBlank()) {
            appendPdfText(raw, text);
        }
        return text.toString();
    }

    private String decodePdfSegment(byte[] segment) {
        try (InflaterInputStream inflater = new InflaterInputStream(new ByteArrayInputStream(segment))) {
            return new String(inflater.readAllBytes(), StandardCharsets.ISO_8859_1);
        } catch (Exception ignored) {
            return new String(segment, StandardCharsets.ISO_8859_1);
        }
    }

    private void appendPdfText(String content, StringBuilder text) {
        Matcher matcher = PDF_TEXT.matcher(content);
        while (matcher.find()) {
            String group = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
            if (group == null) {
                continue;
            }
            if (matcher.group(2) != null) {
                Matcher strings = PDF_STRING.matcher(group);
                while (strings.find()) {
                    text.append(unescapePdf(strings.group(1)));
                }
            } else {
                text.append(unescapePdf(group));
            }
            text.append('\n');
        }
    }

    private String unescapePdf(String value) {
        return value.replace("\\(", "(").replace("\\)", ")")
                .replace("\\\\", "\\").replace("\\n", "\n").replace("\\r", "");
    }
}

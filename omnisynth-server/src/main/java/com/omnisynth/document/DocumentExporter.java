package com.omnisynth.document;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 多格式文档导出统一入口。
 *
 * <p>支持格式：Markdown / 纯文本 / JSON / HTML（原样文本输出）与
 * Word（docx）、Excel（xlsx）、PPT（pptx）、PDF（二进制生成）。
 * 二进制格式由内容为 Markdown 的文本转换而来，供任务交付与文档生成工具复用。</p>
 */
public final class DocumentExporter {

    public static final String FMT_MD = "md";

    private static final Set<String> BINARY_FORMATS = Set.of("docx", "xlsx", "pptx", "pdf");

    private DocumentExporter() {
    }

    /** 规范化格式名（兼容常见别名，如 word→docx、excel→xlsx、ppt→pptx）；不支持返回空字符串 */
    public static String normalize(String raw) {
        if (raw == null) {
            return "";
        }
        String value = raw.strip().toLowerCase(Locale.ROOT);
        if (value.startsWith(".")) {
            value = value.substring(1);
        }
        return switch (value) {
            case "md", "markdown" -> "md";
            case "txt", "text", "plain" -> "txt";
            case "json" -> "json";
            case "html", "htm" -> "html";
            case "docx", "doc", "word" -> "docx";
            case "xlsx", "xls", "excel" -> "xlsx";
            case "pptx", "ppt", "powerpoint" -> "pptx";
            case "pdf" -> "pdf";
            default -> "";
        };
    }

    public static boolean binary(String format) {
        return BINARY_FORMATS.contains(normalize(format));
    }

    public static String extensionOf(String format) {
        return switch (normalize(format)) {
            case "md" -> ".md";
            case "txt" -> ".txt";
            case "json" -> ".json";
            case "html" -> ".html";
            case "docx" -> ".docx";
            case "xlsx" -> ".xlsx";
            case "pptx" -> ".pptx";
            case "pdf" -> ".pdf";
            default -> "";
        };
    }

    public static String mimeOf(String format) {
        return switch (normalize(format)) {
            case "md" -> "text/markdown";
            case "txt" -> "text/plain";
            case "json" -> "application/json";
            case "html" -> "text/html";
            case "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation";
            case "pdf" -> "application/pdf";
            default -> "application/octet-stream";
        };
    }

    public static String label(String format) {
        return switch (normalize(format)) {
            case "md" -> "Markdown";
            case "txt" -> "纯文本";
            case "json" -> "JSON";
            case "html" -> "HTML";
            case "docx" -> "Word 文档";
            case "xlsx" -> "Excel 表格";
            case "pptx" -> "PPT 演示文稿";
            case "pdf" -> "PDF 文档";
            default -> "文本";
        };
    }

    /**
     * 按目标格式导出文档内容。
     *
     * @param content 文档正文（Markdown 或纯文本）
     * @param format  目标格式（需先经 {@link #normalize(String)} 规范化，默认 md）
     */
    public static byte[] export(String content, String format) {
        String text = content == null ? "" : content;
        String normalized = normalize(format);
        if (normalized.isEmpty()) {
            normalized = FMT_MD;
        }
        String title = titleOf(text);
        return switch (normalized) {
            case "docx" -> DocxExporter.export(text, title);
            case "xlsx" -> XlsxExporter.export(text, title);
            case "pptx" -> PptxExporter.export(text, title);
            case "pdf" -> PdfExporter.export(text, title);
            default -> text.getBytes(StandardCharsets.UTF_8);
        };
    }

    /** 从正文首个标题（或首行）提取文档标题 */
    private static String titleOf(String markdown) {
        for (String line : markdown.split("\n")) {
            String trimmed = line.strip();
            if (trimmed.startsWith("#")) {
                String heading = MarkdownBlocks.stripInline(trimmed.replaceFirst("^#+\\s*", ""));
                if (!heading.isBlank()) {
                    return heading.length() > 40 ? heading.substring(0, 40) : heading;
                }
            }
        }
        for (String line : markdown.split("\n")) {
            String trimmed = MarkdownBlocks.stripInline(line.strip());
            if (!trimmed.isBlank()) {
                return trimmed.length() > 40 ? trimmed.substring(0, 40) : trimmed;
            }
        }
        return "文档";
    }

    /** 新建任务时可选的产物格式（前端下拉与后端校验共用口径） */
    public static List<String> supportedFormats() {
        return List.of("md", "txt", "json", "html", "docx", "xlsx", "pptx", "pdf");
    }
}

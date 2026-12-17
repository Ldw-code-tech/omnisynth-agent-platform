package com.omnisynth.knowledge.parse;

import com.omnisynth.common.BizException;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.knowledge.KnowledgeDtos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.InflaterInputStream;

/**
 * PDF 解析器（T-M17-04）。
 *
 * <p>优先使用 PDFBox 的 {@code PDFTextStripper} 抽取文本（支持 CID 字体中文、ToUnicode 映射与多页）；</p>
 * <p>PDFBox 无法打开时回退到内容流正则兜底：</p>
 * <ol>
 *   <li>按 {@code stream ... endstream} 切片，Flate 压缩流先解压；</li>
 *   <li>提取 {@code Tj} / {@code TJ} 指令里的字符串字面量；</li>
 *   <li>按页对象（{@code /Type /Page}）切分页码区间，无法识别时按块等分。</li>
 * </ol>
 *
 * <p>解析不出文本（扫描件 / 加密件）时返回空正文，由上层决定是否走 OCR 降级，
 * 不在本类里直接抛错，保证 OCR 链路有机会接管。</p>
 */
@Component
public class PdfParser implements DocumentParser {

    private static final Logger log = LoggerFactory.getLogger(PdfParser.class);

    /** 文本绘制指令：字符串 (xxx) Tj / ' 或数组 [(xxx) ...] TJ */
    private static final Pattern TEXT_OP = Pattern.compile(
            "\\(((?:[^()\\\\]|\\\\.)*)\\)\\s*(?:Tj|')|\\[((?:[^\\[\\]]|\\\\.)*)\\]\\s*TJ");
    private static final Pattern INNER_STRING = Pattern.compile("\\(((?:[^()\\\\]|\\\\.)*)\\)");
    /** 页面对象标记，用于估算页数 */
    private static final Pattern PAGE_MARK = Pattern.compile("/Type\\s*/Page[^s]");

    private final OmniProperties properties;

    public PdfParser(OmniProperties properties) {
        this.properties = properties;
    }

    @Override
    public String code() {
        return "pdf";
    }

    @Override
    public boolean supports(String fileType) {
        return "pdf".equals(fileType);
    }

    @Override
    public KnowledgeDtos.ParsedContent parse(String fileName, String fileType, byte[] content) {
        if (content == null || content.length == 0) {
            throw BizException.badRequest("PDF 文件内容为空");
        }
        // 优先用 PDFBox 解析：能正确处理 CID 字体（中文常见）、ToUnicode 映射与多页排版
        try (org.apache.pdfbox.pdmodel.PDDocument doc =
                     org.apache.pdfbox.pdmodel.PDDocument.load(content)) {
            org.apache.pdfbox.text.PDFTextStripper stripper = new org.apache.pdfbox.text.PDFTextStripper();
            String body = stripper.getText(doc).replace("\u0000", "").trim();
            int pages = Math.max(1, doc.getNumberOfPages());
            List<String> warnings = new ArrayList<>();
            if (body.isBlank()) {
                warnings.add("PDF 未解析出文本，可能是扫描件或加密文档");
            }
            List<KnowledgeDtos.PageSpan> spans = LinePageSpans.of(body, pages);
            return new KnowledgeDtos.ParsedContent(body, pages, spans, List.of(), warnings, stripSuffix(fileName));
        } catch (Exception e) {
            log.warn("PDFBox 解析 {} 失败，回退到内容流正则抽取：{}", fileName, e.getMessage());
        }
        return legacyParse(fileName, content);
    }

    /** 旧版兜底：内容流正则抽取（PDFBox 无法打开时使用） */
    private KnowledgeDtos.ParsedContent legacyParse(String fileName, byte[] content) {
        String raw = new String(content, StandardCharsets.ISO_8859_1);
        StringBuilder text = new StringBuilder();
        int cursor = 0;
        // 逐段解压并抽取文本，单段失败不影响后续段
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
            appendText(decodeSegment(segment), text);
            cursor = end + "endstream".length();
        }
        // 未压缩或结构非常规的 PDF：直接扫描全文兜底
        if (text.toString().isBlank()) {
            appendText(raw, text);
        }

        List<String> warnings = new ArrayList<>();
        String body = text.toString().replace("\u0000", "").trim();
        int pages = Math.max(1, countPages(raw, body));
        if (body.isBlank()) {
            warnings.add("PDF 未解析出文本，可能是扫描件或加密文档");
        }
        List<KnowledgeDtos.PageSpan> spans = LinePageSpans.of(body, pages);
        return new KnowledgeDtos.ParsedContent(body, pages, spans, List.of(), warnings, stripSuffix(fileName));
    }

    /** Flate 解压；失败时按原字节读取（部分 PDF 内容流未压缩） */
    private String decodeSegment(byte[] segment) {
        try (InflaterInputStream inflater = new InflaterInputStream(new ByteArrayInputStream(segment))) {
            return new String(inflater.readAllBytes(), StandardCharsets.ISO_8859_1);
        } catch (Exception ignored) {
            return new String(segment, StandardCharsets.ISO_8859_1);
        }
    }

    /** 提取 Tj / TJ 指令文本 */
    private void appendText(String content, StringBuilder text) {
        Matcher matcher = TEXT_OP.matcher(content);
        while (matcher.find()) {
            String arrayGroup = matcher.group(2);
            if (arrayGroup != null) {
                Matcher inner = INNER_STRING.matcher(arrayGroup);
                while (inner.find()) {
                    text.append(unescape(inner.group(1)));
                }
            } else if (matcher.group(1) != null) {
                text.append(unescape(matcher.group(1)));
            }
            text.append('\n');
        }
    }

    /** PDF 字符串转义还原 */
    private String unescape(String value) {
        return value.replace("\\(", "(").replace("\\)", ")")
                .replace("\\\\", "\\").replace("\\n", "\n").replace("\\r", "")
                .replace("\\t", "\t");
    }

    /** 页数：优先按 /Type /Page 计数，识别不到时按字符量估算 */
    private int countPages(String raw, String body) {
        Matcher matcher = PAGE_MARK.matcher(raw);
        int count = 0;
        while (matcher.find()) {
            count++;
        }
        if (count > 0) {
            return count;
        }
        int per = Math.max(500, properties.getKnowledge().getChunkSize() * 3);
        return Math.max(1, (body.length() + per - 1) / per);
    }

    private String stripSuffix(String fileName) {
        if (fileName == null) {
            return null;
        }
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }
}

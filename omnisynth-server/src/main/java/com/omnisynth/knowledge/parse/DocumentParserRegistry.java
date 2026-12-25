package com.omnisynth.knowledge.parse;

import com.omnisynth.common.BizException;
import com.omnisynth.knowledge.KnowledgeDtos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 解析器注册与调度（T-M17-03）。
 *
 * <p>职责：把「文件名 / 字节流」路由到合适的 {@link DocumentParser}，
 * 并在解析结果为空时尝试 OCR 兜底。新增格式只需实现解析器接口注册为组件，
 * 本类无需改动。</p>
 */
@Component
public class DocumentParserRegistry {

    private static final Logger log = LoggerFactory.getLogger(DocumentParserRegistry.class);

    private final List<DocumentParser> parsers;
    private final OcrFallback ocrFallback;

    public DocumentParserRegistry(List<DocumentParser> parsers, OcrFallback ocrFallback) {
        this.parsers = parsers;
        this.ocrFallback = ocrFallback;
    }

    /**
     * 归一化文件类型：取扩展名并转小写，未知类型按 txt 处理（文本编辑器存的文件常见无后缀）。
     */
    public String fileTypeOf(String fileName, String declared) {
        if (declared != null && !declared.isBlank()) {
            return declared.toLowerCase(Locale.ROOT).replace(".", "").trim();
        }
        if (fileName == null) {
            return "txt";
        }
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return "txt";
        }
        return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /** 是否支持该类型（前端上传前预校验时使用） */
    public boolean supports(String fileType) {
        String type = fileTypeOf(null, fileType);
        return parsers.stream().anyMatch(p -> p.supports(type));
    }

    /** 已支持的类型清单，供前端 accept 属性与帮助文案使用 */
    public List<String> supportedTypes() {
        List<String> types = new ArrayList<>(List.of(
                "pdf", "doc", "docx", "xlsx", "pptx", "html", "htm"));
        // 图片类型（T-KB-13）：整张图片入库，正文由图片描述与 OCR 文本构成
        types.addAll(List.of("png", "jpg", "jpeg", "gif", "bmp", "webp"));
        types.addAll(List.of("txt", "md", "markdown", "csv", "tsv", "json", "yml", "yaml",
                "log", "xml", "sql", "properties", "ini", "conf"));
        return types;
    }

    /**
     * 解析文档。
     *
     * @param fileName 原始文件名
     * @param fileType 声明类型，可为空（自动按扩展名推断）
     * @param content  原始字节
     */
    public KnowledgeDtos.ParsedContent parse(String fileName, String fileType, byte[] content) {
        String type = fileTypeOf(fileName, fileType);
        DocumentParser parser = parsers.stream()
                .filter(p -> p.supports(type))
                .findFirst()
                .orElseThrow(() -> BizException.badRequest(
                        "暂不支持该文件类型：." + type
                                + "（支持 PDF / DOC / DOCX / XLSX / PPTX / HTML / PNG / JPG / 文本）"));
        KnowledgeDtos.ParsedContent parsed = parser.parse(fileName, type, content);

        // 无文本层（扫描件 / 图片型 PDF）→ OCR 兜底
        if (parsed.text() == null || parsed.text().isBlank()) {
            String ocrText = ocrFallback.recognize(content);
            if (ocrText != null && !ocrText.isBlank()) {
                log.info("文档 {} 走 OCR 兜底，识别 {} 字", fileName, ocrText.length());
                List<String> warnings = new ArrayList<>(parsed.warnings());
                warnings.add("正文由 OCR 识别，可能存在错字，建议人工校对");
                int pages = Math.max(1, parsed.pages());
                return new KnowledgeDtos.ParsedContent(ocrText, pages,
                        parsed.pageSpans(), parsed.tables(), warnings, parsed.title());
            }
            List<String> warnings = new ArrayList<>(parsed.warnings());
            warnings.add(ocrFallback.available()
                    ? "OCR 未识别出文本，建议人工补录正文"
                    : "未配置 OCR 服务，扫描件无法解析，请上传带文本层的文件或联系管理员开启 OCR");
            return new KnowledgeDtos.ParsedContent(parsed.text(), parsed.pages(),
                    parsed.pageSpans(), parsed.tables(), warnings, parsed.title());
        }
        return parsed;
    }
}

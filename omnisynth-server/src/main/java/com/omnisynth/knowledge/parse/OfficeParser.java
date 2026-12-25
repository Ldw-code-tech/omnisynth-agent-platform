package com.omnisynth.knowledge.parse;

import com.omnisynth.common.BizException;
import com.omnisynth.knowledge.KnowledgeDtos;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Office 文档解析器（T-M17-05）：DOCX / XLSX / PPTX。
 *
 * <p>三种格式都是 OOXML（zip + XML），本类统一解压并按格式读取对应部件：</p>
 * <ul>
 *   <li>DOCX：{@code word/document.xml}，段落转行，表格单元格用制表符拼接；</li>
 *   <li>XLSX：{@code xl/sharedStrings.xml}（共享字符串）+ 各 {@code xl/worksheets/sheet*.xml}，
 *       逐行输出「单元格 | 单元格」，保留表格结构便于 table 切分策略识别；</li>
 *   <li>PPTX：{@code ppt/slides/slide*.xml}，每张幻灯片一页，页码即幻灯片序号。</li>
 * </ul>
 *
 * <p>不引入 Apache POI，保证内网离线可部署；旧版 .doc 由 {@link LegacyDocParser} 解析，
 * 旧版 .xls / .ppt 二进制格式给出明确的「另存为新格式」提示，不静默失败。</p>
 */
@Component
public class OfficeParser implements DocumentParser {

    /** XML 表格行 / 单元格 / 段落标记 */
    private static final Pattern W_PARA = Pattern.compile("</w:p>");
    private static final Pattern W_ROW_END = Pattern.compile("</w:tr>");
    private static final Pattern W_CELL_END = Pattern.compile("</w:tc>");
    /** OOXML 共享字符串条目 */
    private static final Pattern SI = Pattern.compile("<si>(.*?)</si>", Pattern.DOTALL);
    /** 工作表行与单元格 */
    private static final Pattern ROW = Pattern.compile("<row[^>]*>(.*?)</row>", Pattern.DOTALL);
    private static final Pattern CELL = Pattern.compile("<c([^>]*)>(.*?)</c>", Pattern.DOTALL);
    private static final Pattern V = Pattern.compile("<v>(.*?)</v>", Pattern.DOTALL);
    private static final Pattern IS = Pattern.compile("<is>(.*?)</is>", Pattern.DOTALL);
    /** 幻灯片序号 */
    private static final Pattern SLIDE_NO = Pattern.compile("ppt/slides/slide(\\d+)\\.xml");

    @Override
    public String code() {
        return "office";
    }

    @Override
    public boolean supports(String fileType) {
        return "docx".equals(fileType) || "xlsx".equals(fileType) || "pptx".equals(fileType);
    }

    @Override
    public KnowledgeDtos.ParsedContent parse(String fileName, String fileType, byte[] content) {
        if (content == null || content.length == 0) {
            throw BizException.badRequest("文档内容不能为空");
        }
        // 旧版二进制格式无 OOXML 结构，直接给出可操作提示
        if ("doc".equals(fileType) || "xls".equals(fileType) || "ppt".equals(fileType)) {
            throw BizException.badRequest("暂不支持旧版 ." + fileType + " 格式，请另存为 ." + fileType + "x 后上传");
        }
        Map<String, byte[]> entries = unzip(content);
        return switch (fileType) {
            case "docx" -> parseDocx(entries, fileName);
            case "xlsx" -> parseXlsx(entries, fileName);
            case "pptx" -> parsePptx(entries, fileName);
            default -> throw BizException.badRequest("不支持的 Office 类型：" + fileType);
        };
    }

    /** 解压：只保留 xml 部件，避免把 media 等大文件读进内存 */
    private Map<String, byte[]> unzip(byte[] content) {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(content))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                if (!name.endsWith(".xml") && !name.endsWith(".rels")) {
                    continue;
                }
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                zip.transferTo(buffer);
                entries.put(name, buffer.toByteArray());
            }
        } catch (Exception e) {
            throw BizException.badRequest("Office 文档解压失败：" + e.getMessage());
        }
        if (entries.isEmpty()) {
            throw new BizException(422, "文档结构异常，未找到可解析的 XML 部件");
        }
        return entries;
    }

    /* ============================================================
     * DOCX
     * ============================================================ */

    private KnowledgeDtos.ParsedContent parseDocx(Map<String, byte[]> entries, String fileName) {
        byte[] document = entries.get("word/document.xml");
        if (document == null) {
            throw new BizException(422, "DOCX 缺少 word/document.xml，文件可能已损坏");
        }
        String xml = new String(document, StandardCharsets.UTF_8);
        // 段落结束换行，单元格结束用制表符，行结束再换行，保留表格的可读结构
        String withBreaks = W_PARA.matcher(xml).replaceAll("\n");
        withBreaks = W_CELL_END.matcher(withBreaks).replaceAll("\t");
        withBreaks = W_ROW_END.matcher(withBreaks).replaceAll("\n");
        String text = stripTags(withBreaks);
        List<String> tables = extractDocxTables(xml);

        List<String> warnings = new ArrayList<>();
        if (text.isBlank()) {
            warnings.add("DOCX 未解析出文本，文档可能只包含图片");
        }
        int pages = Math.max(1, (text.length() + 2499) / 2500);
        return new KnowledgeDtos.ParsedContent(text, pages, LinePageSpans.of(text, pages),
                tables, warnings, stripSuffix(fileName));
    }

    /** 表格抽取：连续的 w:tr 组合成一个表格文本块 */
    private List<String> extractDocxTables(String xml) {
        List<String> tables = new ArrayList<>();
        Matcher rows = Pattern.compile("<w:tbl>(.*?)</w:tbl>", Pattern.DOTALL).matcher(xml);
        while (rows.find() && tables.size() < 20) {
            String table = stripTags(W_CELL_END.matcher(rows.group(1)).replaceAll(" | ")
                    .replaceAll("</w:tr>", "\n"));
            if (!table.isBlank()) {
                tables.add(table.trim());
            }
        }
        return tables;
    }

    /* ============================================================
     * XLSX
     * ============================================================ */

    private KnowledgeDtos.ParsedContent parseXlsx(Map<String, byte[]> entries, String fileName) {
        List<String> shared = sharedStrings(entries);
        List<String> sheetNames = entries.keySet().stream()
                .filter(name -> name.startsWith("xl/worksheets/sheet") && name.endsWith(".xml"))
                .sorted()
                .toList();
        StringBuilder text = new StringBuilder();
        List<String> tables = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        int sheetIndex = 0;
        for (String sheetName : sheetNames) {
            sheetIndex++;
            String xml = new String(entries.get(sheetName), StandardCharsets.UTF_8);
            StringBuilder sheetText = new StringBuilder();
            Matcher rows = ROW.matcher(xml);
            int rowCount = 0;
            while (rows.find()) {
                List<String> cells = new ArrayList<>();
                Matcher cellMatcher = CELL.matcher(rows.group(1));
                while (cellMatcher.find()) {
                    cells.add(cellValue(cellMatcher.group(1), cellMatcher.group(2), shared));
                }
                if (cells.stream().allMatch(String::isBlank)) {
                    continue;
                }
                sheetText.append(String.join(" | ", cells)).append('\n');
                rowCount++;
                // 单表超过 2000 行时截断，避免超大台账撑爆切片表
                if (rowCount >= 2000) {
                    warnings.add("工作表 " + sheetName + " 超过 2000 行，已截断");
                    break;
                }
            }
            if (sheetText.length() > 0) {
                text.append("### 工作表 ").append(sheetIndex).append('\n')
                        .append(sheetText).append('\n');
                tables.add(sheetText.toString().trim());
            }
        }
        if (text.toString().isBlank()) {
            warnings.add("工作簿未解析出数据，可能全部为空表");
        }
        String body = text.toString().trim();
        // Excel 以工作表为页：页码即工作表序号
        int pages = Math.max(1, tables.size());
        return new KnowledgeDtos.ParsedContent(body, pages, LinePageSpans.of(body, pages),
                tables.subList(0, Math.min(tables.size(), 20)), warnings, stripSuffix(fileName));
    }

    /** 共享字符串表：xlsx 的文本单元格只存索引，需回查该表 */
    private List<String> sharedStrings(Map<String, byte[]> entries) {
        byte[] raw = entries.get("xl/sharedStrings.xml");
        if (raw == null) {
            return List.of();
        }
        String xml = new String(raw, StandardCharsets.UTF_8);
        List<String> values = new ArrayList<>();
        Matcher si = SI.matcher(xml);
        while (si.find()) {
            values.add(stripTags(si.group(1)));
        }
        return values;
    }

    /** 单元格取值：t="s" 为共享字符串索引，t="inlineStr" 为内联文本，其余为数值 */
    private String cellValue(String attrs, String body, List<String> shared) {
        String inner = null;
        Matcher v = V.matcher(body);
        if (v.find()) {
            inner = v.group(1);
        } else {
            Matcher inline = IS.matcher(body);
            if (inline.find()) {
                return stripTags(inline.group(1));
            }
        }
        if (inner == null) {
            return "";
        }
        String value = unescapeXml(inner).trim();
        if (attrs != null && attrs.contains("t=\"s\"")) {
            try {
                int index = Integer.parseInt(value);
                if (index >= 0 && index < shared.size()) {
                    return shared.get(index);
                }
            } catch (NumberFormatException ignored) {
                // 索引异常时回落原始值，保证不丢数据
            }
        }
        return value;
    }

    /* ============================================================
     * PPTX
     * ============================================================ */

    private KnowledgeDtos.ParsedContent parsePptx(Map<String, byte[]> entries, String fileName) {
        // 按幻灯片序号排序，保证正文顺序与放映顺序一致
        List<Map.Entry<String, byte[]>> slides = entries.entrySet().stream()
                .filter(e -> SLIDE_NO.matcher(e.getKey()).matches())
                .sorted((a, b) -> Integer.compare(slideNo(a.getKey()), slideNo(b.getKey())))
                .toList();
        StringBuilder text = new StringBuilder();
        List<String> warnings = new ArrayList<>();
        if (slides.isEmpty()) {
            warnings.add("未找到幻灯片，文件可能已损坏");
        }
        int page = 0;
        List<KnowledgeDtos.PageSpan> spans = new ArrayList<>();
        for (Map.Entry<String, byte[]> slide : slides) {
            page++;
            String xml = new String(slide.getValue(), StandardCharsets.UTF_8);
            // a:p 为段落，段落之间换行，保持要点层级
            String content = stripTags(xml.replaceAll("</a:p>", "\n"));
            if (content.isBlank()) {
                continue;
            }
            int start = text.length();
            text.append("【第 ").append(page).append(" 页】\n").append(content.trim()).append("\n\n");
            spans.add(new KnowledgeDtos.PageSpan(page, start, text.length()));
        }
        String body = text.toString().trim();
        return new KnowledgeDtos.ParsedContent(body, Math.max(1, page), spans,
                List.of(), warnings, stripSuffix(fileName));
    }

    private int slideNo(String name) {
        Matcher matcher = SLIDE_NO.matcher(name);
        return matcher.matches() ? Integer.parseInt(matcher.group(1)) : 0;
    }

    /* ============================================================
     * XML 工具
     * ============================================================ */

    /** 去标签并还原常见实体，同时保留已插入的换行 / 制表符 */
    private String stripTags(String xml) {
        String text = xml.replaceAll("<w:tab[^>]*/>", "\t")
                .replaceAll("<w:br[^>]*/>", "\n")
                .replaceAll("<[^>]+>", "");
        return unescapeXml(text).replaceAll("[ \\t]+\\n", "\n")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
    }

    private String unescapeXml(String value) {
        return value.replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&apos;", "'")
                .replace("&amp;", "&");
    }

    private String stripSuffix(String fileName) {
        if (fileName == null) {
            return null;
        }
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }
}

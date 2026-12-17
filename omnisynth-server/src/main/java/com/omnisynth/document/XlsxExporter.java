package com.omnisynth.document;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Excel（.xlsx）导出：直接拼装最小可用的 OOXML 包（zip + XML），不引入 Apache POI。
 * Markdown 表格按行列落到单元格；标题、段落、列表按单列逐行写入，便于直接查看与二次加工。
 */
final class XlsxExporter {

    private static final int MAX_CELL_CHARS = 32_000;

    private XlsxExporter() {
    }

    static byte[] export(String markdown, String title) {
        List<List<String>> rows = new ArrayList<>();
        for (MarkdownBlocks.Block block : MarkdownBlocks.parse(markdown)) {
            if (block.kind() == MarkdownBlocks.Kind.TABLE) {
                rows.addAll(block.rows());
                rows.add(List.of());
                continue;
            }
            String text = block.kind() == MarkdownBlocks.Kind.BULLET ? "• " + block.text() : block.text();
            rows.add(List.of(text));
        }
        if (rows.isEmpty()) {
            rows.add(List.of("（无正文内容）"));
        }
        StringBuilder sheet = new StringBuilder();
        int maxCols = 1;
        for (int r = 0; r < rows.size(); r++) {
            List<String> row = rows.get(r);
            maxCols = Math.max(maxCols, row.size());
            if (row.isEmpty()) {
                continue;
            }
            sheet.append("<row r=\"").append(r + 1).append("\">");
            for (int c = 0; c < row.size(); c++) {
                String value = row.get(c);
                if (value == null || value.isEmpty()) {
                    continue;
                }
                if (value.length() > MAX_CELL_CHARS) {
                    value = value.substring(0, MAX_CELL_CHARS);
                }
                sheet.append("<c r=\"").append(colName(c)).append(r + 1).append("\" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
                        .append(MarkdownBlocks.escapeXml(value)).append("</t></is></c>");
            }
            sheet.append("</row>");
        }
        String lastCell = colName(maxCols - 1) + rows.size();
        String sheetXml = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                <dimension ref="A1:%s"/>
                <sheetViews><sheetView workbookViewId="0"/></sheetViews>
                <sheetFormatPr defaultRowHeight="16"/>
                <cols><col min="1" max="%d" width="32" customWidth="1"/></cols>
                <sheetData>%s</sheetData>
                </worksheet>
                """.formatted(lastCell, maxCols, sheet);

        Map<String, String> parts = new LinkedHashMap<>();
        parts.put("[Content_Types].xml", """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                <Default Extension="xml" ContentType="application/xml"/>
                <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
                <Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/>
                <Override PartName="/docProps/app.xml" ContentType="application/vnd.openxmlformats-officedocument.extended-properties+xml"/>
                </Types>
                """);
        parts.put("_rels/.rels", """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
                <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/>
                <Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties" Target="docProps/app.xml"/>
                </Relationships>
                """);
        parts.put("xl/workbook.xml", """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                <sheets><sheet name="Sheet1" sheetId="1" r:id="rId1"/></sheets>
                </workbook>
                """);
        parts.put("xl/_rels/workbook.xml.rels", """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
                <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
                </Relationships>
                """);
        parts.put("xl/worksheets/sheet1.xml", sheetXml);
        parts.put("xl/styles.xml", """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                <fonts count="1"><font><sz val="11"/><name val="Calibri"/></font></fonts>
                <fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills>
                <borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>
                <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
                <cellXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/></cellXfs>
                </styleSheet>
                """);
        parts.put("docProps/core.xml", OoxmlSupport.coreXml(title));
        parts.put("docProps/app.xml", OoxmlSupport.appXml());
        return OoxmlSupport.zip(parts);
    }

    private static String colName(int index) {
        StringBuilder sb = new StringBuilder();
        int n = index;
        do {
            sb.insert(0, (char) ('A' + n % 26));
            n = n / 26 - 1;
        } while (n >= 0);
        return sb.toString();
    }
}

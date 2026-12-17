package com.omnisynth.document;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Word（.docx）导出：直接拼装最小可用的 OOXML 包（zip + XML），
 * 不引入 Apache POI，保持内网离线可部署。支持标题层级、正文、列表与表格。
 */
final class DocxExporter {

    private DocxExporter() {
    }

    static byte[] export(String markdown, String title) {
        List<MarkdownBlocks.Block> blocks = MarkdownBlocks.parse(markdown);
        StringBuilder body = new StringBuilder();
        if (blocks.isEmpty()) {
            body.append(paragraph("（无正文内容）", null, 0));
        }
        for (MarkdownBlocks.Block block : blocks) {
            switch (block.kind()) {
                case HEADING -> body.append(paragraph(block.text(), "Heading" + Math.min(block.level(), 3), 0));
                case PARAGRAPH -> body.append(paragraph(block.text(), null, 0));
                case BULLET -> body.append(paragraph("• " + block.text(), null, 360));
                case ORDERED -> body.append(paragraph(block.text(), null, 360));
                case CODE -> body.append(paragraph(block.text(), "Code", 0));
                case TABLE -> body.append(table(block.rows()));
            }
        }
        String document = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                <w:body>%s<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440" w:header="708" w:footer="708" w:gutter="0"/></w:sectPr></w:body>
                </w:document>
                """.formatted(body);
        String styles = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                <w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri" w:eastAsia="Microsoft YaHei"/><w:sz w:val="22"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr><w:spacing w:after="120" w:line="360" w:lineRule="auto"/></w:pPr></w:pPrDefault></w:docDefaults>
                <w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/></w:style>
                <w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/><w:basedOn w:val="Normal"/><w:pPr><w:spacing w:before="240" w:after="120"/><w:outlineLvl w:val="0"/></w:pPr><w:rPr><w:b/><w:sz w:val="40"/></w:rPr></w:style>
                <w:style w:type="paragraph" w:styleId="Heading2"><w:name w:val="heading 2"/><w:basedOn w:val="Normal"/><w:pPr><w:spacing w:before="200" w:after="100"/><w:outlineLvl w:val="1"/></w:pPr><w:rPr><w:b/><w:sz w:val="32"/></w:rPr></w:style>
                <w:style w:type="paragraph" w:styleId="Heading3"><w:name w:val="heading 3"/><w:basedOn w:val="Normal"/><w:pPr><w:spacing w:before="160" w:after="80"/><w:outlineLvl w:val="2"/></w:pPr><w:rPr><w:b/><w:sz w:val="28"/></w:rPr></w:style>
                <w:style w:type="paragraph" w:styleId="Code"><w:name w:val="Code"/><w:basedOn w:val="Normal"/><w:pPr><w:shd w:val="clear" w:color="auto" w:fill="F2F3F5"/></w:pPr><w:rPr><w:rFonts w:ascii="Consolas" w:hAnsi="Consolas"/><w:sz w:val="18"/></w:rPr></w:style>
                </w:styles>
                """;
        Map<String, String> parts = new LinkedHashMap<>();
        parts.put("[Content_Types].xml", """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                <Default Extension="xml" ContentType="application/xml"/>
                <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
                <Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>
                <Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/>
                <Override PartName="/docProps/app.xml" ContentType="application/vnd.openxmlformats-officedocument.extended-properties+xml"/>
                </Types>
                """);
        parts.put("_rels/.rels", """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
                <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/>
                <Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties" Target="docProps/app.xml"/>
                </Relationships>
                """);
        parts.put("word/document.xml", document);
        parts.put("word/styles.xml", styles);
        parts.put("word/_rels/document.xml.rels", """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
                </Relationships>
                """);
        parts.put("docProps/core.xml", OoxmlSupport.coreXml(title));
        parts.put("docProps/app.xml", OoxmlSupport.appXml());
        return zip(parts);
    }

    private static String paragraph(String text, String style, int leftIndent) {
        StringBuilder p = new StringBuilder("<w:p><w:pPr>");
        if (style != null) {
            p.append("<w:pStyle w:val=\"").append(style).append("\"/>");
        }
        if (leftIndent > 0) {
            p.append("<w:ind w:left=\"").append(leftIndent).append("\"/>");
        }
        p.append("</w:pPr><w:r><w:t xml:space=\"preserve\">")
                .append(MarkdownBlocks.escapeXml(text))
                .append("</w:t></w:r></w:p>");
        return p.toString();
    }

    private static String table(List<List<String>> rows) {
        int cols = rows.stream().mapToInt(List::size).max().orElse(1);
        int colWidth = Math.max(1200, 9000 / Math.max(cols, 1));
        StringBuilder sb = new StringBuilder();
        sb.append("<w:tbl><w:tblPr><w:tblW w:w=\"0\" w:type=\"auto\"/><w:tblBorders>");
        for (String side : List.of("top", "left", "bottom", "right", "insideH", "insideV")) {
            sb.append("<w:").append(side).append(" w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"BFBFBF\"/>");
        }
        sb.append("</w:tblBorders></w:tblPr><w:tblGrid>");
        for (int c = 0; c < cols; c++) {
            sb.append("<w:gridCol w:w=\"").append(colWidth).append("\"/>");
        }
        sb.append("</w:tblGrid>");
        for (List<String> row : rows) {
            sb.append("<w:tr>");
            for (int c = 0; c < cols; c++) {
                String cell = c < row.size() ? row.get(c) : "";
                sb.append("<w:tc><w:tcPr><w:tcW w:w=\"").append(colWidth).append("\" w:type=\"dxa\"/></w:tcPr>")
                        .append(paragraph(cell, null, 0)).append("</w:tc>");
            }
            sb.append("</w:tr>");
        }
        sb.append("</w:tbl>").append(paragraph("", null, 0));
        return sb.toString();
    }

    private static byte[] zip(Map<String, String> parts) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream();
             ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            for (Map.Entry<String, String> entry : parts.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            zip.finish();
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("生成 Word 文档失败：" + e.getMessage(), e);
        }
    }
}

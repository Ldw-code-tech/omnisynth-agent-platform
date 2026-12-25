package com.omnisynth.knowledge.parse;

import com.omnisynth.knowledge.KnowledgeDtos;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 旧版 .doc 解析回归：真实 Word 97-2003 二进制样本 + RTF / DOCX 改名兜底。
 */
class LegacyDocParserTest {

    private final LegacyDocParser parser = new LegacyDocParser();

    @Test
    void word97BinaryIsParsed() throws Exception {
        byte[] content;
        try (InputStream in = getClass().getResourceAsStream("/samples/sample-legacy.doc")) {
            assertNotNull(in, "缺少样本 /samples/sample-legacy.doc");
            content = in.readAllBytes();
        }
        KnowledgeDtos.ParsedContent parsed = parser.parse("D002-技术开发（委托）.doc", "doc", content);
        assertTrue(parsed.text().contains("技术开发（委托）合同"), "应解析出标题段落");
        assertTrue(parsed.text().contains("付款方式"), "应解析出正文段落");
        assertTrue(parsed.text().contains("需求规格说明书"), "应解析出表格单元格文本");
        assertFalse(parsed.tables().isEmpty(), "连续制表符行应归并为表格块");
        assertTrue(parsed.title().contains("技术开发（委托）"));
    }

    @Test
    void rtfDisguisedAsDocIsParsed() {
        String rtf = "{\\rtf1\\ansi\\ansicpg936{\\fonttbl{\\f0 SimSun;}}\\f0 "
                + "\\u21512?\\u21516?\\par \\u36829?\\u32422?}";
        KnowledgeDtos.ParsedContent parsed = parser.parse("rtf.doc", "doc",
                rtf.getBytes(StandardCharsets.ISO_8859_1));
        assertTrue(parsed.text().contains("合同") && parsed.text().contains("违约"), "\\uN 十六进制转义应还原为中文");
        assertTrue(parsed.warnings().stream().anyMatch(w -> w.contains("RTF")));
    }

    @Test
    void gbkHexEscapeInRtfIsParsed() {
        byte[] gbk = "付款".getBytes(Charset.forName("GBK"));
        StringBuilder escaped = new StringBuilder();
        for (byte b : gbk) {
            escaped.append("\\'").append(String.format("%02x", b & 0xFF));
        }
        String rtf = "{\\rtf1\\ansicpg936 " + escaped + "}";
        KnowledgeDtos.ParsedContent parsed = parser.parse("gbk.doc", "doc",
                rtf.getBytes(StandardCharsets.ISO_8859_1));
        assertTrue(parsed.text().contains("付款"), "GBK 十六进制转义应还原为中文");
    }

    @Test
    void renamedDocxIsParsed() throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(buffer)) {
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            String xml = "<w:document><w:body><w:p><w:r><w:t>第一段：保密义务</w:t></w:r></w:p>"
                    + "<w:p><w:r><w:t>第二段：违约责任</w:t></w:r></w:p></w:body></w:document>";
            zip.write(xml.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        KnowledgeDtos.ParsedContent parsed = parser.parse("renamed.doc", "doc", buffer.toByteArray());
        assertTrue(parsed.text().contains("保密义务"));
        assertTrue(parsed.warnings().stream().anyMatch(w -> w.contains("DOCX")));
    }

    @Test
    void registrySupportsDoc() {
        DocumentParserRegistry registry = new DocumentParserRegistry(java.util.List.of(parser),
                new OcrFallback(null, null));
        assertTrue(registry.supportedTypes().contains("doc"));
        assertTrue(registry.supports("doc"));
    }
}

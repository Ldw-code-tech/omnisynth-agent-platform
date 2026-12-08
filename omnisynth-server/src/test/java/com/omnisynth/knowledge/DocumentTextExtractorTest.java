package com.omnisynth.knowledge;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 文档抽取回归：纯文本与 DOCX 必须能提取出可检索文本。
 */
class DocumentTextExtractorTest {

    private final DocumentTextExtractor extractor = new DocumentTextExtractor();

    @Test
    void plainTextPassesThrough() {
        String text = extractor.extract("readme.md", "md",
                "合同编号 A-001，付款周期 30 天".getBytes(StandardCharsets.UTF_8));
        assertTrue(text.contains("付款周期"));
    }

    @Test
    void docxParagraphsAreExtracted() throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(buffer)) {
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            String xml = "<w:document><w:body><w:p><w:r><w:t>第一段：保密义务</w:t></w:r></w:p>"
                    + "<w:p><w:r><w:t>第二段：违约责任</w:t></w:r></w:p></w:body></w:document>";
            zip.write(xml.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        String text = extractor.extract("contract.docx", "docx", buffer.toByteArray());
        assertTrue(text.contains("保密义务"));
        assertTrue(text.contains("违约责任"));
    }
}

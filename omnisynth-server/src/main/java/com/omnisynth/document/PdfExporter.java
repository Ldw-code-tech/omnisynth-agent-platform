package com.omnisynth.document;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * PDF 导出：使用 PDFBox + 内置中文字体（resources/fonts/NotoSansSC-Regular.ttf）排版，
 * 按 A4 自动换行与分页，支持标题层级、列表、表格行与代码块。
 */
final class PdfExporter {

    private static final float MARGIN = 50f;
    private static final float BODY_SIZE = 11f;
    private static final float LINE_GAP = 1.55f;
    private static final byte[] FONT_BYTES = loadFontBytes();

    private PdfExporter() {
    }

    private static byte[] loadFontBytes() {
        try (var in = PdfExporter.class.getResourceAsStream("/fonts/NotoSansSC-Regular.ttf")) {
            if (in == null) {
                throw new IllegalStateException("缺少内置中文字体：/fonts/NotoSansSC-Regular.ttf");
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException("加载内置中文字体失败：" + e.getMessage(), e);
        }
    }

    static byte[] export(String markdown, String title) {
        List<MarkdownBlocks.Block> blocks = MarkdownBlocks.parse(markdown);
        if (blocks.isEmpty()) {
            blocks = List.of(MarkdownBlocks.Block.text(MarkdownBlocks.Kind.PARAGRAPH, 0, "（无正文内容）"));
        }
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType0Font font = PDType0Font.load(doc, new ByteArrayInputStream(FONT_BYTES), true);
            if (title != null && !title.isBlank()) {
                doc.getDocumentInformation().setTitle(title);
            }
            try (Canvas canvas = new Canvas(doc, font)) {
                for (MarkdownBlocks.Block block : blocks) {
                    if (block.kind() == MarkdownBlocks.Kind.TABLE) {
                        for (List<String> row : block.rows()) {
                            canvas.write(String.join("  |  ", row), BODY_SIZE, 0f, 0f, 2f);
                        }
                        canvas.gap(6f);
                        continue;
                    }
                    float size = fontSize(block);
                    float indent = switch (block.kind()) {
                        case BULLET, ORDERED, CODE -> 14f;
                        default -> 0f;
                    };
                    String text = block.kind() == MarkdownBlocks.Kind.BULLET ? "• " + block.text() : block.text();
                    boolean heading = block.kind() == MarkdownBlocks.Kind.HEADING;
                    canvas.write(text, size, indent, heading ? 8f : 0f, heading ? 4f : 0f);
                }
            }
            doc.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("生成 PDF 失败：" + e.getMessage(), e);
        }
    }

    private static float fontSize(MarkdownBlocks.Block block) {
        if (block.kind() == MarkdownBlocks.Kind.HEADING) {
            return switch (block.level()) {
                case 1 -> 20f;
                case 2 -> 16f;
                case 3 -> 14f;
                default -> 12f;
            };
        }
        return block.kind() == MarkdownBlocks.Kind.CODE ? 9.5f : BODY_SIZE;
    }

    /** 画布：维护当前页内容流与游标，写满自动换页 */
    private static final class Canvas implements AutoCloseable {
        private final PDDocument doc;
        private final PDType0Font font;
        private final float pageHeight = PDRectangle.A4.getHeight();
        private final float maxWidth = PDRectangle.A4.getWidth() - MARGIN * 2;
        private PDPageContentStream cs;
        private float y;

        Canvas(PDDocument doc, PDType0Font font) throws IOException {
            this.doc = doc;
            this.font = font;
            newPage();
        }

        void write(String text, float size, float indent, float gapBefore, float gapAfter) throws IOException {
            y -= gapBefore;
            float leading = size * LINE_GAP;
            for (String line : wrap(font, size, sanitize(font, text), maxWidth - indent)) {
                if (y - leading < MARGIN) {
                    newPage();
                }
                cs.beginText();
                cs.setFont(font, size);
                cs.newLineAtOffset(MARGIN + indent, y - size);
                cs.showText(line);
                cs.endText();
                y -= leading;
            }
            y -= gapAfter;
        }

        void gap(float height) {
            y -= height;
        }

        private void newPage() throws IOException {
            if (cs != null) {
                cs.close();
            }
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            cs = new PDPageContentStream(doc, page);
            y = pageHeight - MARGIN;
        }

        @Override
        public void close() throws IOException {
            if (cs != null) {
                cs.close();
            }
        }
    }

    private static String sanitize(PDType0Font font, String text) throws IOException {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == '\t') {
                sb.append("    ");
                continue;
            }
            if (cp < 0x20) {
                continue;
            }
            if (cp > 0xFFFF || !hasGlyph(font, (char) cp)) {
                sb.append('?');
                continue;
            }
            sb.append((char) cp);
        }
        return sb.toString();
    }

    /**
     * 子集嵌入模式下 PDType0Font.hasGlyph 按 glyphId 判断并不可靠，
     * 这里用 getStringWidth 探测：字体缺字时 PDFBox 会抛出 IllegalArgumentException。
     */
    private static boolean hasGlyph(PDType0Font font, char c) {
        try {
            font.getStringWidth(String.valueOf(c));
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        } catch (IOException e) {
            return false;
        }
    }

    private static List<String> wrap(PDType0Font font, float size, String text, float maxWidth) throws IOException {
        List<String> lines = new ArrayList<>();
        for (String raw : text.split("\n", -1)) {
            if (raw.isEmpty()) {
                lines.add("");
                continue;
            }
            StringBuilder line = new StringBuilder();
            float width = 0f;
            int lastSpace = -1;
            for (int i = 0; i < raw.length(); i++) {
                char c = raw.charAt(i);
                float cw = font.getStringWidth(String.valueOf(c)) / 1000f * size;
                if (width + cw > maxWidth && line.length() > 0) {
                    if (c != ' ' && lastSpace > 0 && lastSpace < line.length() - 1) {
                        lines.add(line.substring(0, lastSpace));
                        String rest = line.substring(lastSpace + 1);
                        line.setLength(0);
                        line.append(rest);
                        width = font.getStringWidth(rest) / 1000f * size;
                        lastSpace = -1;
                    } else {
                        lines.add(line.toString());
                        line.setLength(0);
                        width = 0f;
                        lastSpace = -1;
                    }
                    if (c == ' ') {
                        continue;
                    }
                }
                if (c == ' ') {
                    lastSpace = line.length();
                }
                line.append(c);
                width += cw;
            }
            if (line.length() > 0) {
                lines.add(line.toString());
            }
        }
        return lines;
    }
}

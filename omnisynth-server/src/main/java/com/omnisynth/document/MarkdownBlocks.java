package com.omnisynth.document;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Markdown 轻量块解析：把模型产出的 Markdown 文本拆成标题 / 段落 / 列表 / 表格等块，
 * 供 Word、Excel、PPT、PDF 导出复用。只做块级与常见行内标记的简化处理，
 * 不追求完整 Markdown 语义，目标是导出的文档结构清晰可读。
 */
final class MarkdownBlocks {

    enum Kind { HEADING, PARAGRAPH, BULLET, ORDERED, TABLE, CODE }

    /** 块模型：表格块用 rows 承载二维数据，其余块用 text 承载文本 */
    record Block(Kind kind, int level, String text, List<List<String>> rows) {
        static Block text(Kind kind, int level, String text) {
            return new Block(kind, level, text, List.of());
        }

        static Block table(List<List<String>> rows) {
            return new Block(Kind.TABLE, 0, "", rows);
        }
    }

    private static final Pattern HEADING = Pattern.compile("^(#{1,6})\\s+(.*)$");
    private static final Pattern BULLET = Pattern.compile("^(\\s*)[-*+]\\s+(.*)$");
    private static final Pattern ORDERED = Pattern.compile("^(\\s*)(\\d+)[.)]\\s+(.*)$");
    private static final Pattern HR = Pattern.compile("^\\s*(-{3,}|\\*{3,}|_{3,})\\s*$");
    private static final Pattern TABLE_SEP = Pattern.compile("^\\s*\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$");
    private static final Pattern LINK = Pattern.compile("!?\\[([^\\]]*)]\\(([^)]*)\\)");

    private MarkdownBlocks() {
    }

    static List<Block> parse(String markdown) {
        List<Block> blocks = new ArrayList<>();
        if (markdown == null || markdown.isBlank()) {
            return blocks;
        }
        String[] lines = markdown.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        StringBuilder para = new StringBuilder();
        boolean inFence = false;
        List<String> code = new ArrayList<>();
        int i = 0;
        while (i < lines.length) {
            String raw = lines[i];
            String line = raw.stripTrailing();
            String trimmed = line.strip();
            if (trimmed.startsWith("```")) {
                flushPara(para, blocks);
                if (inFence) {
                    for (String c : code) {
                        blocks.add(Block.text(Kind.CODE, 0, stripInline(c)));
                    }
                    code.clear();
                }
                inFence = !inFence;
                i++;
                continue;
            }
            if (inFence) {
                code.add(line);
                i++;
                continue;
            }
            if (trimmed.isEmpty()) {
                flushPara(para, blocks);
                i++;
                continue;
            }
            Matcher heading = HEADING.matcher(trimmed);
            if (heading.matches()) {
                flushPara(para, blocks);
                blocks.add(Block.text(Kind.HEADING, heading.group(1).length(), stripInline(heading.group(2).strip())));
                i++;
                continue;
            }
            if (HR.matcher(trimmed).matches()) {
                flushPara(para, blocks);
                i++;
                continue;
            }
            if (isTableLine(trimmed)) {
                flushPara(para, blocks);
                List<List<String>> rows = new ArrayList<>();
                while (i < lines.length && isTableLine(lines[i].strip())) {
                    String rowLine = lines[i].strip();
                    if (!TABLE_SEP.matcher(rowLine).matches()) {
                        rows.add(splitRow(rowLine));
                    }
                    i++;
                }
                if (!rows.isEmpty()) {
                    blocks.add(Block.table(rows));
                }
                continue;
            }
            Matcher bullet = BULLET.matcher(line);
            if (bullet.matches()) {
                flushPara(para, blocks);
                int level = bullet.group(1).length() >= 2 ? 1 : 0;
                blocks.add(Block.text(Kind.BULLET, level, stripInline(bullet.group(2).strip())));
                i++;
                continue;
            }
            Matcher ordered = ORDERED.matcher(line);
            if (ordered.matches()) {
                flushPara(para, blocks);
                blocks.add(Block.text(Kind.ORDERED, 0, ordered.group(2) + ". " + stripInline(ordered.group(3).strip())));
                i++;
                continue;
            }
            if (para.length() > 0) {
                para.append(' ');
            }
            para.append(stripInline(trimmed));
            i++;
        }
        flushPara(para, blocks);
        return blocks;
    }

    private static void flushPara(StringBuilder para, List<Block> blocks) {
        String text = para.toString().strip();
        if (!text.isEmpty()) {
            blocks.add(Block.text(Kind.PARAGRAPH, 0, text));
        }
        para.setLength(0);
    }

    private static boolean isTableLine(String trimmed) {
        return trimmed.startsWith("|") && trimmed.endsWith("|") && trimmed.length() > 2;
    }

    private static List<String> splitRow(String rowLine) {
        String inner = rowLine.substring(1, rowLine.length() - 1);
        String[] parts = inner.split("\\|", -1);
        List<String> cells = new ArrayList<>();
        for (String p : parts) {
            cells.add(stripInline(p.strip()));
        }
        return cells;
    }

    /** 去掉常见行内 Markdown 标记，导出为纯文本 */
    static String stripInline(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String s = LINK.matcher(text).replaceAll("$1");
        s = s.replace("**", "").replace("__", "").replace("~~", "");
        s = s.replace("`", "");
        // 单星号斜体：只处理成对出现的 *，避免误删乘号
        s = s.replaceAll("(?<![\\w*])\\*([^*\\n]+)\\*(?![\\w*])", "$1");
        return s.strip();
    }

    static String escapeXml(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(text.length() + 16);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&apos;");
                default -> {
                    // XML 1.0 不允许的控制字符直接丢弃
                    if (c == '\t' || c == '\n' || c == '\r' || c >= 0x20) {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}

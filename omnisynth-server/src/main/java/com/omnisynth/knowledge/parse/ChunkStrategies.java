package com.omnisynth.knowledge.parse;

import com.omnisynth.knowledge.KnowledgeDtos;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 切片策略实现（T-M17-09）：固定长度 / 标题层级 / 语义段落 / 表格。
 *
 * <p>四种策略都遵守同一契约：输入解析后的正文与页码区间，输出带
 * 「序号、正文、页码、标题路径、字符偏移」的切片列表，保证下游向量化与
 * 溯源展示口径完全一致。</p>
 */
@Component
public class ChunkStrategies {

    /** 标题行：Markdown 井号标题，或「一、」「第一章」「1.1」这类中文编号标题 */
    private static final Pattern HEADING = Pattern.compile(
            "^(#{1,6}\\s+.+|第[一二三四五六七八九十百]+[章节条].*|[一二三四五六七八九十]+、.*|\\d+(\\.\\d+)*\\s+\\S.*)$");
    /** 段落分隔：连续空行 */
    private static final Pattern PARAGRAPH_SPLIT = Pattern.compile("\\n\\s*\\n");
    /** 句子结束符：中英文句号、问号、感叹号、分号 */
    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[。！？；.!?;])\\s*");

    /**
     * 统一入口。
     *
     * @param parsed     解析结果（含页码区间）
     * @param strategy   策略：fixed / heading / semantic / table
     * @param chunkSize  目标切片字符数
     * @param overlap    相邻切片重叠字符数
     */
    public List<KnowledgeDtos.ChunkPreviewItem> split(KnowledgeDtos.ParsedContent parsed,
                                                      String strategy,
                                                      int chunkSize,
                                                      int overlap) {
        String text = parsed == null || parsed.text() == null ? "" : parsed.text();
        if (text.isBlank()) {
            return List.of();
        }
        int size = Math.max(80, chunkSize);
        int lap = Math.max(0, Math.min(overlap, size / 2));
        List<KnowledgeDtos.PageSpan> spans = parsed.pageSpans();
        List<KnowledgeDtos.ChunkPreviewItem> items = switch (normalize(strategy)) {
            case "heading" -> byHeading(text, size, lap, spans);
            case "semantic" -> bySemantic(text, size, lap, spans);
            case "table" -> byTable(text, parsed, size, spans);
            default -> byFixed(text, size, lap, spans);
        };
        // 序号重排：各策略内部可能跳号，对外保证从 1 连续
        List<KnowledgeDtos.ChunkPreviewItem> result = new ArrayList<>(items.size());
        int seq = 1;
        for (KnowledgeDtos.ChunkPreviewItem item : items) {
            result.add(new KnowledgeDtos.ChunkPreviewItem(seq++, item.content(), item.chars(),
                    item.pageFrom(), item.pageTo(), item.headingPath(), item.chunkType()));
        }
        return result;
    }

    /** 归一化策略名：未知值回落 fixed，避免脏配置导致整库无法入库 */
    public String normalize(String strategy) {
        if (strategy == null || strategy.isBlank()) {
            return "fixed";
        }
        String value = strategy.trim().toLowerCase();
        return switch (value) {
            case "heading", "semantic", "table", "fixed" -> value;
            default -> "fixed";
        };
    }

    /* ============================================================
     * 固定长度切分
     * ============================================================ */

    /** 按固定窗口滑动切分，优先在句号处断开，避免切在句子中间 */
    private List<KnowledgeDtos.ChunkPreviewItem> byFixed(String text, int size, int overlap,
                                                        List<KnowledgeDtos.PageSpan> spans) {
        List<KnowledgeDtos.ChunkPreviewItem> items = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(text.length(), start + size);
            if (end < text.length()) {
                int snapped = snapToSentence(text, start, end);
                if (snapped > start + size / 2) {
                    end = snapped;
                }
            }
            String content = text.substring(start, end).trim();
            if (!content.isEmpty()) {
                items.add(item(content, start, end, spans, null));
            }
            if (end >= text.length()) {
                break;
            }
            start = Math.max(end - overlap, start + 1);
        }
        return items;
    }

    /** 在窗口尾部附近找最后一个句子结束位置 */
    private int snapToSentence(String text, int start, int end) {
        int floor = start + (end - start) / 2;
        for (int i = end; i > floor; i--) {
            char c = text.charAt(i - 1);
            if (c == '。' || c == '！' || c == '？' || c == '\n' || c == '.' || c == '!' || c == '?') {
                return i;
            }
        }
        return end;
    }

    /* ============================================================
     * 标题层级切分
     * ============================================================ */

    /**
     * 按标题分段：每个标题下的小节作为一个切片；小节过长时降级为定长切分，
     * 并继承标题路径，保证检索结果能看出「这段话属于哪一章」。
     */
    private List<KnowledgeDtos.ChunkPreviewItem> byHeading(String text, int size, int overlap,
                                                          List<KnowledgeDtos.PageSpan> spans) {
        List<KnowledgeDtos.ChunkPreviewItem> items = new ArrayList<>();
        String[] lines = text.split("\n");
        List<String> stack = new ArrayList<>();
        StringBuilder buffer = new StringBuilder();
        int sectionStart = 0;
        int offset = 0;
        String currentPath = "";

        for (String line : lines) {
            String trimmed = line.trim();
            int lineStart = offset;
            offset += line.length() + 1;
            if (HEADING.matcher(trimmed).matches() && trimmed.length() <= 80) {
                // 遇到新标题：先落盘上一节
                flushSection(items, buffer, sectionStart, currentPath, size, overlap, spans);
                int level = levelOf(trimmed);
                while (stack.size() >= level) {
                    stack.remove(stack.size() - 1);
                }
                stack.add(cleanHeading(trimmed));
                currentPath = String.join(" > ", stack);
                sectionStart = lineStart;
                buffer.setLength(0);
            } else {
                buffer.append(line).append('\n');
            }
        }
        flushSection(items, buffer, sectionStart, currentPath, size, overlap, spans);
        return items;
    }

    /** 落盘一个小节；超长小节按定长再切，保留同一标题路径 */
    private void flushSection(List<KnowledgeDtos.ChunkPreviewItem> items, StringBuilder buffer,
                              int sectionStart, String path, int size, int overlap,
                              List<KnowledgeDtos.PageSpan> spans) {
        String section = buffer.toString().trim();
        if (section.isEmpty()) {
            return;
        }
        if (section.length() <= size * 2) {
            items.add(item(section, sectionStart, sectionStart + section.length(), spans, path));
        } else {
            int localStart = 0;
            while (localStart < section.length()) {
                int end = Math.min(section.length(), localStart + size);
                String part = section.substring(localStart, end).trim();
                if (!part.isEmpty()) {
                    items.add(item(part, sectionStart + localStart, sectionStart + end, spans, path));
                }
                if (end >= section.length()) {
                    break;
                }
                localStart = Math.max(end - overlap, localStart + 1);
            }
        }
        buffer.setLength(0);
    }

    /* ============================================================
     * 语义段落切分
     * ============================================================ */

    /**
     * 按语义边界切分：先按空行切段落，再把相邻段落合并到接近目标长度，
     * 句子不做硬切，保证每个切片是「完整的意思单元」。
     */
    private List<KnowledgeDtos.ChunkPreviewItem> bySemantic(String text, int size, int overlap,
                                                           List<KnowledgeDtos.PageSpan> spans) {
        List<KnowledgeDtos.ChunkPreviewItem> items = new ArrayList<>();
        String[] paragraphs = PARAGRAPH_SPLIT.split(text);
        StringBuilder buffer = new StringBuilder();
        int bufferStart = 0;
        int cursor = 0;
        for (String paragraph : paragraphs) {
            String trimmed = paragraph.trim();
            if (trimmed.isEmpty()) {
                cursor += paragraph.length();
                continue;
            }
            // 单段超长时先落盘缓冲，再把该段按句子切
            if (trimmed.length() > size) {
                flushBuffer(items, buffer, bufferStart, size, spans);
                items.addAll(splitBySentence(trimmed, cursor, size, spans));
                cursor += paragraph.length() + 1;
                continue;
            }
            if (buffer.length() + trimmed.length() > size && buffer.length() > 0) {
                flushBuffer(items, buffer, bufferStart, size, spans);
                // 段落重叠：把上一段末尾若干字符带入下一段，保持跨段语义连续
                if (overlap > 0) {
                    buffer.append(tail(buffer, overlap));
                }
                bufferStart = cursor;
            }
            if (buffer.length() == 0) {
                bufferStart = cursor;
            }
            buffer.append(trimmed).append('\n');
            cursor += paragraph.length() + 1;
        }
        flushBuffer(items, buffer, bufferStart, size, spans);
        return items;
    }

    /** 按句子聚合，直到接近目标长度 */
    private List<KnowledgeDtos.ChunkPreviewItem> splitBySentence(String text, int offset, int size,
                                                                List<KnowledgeDtos.PageSpan> spans) {
        List<KnowledgeDtos.ChunkPreviewItem> items = new ArrayList<>();
        String[] sentences = SENTENCE_END.split(text);
        StringBuilder buffer = new StringBuilder();
        int bufferStart = offset;
        int cursor = offset;
        for (String sentence : sentences) {
            if (sentence.isBlank()) {
                continue;
            }
            if (buffer.length() + sentence.length() > size && buffer.length() > 0) {
                String content = buffer.toString().trim();
                items.add(item(content, bufferStart, bufferStart + content.length(), spans, null));
                bufferStart = cursor;
                buffer.setLength(0);
            }
            buffer.append(sentence);
            cursor += sentence.length();
        }
        String content = buffer.toString().trim();
        if (!content.isEmpty()) {
            items.add(item(content, bufferStart, bufferStart + content.length(), spans, null));
        }
        return items;
    }

    private void flushBuffer(List<KnowledgeDtos.ChunkPreviewItem> items, StringBuilder buffer,
                             int start, int size, List<KnowledgeDtos.PageSpan> spans) {
        String content = buffer.toString().trim();
        buffer.setLength(0);
        if (content.isEmpty()) {
            return;
        }
        // 极端情况下单段仍超长，按定长兜底，避免超大切片撑爆向量化请求
        if (content.length() > size * 2) {
            int localStart = 0;
            while (localStart < content.length()) {
                int end = Math.min(content.length(), localStart + size);
                items.add(item(content.substring(localStart, end), start + localStart, start + end, spans, null));
                if (end >= content.length()) {
                    break;
                }
                localStart = end;
            }
            return;
        }
        items.add(item(content, start, start + content.length(), spans, null));
    }

    private String tail(StringBuilder buffer, int length) {
        int size = buffer.length();
        int from = Math.max(0, size - length);
        return buffer.substring(from);
    }

    /* ============================================================
     * 表格切分
     * ============================================================ */

    /**
     * 表格切分：优先使用解析阶段抽出的表格块，每块独立成片；
     * 其余正文按段落补齐。适合台账、制度附表这类结构化文档。
     */
    private List<KnowledgeDtos.ChunkPreviewItem> byTable(String text, KnowledgeDtos.ParsedContent parsed,
                                                        int size, List<KnowledgeDtos.PageSpan> spans) {
        List<KnowledgeDtos.ChunkPreviewItem> items = new ArrayList<>();
        List<String> tables = parsed.tables() == null ? List.of() : parsed.tables();
        for (String table : tables) {
            if (table == null || table.isBlank()) {
                continue;
            }
            // 超大表格按行切分，表头不重复时也能保证每片可读
            String[] rows = table.split("\n");
            StringBuilder buffer = new StringBuilder();
            for (String row : rows) {
                if (buffer.length() + row.length() > size && buffer.length() > 0) {
                    items.add(item(buffer.toString().trim(), 0, 0, spans, "表格", "table"));
                    buffer.setLength(0);
                }
                buffer.append(row).append('\n');
            }
            if (buffer.length() > 0) {
                items.add(item(buffer.toString().trim(), 0, 0, spans, "表格", "table"));
            }
        }
        // 表格之外的正文按段落补齐，保证正文不丢
        String rest = text;
        for (String table : tables) {
            if (table != null && !table.isBlank()) {
                rest = rest.replace(table, "\n");
            }
        }
        rest = rest.trim();
        if (!rest.isEmpty()) {
            items.addAll(bySemantic(rest, size, 0, spans));
        }
        return items;
    }

    /* ============================================================
     * 工具
     * ============================================================ */

    /** 构造切片：按偏移计算起止页码（默认普通文本切片） */
    private KnowledgeDtos.ChunkPreviewItem item(String content, int start, int end,
                                               List<KnowledgeDtos.PageSpan> spans, String headingPath) {
        return item(content, start, end, spans, headingPath, "text");
    }

    /** 构造切片：显式指定切片类型（T-KB-05，表格策略用 table） */
    private KnowledgeDtos.ChunkPreviewItem item(String content, int start, int end,
                                               List<KnowledgeDtos.PageSpan> spans,
                                               String headingPath, String chunkType) {
        int pageFrom = LinePageSpans.pageOf(spans, Math.max(0, start));
        int pageTo = LinePageSpans.pageOf(spans, Math.max(0, end - 1));
        return new KnowledgeDtos.ChunkPreviewItem(0, content, content.length(),
                pageFrom, pageTo, headingPath, chunkType);
    }

    /** 标题层级：Markdown 井号数优先，中文编号按「章/节/条」粗判 */
    private int levelOf(String heading) {
        if (heading.startsWith("#")) {
            Matcher matcher = Pattern.compile("^(#+)").matcher(heading);
            return matcher.find() ? matcher.group(1).length() : 1;
        }
        if (heading.startsWith("第")) {
            return heading.contains("章") ? 1 : 2;
        }
        // 「1.2.3」按点号层级判定
        Matcher numbered = Pattern.compile("^(\\d+(\\.\\d+)*)").matcher(heading);
        if (numbered.find()) {
            return Math.min(6, numbered.group(1).split("\\.").length);
        }
        return 1;
    }

    private String cleanHeading(String heading) {
        return heading.replaceAll("^#+\\s*", "").trim();
    }
}

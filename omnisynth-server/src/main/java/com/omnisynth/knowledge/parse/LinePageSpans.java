package com.omnisynth.knowledge.parse;

import com.omnisynth.knowledge.KnowledgeDtos;

import java.util.ArrayList;
import java.util.List;

/**
 * 行页码区间工具（T-M17-03）。
 *
 * <p>纯文本、Markdown、网页等无真实分页的文档，按等分字符区间伪造页码，
 * 让检索结果仍有「第几段」的定位语义，前端展示口径与 PDF 保持一致。</p>
 */
public final class LinePageSpans {

    private LinePageSpans() {
    }

    /**
     * 按页数把全文等分为若干字符区间。
     *
     * @param text  已解析正文
     * @param pages 页数（>=1）
     * @return 页码区间列表，页码从 1 开始
     */
    public static List<KnowledgeDtos.PageSpan> of(String text, int pages) {
        List<KnowledgeDtos.PageSpan> spans = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return spans;
        }
        int pageCount = Math.max(1, pages);
        int per = (int) Math.ceil((double) text.length() / pageCount);
        for (int i = 0; i < pageCount; i++) {
            int start = i * per;
            if (start >= text.length()) {
                break;
            }
            int end = Math.min(text.length(), start + per);
            spans.add(new KnowledgeDtos.PageSpan(i + 1, start, end));
        }
        return spans;
    }

    /**
     * 根据字符偏移反查页码。
     *
     * @return 命中页码；偏移越界时返回最后一页
     */
    public static int pageOf(List<KnowledgeDtos.PageSpan> spans, int offset) {
        if (spans == null || spans.isEmpty()) {
            return 1;
        }
        for (KnowledgeDtos.PageSpan span : spans) {
            if (offset >= span.start() && offset < span.end()) {
                return span.page();
            }
        }
        return spans.get(spans.size() - 1).page();
    }
}

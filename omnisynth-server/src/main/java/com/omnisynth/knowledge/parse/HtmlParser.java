package com.omnisynth.knowledge.parse;

import com.omnisynth.knowledge.KnowledgeDtos;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * HTML 网页解析器（T-M17-06）。
 *
 * <p>网页抓取后不做入库前处理会带来两类脏数据：脚本样式混入正文、
 * 导航与页脚等模板文本污染切片。本类按以下顺序清洗：</p>
 * <ol>
 *   <li>移除 script / style / noscript / svg / iframe 等非正文块；</li>
 *   <li>块级标签转换行，标题转 Markdown 井号（供 heading 切分策略识别）；</li>
 *   <li>列表项转 {@code - } 前缀，保留条目语义；</li>
 *   <li>还原 HTML 实体，压缩空白。</li>
 * </ol>
 */
@Component
public class HtmlParser implements DocumentParser {

    private static final Pattern TITLE = Pattern.compile("<title[^>]*>(.*?)</title>",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    /** 非正文块：整体删除，避免代码或样式被当成正文 */
    private static final Pattern NOISE = Pattern.compile(
            "<(script|style|noscript|svg|iframe|head|nav|footer)[^>]*>.*?</\\1>",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final Pattern HEADING = Pattern.compile(
            "<h([1-3])[^>]*>(.*?)</h\\1>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final Pattern LIST_ITEM = Pattern.compile("<li[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern BLOCK_END = Pattern.compile(
            "</(p|div|section|article|tr|br|h[1-6]|blockquote|pre)>|<br\\s*/?>",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern TAG = Pattern.compile("<[^>]+>");

    @Override
    public String code() {
        return "html";
    }

    @Override
    public boolean supports(String fileType) {
        return "html".equals(fileType) || "htm".equals(fileType);
    }

    @Override
    public KnowledgeDtos.ParsedContent parse(String fileName, String fileType, byte[] content) {
        String html = new String(content, StandardCharsets.UTF_8);
        return parseHtml(html, fileName);
    }

    /**
     * 直接解析 HTML 文本（网页抓取链路复用，无需经过字节）。
     */
    public KnowledgeDtos.ParsedContent parseHtml(String html, String title) {
        if (html == null || html.isBlank()) {
            return new KnowledgeDtos.ParsedContent("", 1, List.of(), List.of(),
                    List.of("网页内容为空"), title);
        }
        String pageTitle = title;
        Matcher titleMatcher = TITLE.matcher(html);
        if ((pageTitle == null || pageTitle.isBlank()) && titleMatcher.find()) {
            pageTitle = unescape(TAG.matcher(titleMatcher.group(1)).replaceAll("")).trim();
        }

        String body = NOISE.matcher(html).replaceAll(" ");
        // 标题转 Markdown 井号，保留层级信息供 heading 切分
        Matcher heading = HEADING.matcher(body);
        StringBuffer withHeading = new StringBuffer();
        while (heading.find()) {
            String level = "#".repeat(Integer.parseInt(heading.group(1)));
            String text = unescape(TAG.matcher(heading.group(2)).replaceAll("")).trim();
            heading.appendReplacement(withHeading, Matcher.quoteReplacement("\n" + level + " " + text + "\n"));
        }
        heading.appendTail(withHeading);
        body = withHeading.toString();

        body = LIST_ITEM.matcher(body).replaceAll("\n- ");
        body = BLOCK_END.matcher(body).replaceAll("\n");
        body = TAG.matcher(body).replaceAll(" ");
        body = unescape(body)
                .replaceAll("[ \\t\\u00a0]+", " ")
                .replaceAll(" *\\n *", "\n")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();

        List<String> warnings = new ArrayList<>();
        if (body.isBlank()) {
            warnings.add("网页未提取到正文，可能是纯前端渲染页面");
        }
        int pages = Math.max(1, (body.length() + 2999) / 3000);
        return new KnowledgeDtos.ParsedContent(body, pages, LinePageSpans.of(body, pages),
                List.of(), warnings, pageTitle);
    }

    /** HTML 实体还原 */
    private String unescape(String value) {
        return value.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
                .replace("&mdash;", "—").replace("&ldquo;", "“").replace("&rdquo;", "”")
                .replace("&amp;", "&");
    }
}

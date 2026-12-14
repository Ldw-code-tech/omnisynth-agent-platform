package com.omnisynth.knowledge.parse;

import com.omnisynth.common.BizException;
import com.omnisynth.knowledge.KnowledgeDtos;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 纯文本 / Markdown / CSV 解析器（T-M17-03）。
 *
 * <p>一期就有的基础能力，M17 统一收敛到解析器体系内：</p>
 * <ul>
 *   <li>UTF-8 解码，自动去掉 UTF-8 BOM；</li>
 *   <li>Markdown 保留标题层级（后续 heading 切分策略依赖 # 标记）；</li>
 *   <li>CSV / TSV 原样保留，制表符与逗号分隔不破坏，交给 table 切分策略处理。</li>
 * </ul>
 */
@Component
public class TextParser implements DocumentParser {

    @Override
    public String code() {
        return "text";
    }

    @Override
    public boolean supports(String fileType) {
        if (fileType == null) {
            return false;
        }
        return switch (fileType) {
            case "txt", "text", "md", "markdown", "csv", "tsv", "json", "yml", "yaml",
                 "log", "xml", "html", "htm", "sql", "properties", "ini", "conf" -> true;
            default -> false;
        };
    }

    @Override
    public KnowledgeDtos.ParsedContent parse(String fileName, String fileType, byte[] content) {
        if (content == null || content.length == 0) {
            throw BizException.badRequest("文档内容不能为空");
        }
        String text = decode(content);
        if (text.isBlank()) {
            // 纯文本解析不出内容，通常是编码不对（GBK 等），给出可操作提示
            throw new BizException(422, "未能解析出文本，请确认文件为 UTF-8 编码");
        }
        int pages = Math.max(1, countPages(text));
        // 纯文本无分页概念，按行数估算页码区间，保证检索结果仍能定位大致位置
        List<KnowledgeDtos.PageSpan> spans = LinePageSpans.of(text, pages);
        return new KnowledgeDtos.ParsedContent(text, pages, spans, List.of(), List.of(), titleOf(text));
    }

    /** 解码：优先 UTF-8，去 BOM；GBK 文本会解成乱码，由上层判定为解析失败 */
    private String decode(byte[] content) {
        String text = new String(content, StandardCharsets.UTF_8);
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        return text.replace("\r\n", "\n").replace('\r', '\n').trim();
    }

    /** 页数估算：纯文本按每 3000 字符折一页，至少 1 页 */
    private int countPages(String text) {
        return Math.max(1, (text.length() + 2999) / 3000);
    }

    /** 标题：Markdown 取首个一级标题，否则取首个非空行前 60 字 */
    private String titleOf(String text) {
        for (String line : text.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String cleaned = trimmed.startsWith("#") ? trimmed.replaceAll("^#+\\s*", "") : trimmed;
            return cleaned.length() <= 60 ? cleaned : cleaned.substring(0, 60);
        }
        return null;
    }
}

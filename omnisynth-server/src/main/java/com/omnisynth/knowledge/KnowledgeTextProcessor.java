package com.omnisynth.knowledge;

import com.omnisynth.config.OmniProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 知识文本处理器（P2-B）。
 *
 * <p>把「清洗、切分、关键词抽取」从业务服务中抽离，保证同步入库（种子数据）、
 * 异步入库（上传文档）与检索重排使用完全一致的文本口径。</p>
 *
 * <p>切分策略：固定窗口 + 相邻窗口重叠，重叠用于避免跨窗口句子、
 * 条款编号与上下文被硬切断。窗口大小与重叠长度来自配置，
 * 默认 300 / 60 字符。</p>
 */
@Component
public class KnowledgeTextProcessor {

    private final OmniProperties properties;

    public KnowledgeTextProcessor(OmniProperties properties) {
        this.properties = properties;
    }

    /** 清理多余空白：保留段落分隔，统一换行，统一为无回车文本 */
    public String normalize(String content) {
        if (content == null) {
            return "";
        }
        return content.replace("\r\n", "\n")
                .replaceAll("[ \\t]+", " ")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
    }

    /**
     * 固定窗口切分。
     *
     * @param content 已清洗的正文
     * @return 非空切片列表；正文为空时返回空列表
     */
    public List<String> split(String content) {
        if (content == null || content.isBlank()) {
            return List.of();
        }
        int size = Math.max(80, properties.getKnowledge().getChunkSize());
        int overlap = Math.min(size / 2, Math.max(0, properties.getKnowledge().getChunkOverlap()));
        int step = Math.max(1, size - overlap);
        List<String> pieces = new ArrayList<>();
        int index = 0;
        while (index < content.length()) {
            int end = Math.min(content.length(), index + size);
            String piece = content.substring(index, end).trim();
            if (!piece.isBlank()) {
                pieces.add(piece);
            }
            if (end >= content.length()) {
                break;
            }
            index += step;
        }
        return pieces;
    }

    /** 关键词抽取：复用检索引擎分词，取词频最高的前 10 个词，逗号分隔 */
    public String keywords(String content) {
        List<String> tokenized = KeywordRetriever.tokenize(content);
        Map<String, Integer> freq = new LinkedHashMap<>();
        for (String term : tokenized) {
            freq.merge(term, 1, Integer::sum);
        }
        return freq.entrySet().stream()
                .sorted((a, b) -> Integer.compare(b.getValue(), a.getValue()))
                .limit(10)
                .map(Map.Entry::getKey)
                .reduce((a, b) -> a + "," + b)
                .orElse("");
    }

    /* ============================================================
     * M17 扩展（T-M17-17 BM25 / T-M17-09 切分策略）
     * ============================================================ */

    /**
     * 词频表（BM25 打分用）。
     *
     * <p>入库时算一次落库，检索时直接读，避免每次查询都重新分词全库切片。
     * 输出为 JSON：{"词": 频次}，与 {@link KnowledgeChunkEntity#getTermFreqJson()} 对齐。</p>
     */
    public String termFreqJson(String content) {
        List<String> tokenized = KeywordRetriever.tokenize(content);
        Map<String, Integer> freq = new LinkedHashMap<>();
        for (String term : tokenized) {
            freq.merge(term, 1, Integer::sum);
        }
        StringBuilder json = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Integer> entry : freq.entrySet()) {
            if (!first) {
                json.append(',');
            }
            json.append('"').append(entry.getKey().replace("\"", "\\\"")).append("\":")
                    .append(entry.getValue());
            first = false;
        }
        return json.append('}').toString();
    }

    /** 词项总数：BM25 的文档长度归一化因子 */
    public int termCount(String content) {
        return KeywordRetriever.tokenize(content).size();
    }

    /** 当前配置的切分窗口大小 */
    public int defaultChunkSize() {
        return Math.max(80, properties.getKnowledge().getChunkSize());
    }

    /** 当前配置的重叠字符数，且不超过窗口的一半 */
    public int defaultChunkOverlap() {
        return Math.min(defaultChunkSize() / 2,
                Math.max(0, properties.getKnowledge().getChunkOverlap()));
    }

    /** 当前配置的默认切分策略 */
    public String defaultStrategy() {
        return properties.getKnowledge().getChunkStrategy();
    }
}

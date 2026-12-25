package com.omnisynth.knowledge;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 关键词检索引擎（T-M17-17 BM25）。
 *
 * <p>面向中文场景的轻量检索：把查询切分为「中文二元组 + 英文单词」，
 * 对切片正文做 BM25 打分。相比一期「词频直接累加」，BM25 引入两个关键修正：</p>
 * <ul>
 *   <li>饱和函数（k1）：同一词出现 20 次与出现 3 次的差距被压平，避免长文档霸榜；</li>
 *   <li>文档长度归一化（b）：短切片命中主题词时得分更高，长切片不再天然占优。</li>
 * </ul>
 *
 * <p>实现不依赖外部中间件，开箱即用；命中切片 keywords 字段的查询词额外加权，
 * 用于体现「入库时抽取的主题词」。</p>
 */
@Component
public class KeywordRetriever implements RetrievalEngine {

    /** 中文二元组 + 英文单词，足够覆盖制度、条款、话术等业务问法 */
    private static final int CJK_GRAM = 2;
    /** 保留的总命中上限，防止长文档全部片段涌入 */
    private static final int MAX_TERMS = 24;
    /** BM25 词频饱和参数：越大越允许高频词持续加分 */
    private static final double K1 = 1.2;
    /** BM25 长度归一化参数：0 不归一化，1 完全归一化 */
    private static final double B = 0.72;

    private final ObjectMapper objectMapper;

    public KeywordRetriever(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public String mode() {
        return "keyword";
    }

    @Override
    public boolean available() {
        return true;
    }

    @Override
    public List<KnowledgeDtos.HitView> search(KnowledgeBaseEntity kb, List<KnowledgeChunkEntity> chunks,
                                              String query, int topK) {
        List<String> terms = tokenize(query);
        if (terms.isEmpty() || chunks == null || chunks.isEmpty()) {
            return List.of();
        }
        // BM25 的长度因子与词频表：T-KB-02 起已随切片落库，老数据缺失时
        // 在 bm25 内回退到子串统计，保证打分不失真。
        Map<String, Map<String, Integer>> freqCache = new HashMap<>();
        for (KnowledgeChunkEntity chunk : chunks) {
            freqCache.put(chunk.getId(), parseTermFreq(chunk.getTermFreqJson()));
        }
        // 全库平均词项数：BM25 长度归一化的基准值
        double avgLength = chunks.stream()
                .mapToInt(c -> c.getTermCount() > 0 ? c.getTermCount() : tokensOf(c).size())
                .average().orElse(1);
        if (avgLength <= 0) {
            avgLength = 1;
        }
        List<Scored> scored = new ArrayList<>();
        for (KnowledgeChunkEntity chunk : chunks) {
            double score = bm25(chunk, terms, avgLength, freqCache.get(chunk.getId()));
            if (score > 0) {
                scored.add(new Scored(chunk, score));
            }
        }
        scored.sort((a, b) -> Double.compare(b.score, a.score));
        List<KnowledgeDtos.HitView> hits = new ArrayList<>();
        for (Scored item : scored) {
            if (hits.size() >= topK) {
                break;
            }
            KnowledgeChunkEntity chunk = item.chunk;
            // 归一化：BM25 原始分经饱和映射到 0.60~0.99，便于前端直观展示且不虚高
            double similarity = Math.min(0.99, 0.60 + 0.39 * item.score / (item.score + 4));
            hits.add(new KnowledgeDtos.HitView(
                    kb.getId(), kb.getName(), chunk.getDocId(), chunk.getDocName(),
                    chunk.getSeq(), Math.round(similarity * 1000) / 1000.0,
                    chunk.getContent() == null ? "" : chunk.getContent(),
                    chunk.getId(), chunk.getPageFrom(), chunk.getPageTo(),
                    chunk.getHeadingPath(), chunk.getCharStart(), chunk.getCharEnd(),
                    null, null, null, chunk.getMediaUrl(), null));
        }
        return hits;
    }

    /**
     * BM25 打分。
     *
     * <p>公式：score = Σ IDF(term) × tf×(k1+1) / (tf + k1×(1-b+b×dl/avgdl))。
     * IDF 用「1 + ln(N/(df+0.5))」近似，只对命中的词求和。</p>
     */
    private double bm25(KnowledgeChunkEntity chunk, List<String> terms, double avgLength,
                        Map<String, Integer> freq) {
        Map<String, Integer> termFreq = freq == null ? Map.of() : freq;
        String text = chunk.getContent() == null ? "" : chunk.getContent().toLowerCase(Locale.ROOT);
        String keywords = chunk.getKeywords() == null
                ? "" : chunk.getKeywords().toLowerCase(Locale.ROOT);
        int length = chunk.getTermCount() > 0 ? chunk.getTermCount() : tokensOf(chunk).size();
        if (length <= 0) {
            length = Math.max(1, text.length() / 2);
        }
        double score = 0;
        for (String term : terms) {
            // 词频优先取入库时算好的词频表；老数据缺失时回退到子串统计
            int tf = termFreq.isEmpty() ? countOccurrences(text, term) : termFreq.getOrDefault(term, 0);
            if (tf <= 0) {
                continue;
            }
            double idf = 1 + Math.log(1 + 1.0 / (tf + 0.5));
            double norm = tf + K1 * (1 - B + B * length / avgLength);
            score += idf * tf * (K1 + 1) / Math.max(0.0001, norm);
            // 主题词命中额外加权：体现入库抽取的关键词，权重 0.25 避免压过正文
            if (!keywords.isEmpty() && keywords.contains(term)) {
                score += 0.25;
            }
        }
        return score;
    }

    private List<String> tokensOf(KnowledgeChunkEntity chunk) {
        return tokenize(chunk.getContent() == null ? "" : chunk.getContent());
    }

    /**
     * 解析词频表 JSON。
     *
     * <p>解析失败一律返回空表，检索回退到子串统计，不因脏数据中断检索。</p>
     */
    public static Map<String, Integer> parseTermFreq(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        Map<String, Integer> freq = new HashMap<>();
        // 轻量解析：词频表只含 "词":数字 结构，正则足够且免去 ObjectMapper 依赖
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("\"((?:[^\"\\\\]|\\\\.)*)\"\\s*:\\s*(\\d+)").matcher(json);
        while (matcher.find()) {
            try {
                freq.put(matcher.group(1), Integer.parseInt(matcher.group(2)));
            } catch (NumberFormatException ignored) {
                // 单个条目异常跳过，保留其余词项
            }
        }
        return freq;
    }

    /**
     * 查询分词：中文按二元组切分，英文 / 数字按单词切分。
     *
     * <p>例如「外部会议接待费用标准」会得到「外部 / 部会 / 会议 / 议接 ...」，
     * 既避免依赖分词词典，又能覆盖中文连续文本的常见问法。</p>
     */
    static List<String> tokenize(String query) {
        Set<String> terms = new LinkedHashSet<>();
        if (query == null || query.isBlank()) {
            return List.of();
        }
        String text = query.trim().toLowerCase(Locale.ROOT);
        StringBuilder ascii = new StringBuilder();
        StringBuilder cjk = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (isCjk(ch)) {
                flushAscii(ascii, terms);
                cjk.append(ch);
            } else if (Character.isLetterOrDigit(ch)) {
                flushCjk(cjk, terms);
                ascii.append(ch);
            } else {
                flushAscii(ascii, terms);
                flushCjk(cjk, terms);
            }
            if (terms.size() >= MAX_TERMS) {
                break;
            }
        }
        flushAscii(ascii, terms);
        flushCjk(cjk, terms);
        return new ArrayList<>(terms);
    }

    /** 记录英文单词，长度至少 2，避免 a / is 之类噪声 */
    private static void flushAscii(StringBuilder buffer, Set<String> terms) {
        if (buffer.length() >= 2) {
            terms.add(buffer.toString());
        }
        buffer.setLength(0);
    }

    /** 记录中文片段：生成二元组；短片段额外保留完整词 */
    private static void flushCjk(StringBuilder buffer, Set<String> terms) {
        int length = buffer.length();
        if (length == 1) {
            terms.add(buffer.toString());
        } else if (length <= 6) {
            terms.add(buffer.toString());
            addGrams(buffer, terms);
        } else {
            addGrams(buffer, terms);
        }
        buffer.setLength(0);
    }

    private static void addGrams(StringBuilder buffer, Set<String> terms) {
        for (int i = 0; i + CJK_GRAM <= buffer.length(); i++) {
            if (terms.size() >= MAX_TERMS) {
                return;
            }
            terms.add(buffer.substring(i, i + CJK_GRAM));
        }
    }

    private static boolean isCjk(char ch) {
        return ch >= '\u4e00' && ch <= '\u9fff';
    }

    /** 统计子串出现次数（非重叠） */
    private static int countOccurrences(String text, String term) {
        if (term.isEmpty()) {
            return 0;
        }
        int count = 0;
        int index = 0;
        while ((index = text.indexOf(term, index)) >= 0) {
            count++;
            index += term.length();
        }
        return count;
    }

    /** 内部评分载体：保留原始分用于排序 */
    private record Scored(KnowledgeChunkEntity chunk, double score) {
    }
}

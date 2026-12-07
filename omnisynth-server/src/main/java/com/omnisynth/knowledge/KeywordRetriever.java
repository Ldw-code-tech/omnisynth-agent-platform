package com.omnisynth.knowledge;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 关键词检索引擎（默认实现）。
 *
 * <p>面向中文场景的轻量检索：把查询切分为「中文二元组 + 英文单词」，
 * 对切片正文做词频统计，并以入库时抽取的关键词加权，
 * 得到可解释的相似度评分。该实现不依赖任何外部中间件，
 * 保证知识库能力开箱即用。</p>
 *
 * <p>评分口径：</p>
 * <ul>
 *   <li>词频：查询词在切片正文出现次数；</li>
 *   <li>关键词加权：命中切片 keywords 字段额外加分；</li>
 *   <li>相似度：将原始分归一化到 0.60 ~ 0.99，仅用于展示与排序。</li>
 * </ul>
 */
@Component
public class KeywordRetriever implements RetrievalEngine {

    /** 中文二元组 + 英文单词，足够覆盖制度、条款、话术等业务问法 */
    private static final int CJK_GRAM = 2;
    /** 保留的总命中上限，防止长文档全部片段涌入 */
    private static final int MAX_TERMS = 24;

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
        if (terms.isEmpty()) {
            return List.of();
        }
        List<Scored> scored = new ArrayList<>();
        for (KnowledgeChunkEntity chunk : chunks) {
            String text = chunk.getContent() == null ? "" : chunk.getContent().toLowerCase(Locale.ROOT);
            String keywords = chunk.getKeywords() == null ? "" : chunk.getKeywords().toLowerCase(Locale.ROOT);
            double score = 0;
            for (String term : terms) {
                int tf = countOccurrences(text, term);
                if (tf > 0) {
                    score += tf;
                    // 关键词命中说明该切片主题与查询高度相关，额外加权
                    if (keywords.contains(term)) {
                        score += 1.2;
                    }
                }
            }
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
            // 归一化：score 越大越接近 1，最低保证 0.6，便于前端直观展示
            double similarity = Math.min(0.99, 0.60 + 0.35 * item.score / (item.score + 3));
            hits.add(new KnowledgeDtos.HitView(
                    kb.getId(), kb.getName(), chunk.getDocId(), chunk.getDocName(),
                    chunk.getSeq(), Math.round(similarity * 1000) / 1000.0,
                    chunk.getContent() == null ? "" : chunk.getContent()));
        }
        return hits;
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

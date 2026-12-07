package com.omnisynth.knowledge;

import com.omnisynth.config.OmniProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 启发式重排器（P2-B 增强）。
 *
 * <p>关键词与向量两路召回后，直接用相似度排序容易让「分数高但答非所问」
 * 的片段排在前面。本类在截断前做一次轻量重排：</p>
 * <ul>
 *   <li>查询词覆盖率：片段正文命中查询词越多，得分越高；</li>
 *   <li>来源标题命中：文档名包含查询词时给予少量加权，强调主题一致性；</li>
 *   <li>最终排序分 = 相似度 × 0.65 + 覆盖率 × 0.30 + 标题加权。</li>
 * </ul>
 *
 * <p>该实现不依赖外部 Rerank 模型，可解释、零额外延迟；
 * 后续接入 bge-reranker 时，只需替换本类实现，调用方无需改动。</p>
 */
@Component
public class KnowledgeReranker {

    private final OmniProperties properties;

    public KnowledgeReranker(OmniProperties properties) {
        this.properties = properties;
    }

    /**
     * 重排并截断。
     *
     * @param query 用户查询
     * @param hits  合并后的候选片段（可能超过 topK）
     * @param topK  最终返回条数
     */
    public List<KnowledgeDtos.HitView> rerank(String query, List<KnowledgeDtos.HitView> hits, int topK) {
        if (hits.isEmpty()) {
            return hits;
        }
        // 开关关闭时保持原有相似度排序，仅做截断
        if (!properties.getKnowledge().isRerankEnabled()) {
            return hits.size() <= topK ? hits : hits.subList(0, topK);
        }
        List<String> terms = KeywordRetriever.tokenize(query);
        if (terms.isEmpty()) {
            return hits.size() <= topK ? hits : hits.subList(0, topK);
        }
        List<Scored> scored = new ArrayList<>(hits.size());
        for (KnowledgeDtos.HitView hit : hits) {
            String text = hit.text() == null ? "" : hit.text().toLowerCase(Locale.ROOT);
            String docName = hit.docName() == null ? "" : hit.docName().toLowerCase(Locale.ROOT);
            int matched = 0;
            boolean titleHit = false;
            for (String term : terms) {
                if (text.contains(term)) {
                    matched++;
                }
                if (docName.contains(term)) {
                    titleHit = true;
                }
            }
            double coverage = (double) matched / terms.size();
            double score = hit.similarity() * 0.65 + coverage * 0.30 + (titleHit ? 0.06 : 0);
            scored.add(new Scored(hit, score));
        }
        scored.sort(Comparator.comparingDouble(Scored::score).reversed());
        List<KnowledgeDtos.HitView> reranked = new ArrayList<>();
        for (Scored item : scored) {
            if (reranked.size() >= topK) {
                break;
            }
            reranked.add(item.hit);
        }
        return reranked;
    }

    /** 内部评分载体：保留原始片段与重排分 */
    private record Scored(KnowledgeDtos.HitView hit, double score) {
    }
}

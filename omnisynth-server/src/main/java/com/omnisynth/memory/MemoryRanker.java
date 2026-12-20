package com.omnisynth.memory;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 记忆召回打分与注入文本拼装（T-M4-02）。
 *
 * <p>为什么不走向量检索：记忆条目是用户几十到几百条量级的短句，按 userId 强隔离后候选集很小，
 * 引入向量库会让「零配置开箱可用」变成「必须先配好 embedding 服务」。这里用确定性的
 * 词命中 + 重要度排序，结果是可解释的（前端能告诉用户「因为提到了 XX 所以带上了这条」），
 * 也不会因为 embedding 服务挂掉导致对话不可用。</p>
 *
 * <p>评分 = 0.6 × 词命中率 + 0.4 × 重要度，再乘「长期指令」加成。低于阈值的直接丢弃，
 * 保证不相关时宁可不注入，也不污染上下文。</p>
 */
@Component
public class MemoryRanker {

    /** 长期指令类记忆即使没词命中也要带上：它是用户对助手的硬性要求 */
    private static final String CATEGORY_INSTRUCTION = "instruction";

    /** 查询词切分：中文按字、英文数字按词，避免依赖分词器 */
    public Set<String> tokenize(String text) {
        Set<String> tokens = new LinkedHashSet<>();
        if (text == null || text.isBlank()) {
            return tokens;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        StringBuilder ascii = new StringBuilder();
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (c >= 'a' && c <= 'z' || c >= '0' && c <= '9') {
                ascii.append(c);
                continue;
            }
            if (ascii.length() >= 2) {
                tokens.add(ascii.toString());
            }
            ascii.setLength(0);
            // 汉字逐字入集合：单字重合即可得分，短句场景下比整词匹配更稳
            if (Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN) {
                tokens.add(String.valueOf(c));
            }
        }
        if (ascii.length() >= 2) {
            tokens.add(ascii.toString());
        }
        return tokens;
    }

    /** 词命中率：记忆命中词数 / 记忆总词数，取 0~1 */
    public double hitRate(MemoryItemEntity item, Set<String> queryTokens) {
        Set<String> itemTokens = tokenize(item.getContent() + " " + (item.getKeywords() == null ? "" : item.getKeywords()));
        if (itemTokens.isEmpty() || queryTokens.isEmpty()) {
            return 0;
        }
        int hit = 0;
        for (String token : itemTokens) {
            if (queryTokens.contains(token)) {
                hit++;
            }
        }
        return (double) hit / itemTokens.size();
    }

    /**
     * 综合得分。importance 已经在入库时归一化到 0~1。
     *
     * @param item         记忆条目
     * @param queryTokens  当前问题的词集合
     * @return 0~1 的得分
     */
    public double score(MemoryItemEntity item, Set<String> queryTokens) {
        double relevance = hitRate(item, queryTokens);
        double base = 0.6 * relevance + 0.4 * clamp(item.getImportance());
        if (CATEGORY_INSTRUCTION.equals(item.getCategory())) {
            // 长期指令（如「回答都用中文」）属于全局约束，命中与否都值得带上
            base = Math.max(base, 0.7);
        }
        return clamp(base);
    }

    /**
     * 选出要注入的记忆：过滤不可用项 → 打分 → 按阈值截断 → 按 topK 与字符预算裁剪。
     *
     * <p>排序规则：得分降序，同分时重要度高的在前，再按命中次数（越常用越靠前）。</p>
     */
    public List<MemoryItemEntity> pick(List<MemoryItemEntity> candidates, String query,
                                       double threshold, int topK, int charBudget) {
        List<MemoryItemEntity> usable = new ArrayList<>();
        for (MemoryItemEntity item : candidates) {
            if (!item.isEnabled() || item.isStale()) {
                continue;
            }
            if (!"active".equals(item.getStatus())) {
                continue;
            }
            usable.add(item);
        }
        if (usable.isEmpty()) {
            return usable;
        }
        Set<String> tokens = tokenize(query);
        usable.sort((a, b) -> {
            int byScore = Double.compare(score(b, tokens), score(a, tokens));
            if (byScore != 0) {
                return byScore;
            }
            int byImportance = Double.compare(b.getImportance(), a.getImportance());
            if (byImportance != 0) {
                return byImportance;
            }
            return Integer.compare(b.getHitCount(), a.getHitCount());
        });

        List<MemoryItemEntity> picked = new ArrayList<>();
        int used = 0;
        for (MemoryItemEntity item : usable) {
            if (picked.size() >= topK) {
                break;
            }
            if (score(item, tokens) < threshold) {
                continue;
            }
            int cost = item.getContent().length() + 4;
            if (used + cost > charBudget && !picked.isEmpty()) {
                // 预算用尽即停止；首条即使超预算也带上，避免完全空注入
                break;
            }
            picked.add(item);
            used += cost;
        }
        return picked;
    }

    /** 拼装注入文本：按类型分组，让模型能分辨「偏好」与「硬性指令」 */
    public String render(List<MemoryItemEntity> items) {
        if (items == null || items.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("以下是该用户长期有效的记忆，请在回答时遵循；与本次问题无关时忽略：\n");
        appendGroup(sb, items, CATEGORY_INSTRUCTION, "硬性要求");
        appendGroup(sb, items, "preference", "偏好");
        appendGroup(sb, items, "background", "背景");
        appendGroup(sb, items, "conclusion", "常用结论");
        return sb.toString().trim();
    }

    private void appendGroup(StringBuilder sb, List<MemoryItemEntity> items, String category, String label) {
        List<String> lines = new ArrayList<>();
        for (MemoryItemEntity item : items) {
            if (category.equals(item.getCategory())) {
                lines.add("- " + item.getContent());
            }
        }
        if (lines.isEmpty()) {
            return;
        }
        sb.append('【').append(label).append("】\n");
        for (String line : lines) {
            sb.append(line).append('\n');
        }
    }

    private double clamp(double value) {
        if (value < 0) {
            return 0;
        }
        return Math.min(value, 1);
    }
}

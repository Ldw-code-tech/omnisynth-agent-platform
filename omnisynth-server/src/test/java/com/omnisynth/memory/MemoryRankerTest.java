package com.omnisynth.memory;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 记忆召回打分：注入什么、排序如何、何时宁可不注入。
 */
class MemoryRankerTest {

    private final MemoryRanker ranker = new MemoryRanker();

    private MemoryItemEntity item(String content, String category, double importance) {
        MemoryItemEntity entity = new MemoryItemEntity();
        entity.setId("mem-" + content.hashCode());
        entity.setContent(content);
        entity.setCategory(category);
        entity.setImportance(importance);
        entity.setStatus("active");
        entity.setEnabled(true);
        entity.setKeywords(String.join(" ", ranker.tokenize(content)));
        entity.setCreatedAt(LocalDateTime.now());
        return entity;
    }

    @Test
    void tokenizeSplitsCjkPerCharAndAsciiWords() {
        var tokens = ranker.tokenize("用 Vue3 写前端");

        assertTrue(tokens.contains("vue3"));
        assertTrue(tokens.contains("前"));
        assertTrue(tokens.contains("端"));
        // 单字符英文不参与，避免噪音
        assertFalse(tokens.contains("v"));
    }

    @Test
    void tokenizeHandlesBlank() {
        assertTrue(ranker.tokenize(null).isEmpty());
        assertTrue(ranker.tokenize("   ").isEmpty());
    }

    @Test
    void hitRateReflectsOverlap() {
        MemoryItemEntity memory = item("我偏好使用 Vue3 写前端", "preference", 0.7);

        double hit = ranker.hitRate(memory, ranker.tokenize("帮我用 Vue3 写一个前端页面"));
        double miss = ranker.hitRate(memory, ranker.tokenize("今天天气怎么样"));

        assertTrue(hit > 0.3, "命中应明显高于阈值，实际 " + hit);
        assertEquals(0, miss, 0.0001);
    }

    @Test
    void instructionOutranksUnrelatedPreference() {
        MemoryItemEntity instruction = item("回答一律使用中文", "instruction", 0.4);
        MemoryItemEntity preference = item("我习惯用深色主题", "preference", 0.4);

        double byInstruction = ranker.score(instruction, ranker.tokenize("帮我写个排序算法"));
        double byPreference = ranker.score(preference, ranker.tokenize("帮我写个排序算法"));

        assertTrue(byInstruction > byPreference);
        assertTrue(byInstruction >= 0.7, "长期指令应有保底分");
    }

    @Test
    void pickDropsDisabledArchivedAndStale() {
        MemoryItemEntity disabled = item("我喜欢 Vue3 前端开发", "preference", 0.9);
        disabled.setEnabled(false);
        MemoryItemEntity archived = item("我喜欢 React 前端开发", "preference", 0.9);
        archived.setStatus("archived");
        MemoryItemEntity stale = item("我喜欢 Angular 前端开发", "preference", 0.9);
        stale.setStale(true);
        MemoryItemEntity pending = item("我喜欢 Svelte 前端开发", "preference", 0.9);
        pending.setStatus("pending");
        MemoryItemEntity ok = item("我偏好前端用 TypeScript", "preference", 0.8);

        List<MemoryItemEntity> picked = ranker.pick(
                List.of(disabled, archived, stale, pending, ok), "前端开发选型", 0.2, 10, 1000);

        assertEquals(1, picked.size());
        assertEquals(ok.getId(), picked.get(0).getId());
    }

    @Test
    void pickRespectsThreshold() {
        MemoryItemEntity irrelevant = item("我养了一只猫", "background", 0.5);

        List<MemoryItemEntity> picked = ranker.pick(List.of(irrelevant), "帮我优化 SQL 查询", 0.5, 10, 1000);

        assertTrue(picked.isEmpty(), "不相关时宁可不注入");
    }

    @Test
    void pickRespectsTopKAndCharBudget() {
        MemoryItemEntity a = item("我偏好前端用 Vue3 做页面", "preference", 0.9);
        MemoryItemEntity b = item("我偏好前端用 TypeScript 写逻辑", "preference", 0.85);
        MemoryItemEntity c = item("我偏好前端用 Vite 打包", "preference", 0.8);

        List<MemoryItemEntity> topK = ranker.pick(List.of(a, b, c), "前端技术栈", 0.1, 2, 5000);
        assertEquals(2, topK.size());

        List<MemoryItemEntity> budget = ranker.pick(List.of(a, b, c), "前端技术栈", 0.1, 10, 1);
        // 首条即使超预算也保留，保证不会完全空注入
        assertEquals(1, budget.size());
    }

    @Test
    void pickOrdersByScoreThenImportance() {
        MemoryItemEntity weak = item("我偏好 Python 写脚本", "preference", 0.3);
        MemoryItemEntity strong = item("我偏好 Python 写脚本", "preference", 0.9);

        List<MemoryItemEntity> picked = ranker.pick(List.of(weak, strong), "Python 脚本", 0.1, 10, 5000);

        assertEquals(strong.getId(), picked.get(0).getId());
    }

    @Test
    void renderGroupsByCategory() {
        String text = ranker.render(List.of(
                item("回答一律使用中文", "instruction", 0.9),
                item("我偏好表格展示", "preference", 0.7),
                item("我在电商行业", "background", 0.6)));

        assertTrue(text.contains("【硬性要求】"));
        assertTrue(text.contains("【偏好】"));
        assertTrue(text.contains("【背景】"));
        assertTrue(text.indexOf("【硬性要求】") < text.indexOf("【偏好】"));
    }

    @Test
    void renderEmptyWhenNoItems() {
        assertEquals("", ranker.render(List.of()));
        assertEquals("", ranker.render(null));
    }
}

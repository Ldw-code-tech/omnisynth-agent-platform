package com.omnisynth.memory;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 记忆抽取规则：只留长期有效的事实，临时性表述与残句不得入库。
 */
class MemoryExtractorRulesTest {

    private final MemoryExtractor extractor = new MemoryExtractor(null, null, new MemoryRanker(), null, null, null);

    private List<String> contents(String text) {
        return extractor.extract(text).stream().map(MemoryExtractor.Candidate::content).toList();
    }

    @Test
    void extractsName() {
        List<MemoryExtractor.Candidate> candidates = extractor.extract("你好，我叫张三，请多关照");

        assertEquals(1, candidates.size());
        assertEquals("我的名字是 张三", candidates.get(0).content());
        assertEquals("background", candidates.get(0).category());
        assertTrue(candidates.get(0).importance() >= 0.9);
    }

    @Test
    void extractsOccupationAndCompany() {
        List<String> found = contents("我的职业是全栈工程师，我在万象科技公司上班");

        assertTrue(found.contains("我的职业是 全栈工程师"));
        assertTrue(found.contains("我所在单位是 万象科技"));
    }

    @Test
    void extractsLikesAndDislikes() {
        List<MemoryExtractor.Candidate> candidates = extractor.extract("我喜欢用表格展示数据");
        List<MemoryExtractor.Candidate> dislikes = extractor.extract("我不喜欢长篇大论");

        assertEquals("我偏好 用表格展示数据", candidates.get(0).content());
        assertEquals("preference", candidates.get(0).category());
        assertEquals("我偏好 不喜欢长篇大论", dislikes.get(0).content());
    }

    @Test
    void extractsLongTermInstruction() {
        List<MemoryExtractor.Candidate> candidates = extractor.extract("以后请都用中文回答我");

        assertEquals(1, candidates.size());
        assertEquals("instruction", candidates.get(0).category());
        assertTrue(candidates.get(0).content().contains("用中文回答我"));
        assertTrue(candidates.get(0).importance() >= 0.95);
    }

    @Test
    void ignoresTransientStatements() {
        assertTrue(contents("我今天喜欢用红色主题").isEmpty());
        assertTrue(contents("我现在负责这个临时任务").isEmpty());
    }

    @Test
    void ignoresStopWordsAndFragments() {
        assertTrue(contents("我喜欢这个").isEmpty());
        assertTrue(contents("我叫").isEmpty());
    }

    @Test
    void deduplicatesSameContent() {
        // 同一句里两个模式命中同一内容时只保留一条
        List<MemoryExtractor.Candidate> candidates = extractor.extract("我叫张三");

        assertEquals(1, candidates.size());
    }

    @Test
    void handlesBlankAndNull() {
        assertTrue(extractor.extract(null).isEmpty());
        assertTrue(extractor.extract("  ").isEmpty());
        assertTrue(extractor.extract("今天天气不错").isEmpty());
    }

    @Test
    void categoriesAreStable() {
        assertEquals(List.of("preference", "background", "conclusion", "instruction"), extractor.categories());
        assertFalse(extractor.categories().isEmpty());
    }

    @Test
    void capsVeryLongInput() {
        String noisy = "我叫李四，" + "无关内容".repeat(2000);
        List<MemoryExtractor.Candidate> candidates = extractor.extract(noisy);

        assertEquals(1, candidates.size());
        assertTrue(candidates.get(0).content().startsWith("我的名字是 李四"));
    }
}

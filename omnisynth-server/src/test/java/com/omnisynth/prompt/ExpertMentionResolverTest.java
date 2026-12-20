package com.omnisynth.prompt;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** @专家 文本解析：命中、未命中保留、标点剥离、状态告警 */
class ExpertMentionResolverTest {

    private final ExpertService expertService = mock(ExpertService.class);
    private final ExpertMentionResolver resolver = new ExpertMentionResolver(expertService);

    @Test
    void resolvesAliasAndRemovesToken() {
        when(expertService.findByAlias("财务")).thenReturn(expert("财务", "已发布"));
        ExpertMentionResolver.ResolveResult result = resolver.resolve("@财务 帮我看下这份报表");
        assertTrue(result.hit());
        assertEquals("财务", result.alias());
        assertEquals("帮我看下这份报表", result.cleaned());
        assertTrue(result.warnings().isEmpty());
    }

    @Test
    void keepsUnknownMentionInText() {
        when(expertService.findByAlias(anyString())).thenReturn(null);
        ExpertMentionResolver.ResolveResult result = resolver.resolve("@某文件.md 总结一下");
        assertFalse(result.hit());
        assertTrue(result.explicit());
        assertEquals("@某文件.md 总结一下", result.cleaned());
    }

    @Test
    void textWithoutAtSkipsParsing() {
        ExpertMentionResolver.ResolveResult result = resolver.resolve("普通问题");
        assertFalse(result.hit());
        assertFalse(result.explicit());
        assertEquals("普通问题", result.cleaned());
    }

    @Test
    void stripsTrailingPunctuation() {
        when(expertService.findByAlias("财务")).thenReturn(expert("财务", "已发布"));
        ExpertMentionResolver.ResolveResult result = resolver.resolve("@财务，帮我算下毛利率");
        assertTrue(result.hit());
        assertEquals("财务", result.alias());
        assertTrue(result.cleaned().contains("帮我算下毛利率"));
    }

    @Test
    void offlineExpertProducesWarning() {
        when(expertService.findByAlias("法务")).thenReturn(expert("法务", "已下架"));
        ExpertMentionResolver.ResolveResult result = resolver.resolve("@法务 看下合同");
        assertFalse(result.hit());
        assertEquals(1, result.warnings().size());
        assertTrue(result.warnings().get(0).contains("已下架"));
    }

    @Test
    void pendingApprovalExpertIsNotApplied() {
        when(expertService.findByAlias("运营")).thenReturn(expert("运营", "待审批"));
        ExpertMentionResolver.ResolveResult result = resolver.resolve("@运营 出个方案");
        assertFalse(result.hit());
        assertTrue(result.warnings().get(0).contains("待审批"));
    }

    @Test
    void firstMentionWinsWhenMultipleExperts() {
        when(expertService.findByAlias("财务")).thenReturn(expert("财务", "已发布"));
        ExpertMentionResolver.ResolveResult result = resolver.resolve("@财务 和 @法务 一起看");
        assertTrue(result.hit());
        assertEquals("财务", result.alias());
    }

    @Test
    void consecutiveAtSymbolsTerminateScan() {
        when(expertService.findByAlias(anyString())).thenReturn(null);
        ExpertMentionResolver.ResolveResult result = resolver.resolve("价格 @@ 说明");
        assertFalse(result.hit());
        assertEquals("价格 @@ 说明", result.cleaned());
    }

    @Test
    void stripTrailingHandlesNullAndCleanToken() {
        assertEquals("", ExpertMentionResolver.stripTrailing(null));
        assertEquals("财务", ExpertMentionResolver.stripTrailing("财务"));
        assertEquals("财务", ExpertMentionResolver.stripTrailing("财务。"));
    }

    @Test
    void trimmedAliasUsedForLookup() {
        when(expertService.findByAlias("数据分析")).thenReturn(expert("数据分析", "已发布"));
        ExpertMentionResolver.ResolveResult result = resolver.resolve("@数据分析\t跑个趋势");
        assertTrue(result.hit());
        assertEquals("跑个趋势", result.cleaned());
    }

    private ExpertEntity expert(String alias, String status) {
        ExpertEntity entity = new ExpertEntity();
        entity.setId("ex-" + alias);
        entity.setName(alias + "专家");
        entity.setAlias(alias);
        entity.setStatus(status);
        entity.setMethodology("方法论");
        return entity;
    }

    @Test
    void resolveResultHitFlag() {
        assertFalse(new ExpertMentionResolver.ResolveResult(null, "", false, null, List.of()).hit());
        assertTrue(new ExpertMentionResolver.ResolveResult(new ExpertEntity(), "", true, "a", List.of()).hit());
    }
}

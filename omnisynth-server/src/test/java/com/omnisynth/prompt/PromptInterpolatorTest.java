package com.omnisynth.prompt;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 模板插值：占位符识别、缺值保留、声明校验 */
class PromptInterpolatorTest {

    @Test
    void renderReplacesPlaceholders() {
        PromptInterpolator.Result result = PromptInterpolator.render(
                "请把{{ 正文 }}翻译成{{lang}}", Map.of("正文", "你好", "lang", "英文"), List.of("正文", "lang"));
        assertEquals("请把你好翻译成英文", result.text());
        assertTrue(result.ok());
    }

    @Test
    void missingVariableKeepsPlaceholder() {
        PromptInterpolator.Result result = PromptInterpolator.render("{{a}}-{{b}}", Map.of("a", "1"), List.of());
        assertEquals("1-{{b}}", result.text());
        assertEquals(List.of("b"), result.missing());
        assertFalse(result.ok());
    }

    @Test
    void undeclaredVariableIsReported() {
        PromptInterpolator.Result result = PromptInterpolator.render("{{a}}{{c}}", Map.of("a", "1", "c", "2"),
                List.of("a"));
        assertEquals(List.of("c"), result.undeclared());
    }

    @Test
    void unusedDeclarationIsReported() {
        PromptInterpolator.Result result = PromptInterpolator.render("{{a}}", Map.of("a", "1"),
                List.of("a", "b"));
        assertEquals(List.of("b"), result.unused());
        assertTrue(result.ok());
    }

    @Test
    void emptyDeclarationSkipsDeclarationCheck() {
        PromptInterpolator.Result result = PromptInterpolator.render("{{a}}", Map.of("a", "1"), List.of());
        assertTrue(result.undeclared().isEmpty());
        assertTrue(result.unused().isEmpty());
    }

    @Test
    void scanReturnsDistinctNamesInOrder() {
        assertEquals(List.of("b", "a"), PromptInterpolator.scan("{{b}} {{a}} {{b}}"));
    }

    @Test
    void scanIgnoresMalformedPlaceholders() {
        assertTrue(PromptInterpolator.scan("{{}} {a} {{a b}} {{ }}").isEmpty());
    }

    @Test
    void parseDeclaredSplitsAndDeduplicates() {
        assertEquals(List.of("a", "b", "c"), PromptInterpolator.parseDeclared("a,b，b\nc；a"));
    }

    @Test
    void blankValueCountsAsMissing() {
        PromptInterpolator.Result result = PromptInterpolator.render("{{a}}", Map.of("a", "   "), List.of());
        assertEquals(List.of("a"), result.missing());
    }

    @Test
    void nullTemplateRendersEmpty() {
        PromptInterpolator.Result result = PromptInterpolator.render(null, null, null);
        assertEquals("", result.text());
        assertTrue(result.used().isEmpty());
    }
}

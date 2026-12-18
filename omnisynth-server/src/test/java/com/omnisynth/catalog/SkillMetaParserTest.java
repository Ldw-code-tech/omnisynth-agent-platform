package com.omnisynth.catalog;

import com.omnisynth.common.BizException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T-M3-02：SKILL.md 解析。
 *
 * <p>验收口径是「解析失败给出字段级错误」，因此错误类用例重点断言
 * 消息里是否带上行号或字段名，而不是只看是否抛异常。</p>
 */
class SkillMetaParserTest {

    private final SkillMetaParser parser = new SkillMetaParser();

    /* ============================ 正常解析 ============================ */

    @Test
    @DisplayName("完整 SKILL.md：frontmatter + 正文分节一次性解析出全部元数据")
    void parseFullSkillDocument() {
        String md = """
                ---
                name: 图表生成
                alias: 图表
                version: v1.2
                runtime: atom
                atomId: atom-1
                category: 工具适配
                triggers:
                  - 画个图
                  - 生成折线图
                dependencies:
                  - 数据清洗
                ---

                ## 描述
                把结构化数据渲染成图片。

                ## 用法
                传入 data 数组即可。

                ## 输入
                | 字段 | 类型 | 必填 | 说明 | 示例 |
                | --- | --- | --- | --- | --- |
                | data | array | 是 | 数据数组 | [1,2,3] |
                | title | string | 否 | 图表标题 | 销量 |

                ## 输出
                | 字段 | 类型 | 说明 |
                | --- | --- | --- |
                | url | string | 图片地址 |
                """;

        SkillMetaParser.ParseResult result = parser.parse(md);
        SkillMeta meta = result.meta();

        assertTrue(meta.isSkill(), "SKILL.md 解析出的元数据应标记为技能形态");
        assertEquals("图表", meta.alias());
        assertEquals(SkillMeta.RuntimeType.ATOM, meta.runtime());
        assertEquals("atom-1", meta.atomId());
        assertEquals(2, meta.triggers().size());
        assertEquals("画个图", meta.triggers().get(0));
        assertEquals("数据清洗", meta.skillDependencies().get(0));
        assertEquals("把结构化数据渲染成图片。", result.description());
        assertEquals("工具适配", result.category());
        assertEquals("v1.2", result.version());
        assertEquals("传入 data 数组即可。", meta.usage());

        assertEquals(2, meta.inputs().size());
        SkillMeta.SkillField data = meta.inputs().get(0);
        assertEquals("data", data.name());
        assertEquals("array", data.type());
        assertTrue(data.required());
        assertEquals("数据数组", data.desc());
        assertEquals("[1,2,3]", data.example());
        assertFalse(meta.inputs().get(1).required(), "必填写「否」应识别为非必填");

        assertEquals(1, meta.outputs().size());
        assertEquals("url", meta.outputs().get(0).name());
        assertNull(meta.outputs().get(0).example(), "省略示例列时应为 null 而非空串");
        assertTrue(result.warnings().isEmpty(), "信息完整的文档不应产生告警");
    }

    @Test
    @DisplayName("仅正文：没有 frontmatter 时从章节标题与别名段推导")
    void parseBodyOnlyDocument() {
        SkillMeta meta = parser.parse("""
                ## @别名
                图表

                ## 描述
                把数据画成图。

                ## 用法
                传入 data。

                ## 运行时
                工具
                toolName: code_run
                """).meta();

        assertEquals("图表", meta.alias());
        assertEquals(SkillMeta.RuntimeType.TOOL, meta.runtime());
        assertEquals("传入 data。", meta.usage());
    }

    @Test
    @DisplayName("仅正文：别名与运行时章节可正常识别")
    void parseBodyOnlyDocumentWithSections() {
        String md = """
                ## @别名
                周报生成

                ## 描述
                按模板汇总本周进展。

                ## 触发条件
                - 写个周报
                - 生成周报

                ## 运行时
                原子
                atomId: atom-7
                """;

        SkillMetaParser.ParseResult result = parser.parse(md);
        SkillMeta meta = result.meta();

        assertEquals("周报生成", meta.alias());
        assertEquals(SkillMeta.RuntimeType.ATOM, meta.runtime());
        assertEquals(2, meta.triggers().size());
        assertEquals("写个周报", meta.triggers().get(0));
        assertEquals("按模板汇总本周进展。", result.description());
    }

    @Test
    @DisplayName("正文声明工作流运行时但缺 workflowId：校验阶段拒绝")
    void rejectBodyWorkflowWithoutWorkflowId() {
        BizException e = assertThrows(BizException.class, () -> parser.parse("""
                ## @别名
                周报生成

                ## 描述
                按模板汇总本周进展。

                ## 运行时
                工作流
                """));
        assertTrue(e.getMessage().contains("workflowId"), e.getMessage());
    }

    @Test
    @DisplayName("正文依赖章节：识别为技能依赖")
    void parseBodyDependencies() {
        SkillMeta meta = parser.parse("""
                ## @别名
                周报生成

                ## 描述
                按模板汇总本周进展。

                ## 运行时
                工作流
                workflowId: wf-1

                ## 依赖
                - 数据清洗
                - 模板渲染
                """).meta();

        assertEquals(2, meta.skillDependencies().size());
        assertEquals("数据清洗", meta.skillDependencies().get(0));
    }

    @Test
    @DisplayName("中英文标题混用：Inputs / Outputs / Usage 都能识别")
    void parseBilingualHeadings() {
        String md = """
                ---
                alias: translate
                runtime: tool
                toolName: web_fetch
                ---

                ## Description
                翻译网页内容。

                ## Usage
                给出 URL。

                ## Inputs
                | name | type | required |
                | --- | --- | --- |
                | url | string | true |

                ## Outputs
                | name | type | required |
                | --- | --- | --- |
                | text | string | y |
                """;

        SkillMetaParser.ParseResult result = parser.parse(md);
        SkillMeta meta = result.meta();

        assertEquals("翻译网页内容。", result.description());
        assertEquals("给出 URL。", meta.usage());
        assertEquals("url", meta.inputs().get(0).name());
        assertTrue(meta.inputs().get(0).required(), "required 写 true 应识别为必填");
        assertTrue(meta.outputs().get(0).required(), "required 写 y 应识别为必填");
        assertEquals("web_fetch", meta.toolName());
    }

    @Test
    @DisplayName("frontmatter 优先：与正文冲突时以 frontmatter 为准")
    void frontmatterWinsOverBody() {
        String md = """
                ---
                alias: 图表
                runtime: atom
                atomId: atom-1
                triggers:
                  - 画图
                ---

                ## 描述
                正文描述。

                ## 触发条件
                - 正文触发词
                """;

        SkillMeta meta = parser.parse(md).meta();
        assertEquals(1, meta.triggers().size());
        assertEquals("画图", meta.triggers().get(0));
    }

    @Test
    @DisplayName("逗号分隔：triggers 写成单行也能拆成多条")
    void triggersAsCommaSeparatedLine() {
        String md = """
                ---
                alias: 图表
                runtime: tool
                toolName: code_run
                triggers: 画个图, 生成图表，导出图片
                ---

                ## 描述
                画图。
                """;

        SkillMeta meta = parser.parse(md).meta();
        assertEquals(3, meta.triggers().size());
        assertEquals("生成图表", meta.triggers().get(1));
    }

    @Test
    @DisplayName("非技能必备项缺失：没有描述时给出告警但不阻断导入")
    void missingDescriptionProducesWarning() {
        String md = """
                ---
                alias: 图表
                runtime: tool
                toolName: code_run
                ---

                ## 用法
                直接调用。
                """;

        SkillMetaParser.ParseResult result = parser.parse(md);
        assertNull(result.description());
        assertEquals(1, result.warnings().size());
        assertTrue(result.warnings().get(0).contains("描述"));
    }

    /* ============================ 解析失败：字段级错误 ============================ */

    @Test
    @DisplayName("空内容：直接拒绝并说明原因")
    void rejectBlankContent() {
        BizException e = assertThrows(BizException.class, () -> parser.parse("   \n\n  "));
        assertEquals(400, e.getCode());
        assertTrue(e.getMessage().contains("内容为空"));
    }

    @Test
    @DisplayName("frontmatter 未闭合：错误定位到第 1 行")
    void rejectUnclosedFrontmatter() {
        BizException e = assertThrows(BizException.class, () -> parser.parse("""
                ---
                alias: 图表
                runtime: tool
                toolName: code_run
                """));
        assertEquals(400, e.getCode());
        assertTrue(e.getMessage().contains("第 1 行"), "未闭合属于开头问题，应指向第 1 行");
        assertTrue(e.getMessage().contains("---"));
    }

    @Test
    @DisplayName("frontmatter 缺少冒号：错误带行号")
    void rejectFrontmatterLineWithoutColon() {
        BizException e = assertThrows(BizException.class, () -> parser.parse("""
                ---
                alias: 图表
                这一行忘了冒号
                runtime: tool
                toolName: code_run
                ---
                """));
        assertTrue(e.getMessage().contains("第 3 行"), "应精确指出出错行：" + e.getMessage());
        assertTrue(e.getMessage().contains("冒号"));
    }

    @Test
    @DisplayName("列表项无归属字段：错误带行号")
    void rejectOrphanListItem() {
        BizException e = assertThrows(BizException.class, () -> parser.parse("""
                ---
                - 悬空的列表项
                alias: 图表
                ---
                """));
        assertTrue(e.getMessage().contains("第 2 行"));
        assertTrue(e.getMessage().contains("列表项"));
    }

    @Test
    @DisplayName("非法 runtime：不静默降级，提示可选值")
    void rejectIllegalRuntime() {
        BizException e = assertThrows(BizException.class, () -> parser.parse("""
                ---
                alias: 图表
                runtime: python
                ---
                """));
        assertEquals(400, e.getCode());
        assertTrue(e.getMessage().contains("runtime"));
        assertTrue(e.getMessage().contains("python"));
        assertTrue(e.getMessage().contains("ATOM"), "应告知可选值");
    }

    @Test
    @DisplayName("字段表只有一列：错误指向具体行号")
    void rejectFieldRowWithSingleColumn() {
        BizException e = assertThrows(BizException.class, () -> parser.parse("""
                ---
                alias: 图表
                runtime: tool
                toolName: code_run
                ---

                ## 描述
                画图。

                ## 输入
                | 字段 | 类型 | 必填 |
                | --- | --- | --- |
                | data |
                """));
        assertTrue(e.getMessage().contains("第 13 行"), "应指出字段行所在行号：" + e.getMessage());
        assertTrue(e.getMessage().contains("输入"));
        assertTrue(e.getMessage().contains("两列"));
    }

    @Test
    @DisplayName("语义校验联动：原子运行时缺 atomId 时报字段级错误")
    void rejectAtomRuntimeWithoutAtomId() {
        BizException e = assertThrows(BizException.class, () -> parser.parse("""
                ---
                alias: 图表
                runtime: atom
                ---

                ## 描述
                画图。
                """));
        assertTrue(e.getMessage().contains("SKILL.md 校验未通过"));
        assertTrue(e.getMessage().contains("atomId"));
    }

    @Test
    @DisplayName("语义校验联动：字段类型非法时指出下标")
    void rejectIllegalFieldType() {
        BizException e = assertThrows(BizException.class, () -> parser.parse("""
                ---
                alias: 图表
                runtime: tool
                toolName: code_run
                ---

                ## 输入
                | 字段 | 类型 | 必填 |
                | --- | --- | --- |
                | data | json | 是 |
                """));
        assertTrue(e.getMessage().contains("inputs[0].type"), e.getMessage());
    }

    @Test
    @DisplayName("缺少别名：校验阶段兜底拒绝")
    void rejectMissingAlias() {
        BizException e = assertThrows(BizException.class, () -> parser.parse("""
                ---
                runtime: tool
                toolName: code_run
                ---

                ## 描述
                没有别名的技能。
                """));
        assertTrue(e.getMessage().contains("alias"));
    }

    /* ============================ 容错细节 ============================ */

    @Test
    @DisplayName("表格只有表头：给出告警而不是抛错")
    void headerOnlyTableProducesWarning() {
        String md = """
                ---
                alias: 图表
                runtime: tool
                toolName: code_run
                ---

                ## 描述
                画图。

                ## 输入
                | 字段 | 类型 | 必填 |
                | --- | --- | --- |
                """;

        SkillMetaParser.ParseResult result = parser.parse(md);
        assertNull(result.meta().inputs());
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("输入") && w.contains("表头")),
                result.warnings().toString());
    }

    @Test
    @DisplayName("占位空列表：triggers: 后没有列表项时视为未配置")
    void emptyListPlaceholderBecomesNull() {
        String md = """
                ---
                alias: 图表
                runtime: tool
                toolName: code_run
                triggers:
                ---

                ## 描述
                画图。
                """;

        SkillMeta meta = parser.parse(md).meta();
        assertNull(meta.triggers(), "空占位不应产生空列表");
    }

    @Test
    @DisplayName("引号与反引号：别名与字段名自动去包裹")
    void stripQuotesAndBackticks() {
        String md = """
                ---
                alias: "图表"
                runtime: "tool"
                toolName: 'code_run'
                ---

                ## 描述
                画图。

                ## 输入
                | 字段 | 类型 | 必填 |
                | --- | --- | --- |
                | `data` | `array` | 是 |
                """;

        SkillMeta meta = parser.parse(md).meta();
        assertEquals("图表", meta.alias());
        assertEquals("code_run", meta.toolName());
        assertEquals("data", meta.inputs().get(0).name());
        assertEquals("array", meta.inputs().get(0).type());
    }

    @Test
    @DisplayName("CRLF 换行：Windows 下编辑的 SKILL.md 同样可解析")
    void parseCrlfDocument() {
        String md = "---\r\nalias: 图表\r\nruntime: tool\r\ntoolName: code_run\r\n---\r\n\r\n"
                + "## 描述\r\n画图。\r\n";

        SkillMetaParser.ParseResult result = parser.parse(md);
        assertEquals("图表", result.meta().alias());
        assertEquals("画图。", result.description());
        assertNotNull(result.meta().runtime());
    }
}

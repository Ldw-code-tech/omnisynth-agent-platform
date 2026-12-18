package com.omnisynth.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * T-M3-08：{@code @技能} 解析器。
 *
 * <p>验收口径是「指定命中率 ≥85%」，所以用例覆盖：精确别名、前缀缩写、中文标点、
 * 非技能 {@code @} 不误伤、未指定时按触发条件自动匹配、歧义不瞎猜、下架技能提示。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SkillRefResolverTest {

    @Mock
    private ComponentRepository componentRepository;
    @Mock
    private AtomRuntime atomRuntime;
    @Mock
    private com.omnisynth.engine.ExecutionService executionService;
    @Mock
    private com.omnisynth.mcp.McpGatewayService mcpGatewayService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final List<ComponentEntity> store = new ArrayList<>();
    private SkillRefResolver resolver;

    @BeforeEach
    void setUp() {
        SkillExecutionService execution = new SkillExecutionService(componentRepository, atomRuntime,
                executionService, mcpGatewayService, objectMapper);
        resolver = new SkillRefResolver(execution);
        when(componentRepository.findAll()).thenReturn(store);
        store.clear();
    }

    private void skill(String id, String name, String alias, String status, List<String> triggers) {
        ComponentEntity entity = new ComponentEntity();
        entity.setId(id);
        entity.setName(name);
        entity.setCategory("工具适配");
        entity.setVersion("v1.0");
        entity.setStatus(status);
        entity.setCalls(0L);
        entity.setSuccessRate(100.0);
        SkillMeta meta = new SkillMeta(true, alias, triggers, "用法",
                List.of(), List.of(), SkillMeta.RuntimeType.ATOM, "atom-" + id, null, null, List.of());
        try {
            entity.setSkillMetaJson(objectMapper.writeValueAsString(meta));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        store.add(entity);
    }

    /** 普通组件：没有 skillMetaJson，用于验证不会被当成技能 */
    private void plainComponent(String id, String name) {
        ComponentEntity entity = new ComponentEntity();
        entity.setId(id);
        entity.setName(name);
        entity.setCategory("RAG");
        entity.setVersion("v1.0");
        entity.setStatus("已上架");
        store.add(entity);
    }

    @Test
    @DisplayName("精确 @别名 命中，并从文本中剥离标记")
    void exactAliasHit() {
        skill("c1", "图表生成", "图表", "已上架", List.of("画图"));

        SkillRefResolver.ResolveResult result = resolver.resolve("@图表 帮我画一个折线图");

        assertTrue(result.hit());
        assertEquals("c1", result.matched().getId());
        assertEquals("图表", result.alias());
        assertTrue(result.explicit());
        assertEquals("帮我画一个折线图", result.cleaned(), "标记必须剥离，否则模型会看到无效 @");
    }

    @Test
    @DisplayName("别名前缀缩写也能命中（@图 → 图表）")
    void prefixAliasHit() {
        skill("c1", "图表生成", "图表", "已上架", List.of());

        SkillRefResolver.ResolveResult result = resolver.resolve("@图 画个柱状图");

        assertTrue(result.hit());
        assertEquals("图表", result.alias());
    }

    @Test
    @DisplayName("中文标点被剥离：@图表， 也能命中")
    void trailingPunctuationStripped() {
        skill("c1", "图表生成", "图表", "已上架", List.of());

        SkillRefResolver.ResolveResult result = resolver.resolve("@图表，画个饼图");

        assertTrue(result.hit(), "输入法常把逗号带进别名，必须容错");
    }

    @Test
    @DisplayName("非技能 @ 引用原样保留，不误伤 @文件 语法")
    void nonSkillAtLeftIntact() {
        skill("c1", "图表生成", "图表", "已上架", List.of());

        SkillRefResolver.ResolveResult result = resolver.resolve("@/会议/纪要.md 帮我总结");

        assertFalse(result.hit());
        assertTrue(result.cleaned().contains("@/会议/纪要.md"), "文件引用必须原样留给 FileRefParser");
    }

    @Test
    @DisplayName("未指定技能时按触发条件自动匹配唯一技能")
    void autoMatchByTrigger() {
        skill("c1", "图表生成", "图表", "已上架", List.of("画图", "折线图"));
        skill("c2", "周报生成", "周报", "已上架", List.of("写周报"));

        SkillRefResolver.ResolveResult result = resolver.resolve("帮我画图，按季度数据");

        assertTrue(result.hit());
        assertEquals("图表", result.alias());
        assertFalse(result.explicit(), "自动匹配不算显式指定");
    }

    @Test
    @DisplayName("多个技能同时命中触发条件：不瞎猜，提示用 @别名")
    void ambiguousTriggerNotGuessed() {
        skill("c1", "图表生成", "图表", "已上架", List.of("画图"));
        skill("c2", "数据汇总", "汇总", "已上架", List.of("画图"));

        SkillRefResolver.ResolveResult result = resolver.resolve("画图并汇总一下");

        assertFalse(result.hit(), "歧义时必须让用户明确指定");
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("@别名")));
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("图表") && w.contains("汇总")));
    }

    @Test
    @DisplayName("没有任何命中：返回原文并提示未找到，不阻断流程")
    void noMatchKeepsText() {
        skill("c1", "图表生成", "图表", "已上架", List.of("画图"));

        SkillRefResolver.ResolveResult result = resolver.resolve("今天天气怎么样");

        assertFalse(result.hit());
        assertEquals("今天天气怎么样", result.cleaned());
    }

    @Test
    @DisplayName("点名已下架技能：提示已下架，不执行")
    void offlineSkillRejected() {
        skill("c1", "图表生成", "图表", "已下架", List.of());

        SkillRefResolver.ResolveResult result = resolver.resolve("@图表 画图");

        assertFalse(result.hit());
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("已下架")));
    }

    @Test
    @DisplayName("下架技能不参与自动匹配")
    void offlineSkillNotAutoMatched() {
        skill("c1", "图表生成", "图表", "已下架", List.of("画图"));

        assertFalse(resolver.resolve("帮我画图").hit());
    }

    @Test
    @DisplayName("普通组件不会被 @名称 误命中")
    void plainComponentNotSkill() {
        plainComponent("c2", "制度检索");

        SkillRefResolver.ResolveResult result = resolver.resolve("@制度检索 查一下考勤制度");

        assertFalse(result.hit());
        assertNull(result.alias());
    }

    @Test
    @DisplayName("多个技能连续点名：以最后一个为准，整段标记都剥离")
    void multipleRefsLastWins() {
        skill("c1", "图表生成", "图表", "已上架", List.of());
        skill("c2", "周报生成", "周报", "已上架", List.of());

        SkillRefResolver.ResolveResult result = resolver.resolve("@图表 @周报 生成上周数据");

        assertTrue(result.hit());
        assertEquals("周报", result.alias());
        assertEquals("生成上周数据", result.cleaned());
    }

    @Test
    @DisplayName("别名大小写不敏感")
    void aliasCaseInsensitive() {
        skill("c1", "网页抓取", "WebFetch", "已上架", List.of());

        assertTrue(resolver.resolve("@webfetch 抓一下首页").hit());
    }
}

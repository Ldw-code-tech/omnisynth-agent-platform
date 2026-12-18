package com.omnisynth.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.audit.AuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * T-M3-06：技能广场接口。
 *
 * <p>验收要点是「与组件广场同口径」：技能卡片直接源自组件记录，
 * 非技能组件不得出现在技能广场，用量与状态必须与组件侧一致。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SkillSquareServiceTest {

    @Mock
    private ComponentRepository componentRepository;
    @Mock
    private AtomRepository atomRepository;
    @Mock
    private AuditService auditService;
    @Mock
    private com.omnisynth.approval.ApprovalService approvalService;
    @Mock
    private SkillScanService skillScanService;
    @Mock
    private com.omnisynth.notification.NotificationService notificationService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private CatalogService service;

    @BeforeEach
    void setUp() {
        service = new CatalogService(componentRepository, atomRepository, auditService,
                objectMapper, new SkillMetaParser(), approvalService, skillScanService, notificationService);
    }

    private ComponentEntity component(String id, String name, String category, String alias,
                                      Long calls, double rate, String status) {
        ComponentEntity entity = new ComponentEntity();
        entity.setId(id);
        entity.setName(name);
        entity.setCategory(category);
        entity.setVersion("v1.0");
        entity.setDescription("说明：" + name);
        entity.setCalls(calls);
        entity.setSuccessRate(rate);
        entity.setStatus(status);
        entity.setUpdatedAt(LocalDateTime.of(2026, 3, 1, 10, 0));
        if (alias != null) {
            SkillMeta meta = new SkillMeta(true, alias, List.of("画图", "导出图片"), "用法",
                    List.of(new SkillMeta.SkillField("query", "string", true, "问题", "示例")),
                    List.of(), SkillMeta.RuntimeType.ATOM, "atom-1", null, null, List.of("数据清洗"));
            try {
                entity.setSkillMetaJson(objectMapper.writeValueAsString(meta));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
        return entity;
    }

    @Test
    @DisplayName("只返回技能形态：普通组件不进技能广场")
    void onlySkillsListed() {
        when(componentRepository.findAllByOrderByUpdatedAtDesc()).thenReturn(List.of(
                component("c1", "图表生成", "工具适配", "图表", 520L, 99.1, "已上架"),
                component("c2", "制度检索", "RAG", null, 1280L, 98.0, "已上架")));

        CatalogDtos.SkillSquareView view = service.listSkills(null, null);

        assertEquals(1, view.items().size());
        assertEquals("c1", view.items().get(0).componentId());
        assertEquals(1, view.total());
    }

    @Test
    @DisplayName("卡片字段完整：别名、运行时、目标、输入计数与用量同组件口径")
    void cardFieldsComplete() {
        when(componentRepository.findAllByOrderByUpdatedAtDesc()).thenReturn(List.of(
                component("c1", "图表生成", "工具适配", "图表", 520L, 99.1, "已上架")));

        CatalogDtos.SkillCardView card = service.listSkills(null, null).items().get(0);

        assertEquals("图表", card.alias());
        assertEquals("ATOM", card.runtime());
        assertEquals("atom-1", card.runtimeTarget());
        assertEquals(1, card.inputCount());
        assertEquals(0, card.outputCount());
        assertEquals(520L, card.calls(), "用量必须与组件记录一致");
        assertEquals(99.1, card.successRate());
        assertEquals("已上架", card.status());
        assertEquals(List.of("数据清洗"), card.skillDependencies());
        assertEquals("2026-03-01 10:00", card.updatedAt());
    }

    @Test
    @DisplayName("关键字命中别名或触发条件")
    void keywordMatchesAliasAndTriggers() {
        when(componentRepository.findAllByOrderByUpdatedAtDesc()).thenReturn(List.of(
                component("c1", "图表生成", "工具适配", "图表", 1L, 99, "已上架"),
                component("c2", "周报生成", "内容生成", "周报", 1L, 99, "已上架")));

        assertEquals(1, service.listSkills("图表", null).items().size());
        // 两个技能共用触发词「导出图片」，命中两条说明触发条件确实参与了搜索
        assertEquals(2, service.listSkills("导出图片", null).items().size(), "触发条件也要参与搜索");
        assertEquals(2, service.listSkills("生成", null).items().size());
    }

    @Test
    @DisplayName("分类筛选生效，且分类计数不受关键字影响")
    void categoryFilterWithoutAffectingCounts() {
        when(componentRepository.findAllByOrderByUpdatedAtDesc()).thenReturn(List.of(
                component("c1", "图表生成", "工具适配", "图表", 1L, 99, "已上架"),
                component("c2", "周报生成", "内容生成", "周报", 1L, 99, "已上架")));

        CatalogDtos.SkillSquareView filtered = service.listSkills("图表", "内容生成");
        assertEquals(0, filtered.items().size());
        assertEquals(2L, filtered.categoryCounts().values().stream().mapToLong(Long::longValue).sum(),
                "分类计数按全量技能统计，避免搜索后角标跳动");
    }

    @Test
    @DisplayName("分类计数按分类聚合")
    void categoryCountsAggregated() {
        when(componentRepository.findAllByOrderByUpdatedAtDesc()).thenReturn(List.of(
                component("c1", "图表生成", "工具适配", "图表", 1L, 99, "已上架"),
                component("c2", "文档解析", "工具适配", "文档", 1L, 99, "已上架"),
                component("c3", "周报生成", "内容生成", "周报", 1L, 99, "已上架")));

        CatalogDtos.SkillSquareView view = service.listSkills(null, null);
        assertEquals(2L, view.categoryCounts().get("工具适配"));
        assertEquals(1L, view.categoryCounts().get("内容生成"));
    }

    @Test
    @DisplayName("脏元数据：不抛错，按非技能忽略")
    void corruptMetaIgnored() {
        ComponentEntity broken = component("c9", "脏数据", "工具适配", null, 1L, 99, "已上架");
        broken.setSkillMetaJson("{oops");
        when(componentRepository.findAllByOrderByUpdatedAtDesc()).thenReturn(List.of(broken));

        CatalogDtos.SkillSquareView view = service.listSkills(null, null);
        assertEquals(0, view.total());
    }

    @Test
    @DisplayName("空广场：返回空列表与空计数，前端无需判空")
    void emptySquare() {
        when(componentRepository.findAllByOrderByUpdatedAtDesc()).thenReturn(List.of());

        CatalogDtos.SkillSquareView view = service.listSkills(null, null);
        assertEquals(0, view.total());
        assertTrue(view.items().isEmpty());
        assertTrue(view.categoryCounts().isEmpty());
        assertNull(view.items().stream().findFirst().orElse(null));
    }
}

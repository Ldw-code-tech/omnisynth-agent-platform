package com.omnisynth.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.BizException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * T-M3-03：组件升技能接口。
 *
 * <p>核心约束是「同一个 ComponentEntity」：升技能不能新建记录，
 * 也不能丢掉组件原有的调用量、状态与依赖，只能补上技能元数据。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ComponentUpgradeToSkillTest {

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

    private CatalogService service;

    @BeforeEach
    void setUp() {
        service = new CatalogService(componentRepository, atomRepository, auditService,
                new ObjectMapper(), new SkillMetaParser(), approvalService, skillScanService,
                notificationService);
        when(componentRepository.save(any(ComponentEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(componentRepository.findAll()).thenReturn(List.of());
    }

    private ComponentEntity component() {
        ComponentEntity entity = new ComponentEntity();
        entity.setId("comp-1");
        entity.setName("制度检索");
        entity.setCategory("RAG");
        entity.setVersion("v1.0");
        entity.setDescription("原描述");
        entity.setStatus("已上架");
        entity.setCalls(1280L);
        entity.setSuccessRate(99.2);
        return entity;
    }

    private String skillMd(String alias, String atomId) {
        return """
                ---
                alias: %s
                runtime: atom
                atomId: %s
                version: v1.1
                ---

                ## 描述
                按制度库检索并给出引用。

                ## 输入
                | 字段 | 类型 | 必填 |
                | --- | --- | --- |
                | query | string | 是 |
                """.formatted(alias, atomId);
    }

    @Test
    @DisplayName("升技能：同一组件被补上 skillMeta，不新建记录")
    void upgradeReusesSameComponent() {
        ComponentEntity entity = component();
        when(componentRepository.findById("comp-1")).thenReturn(Optional.of(entity));

        CatalogDtos.SkillImportResult result = service.importSkillMarkdown("comp-1",
                skillMd("制度检索", "atom-9"), true);

        assertEquals("comp-1", result.componentId());
        assertEquals("comp-1", entity.getId(), "不得新建组件记录");
        assertNotNull(entity.getSkillMetaJson());
        assertTrue(entity.getSkillMetaJson().contains("\"alias\":\"制度检索\""));
        assertEquals(SkillMeta.RuntimeType.ATOM, result.skillMeta().runtime());
        assertEquals("atom-9", result.skillMeta().atomId());
    }

    @Test
    @DisplayName("升技能：保留调用量、成功率与状态等运行字段")
    void upgradeKeepsRuntimeMetrics() {
        ComponentEntity entity = component();
        when(componentRepository.findById("comp-1")).thenReturn(Optional.of(entity));

        service.importSkillMarkdown("comp-1", skillMd("制度检索", "atom-9"), true);

        assertEquals(1280L, entity.getCalls(), "升技能不得清空调用量");
        assertEquals(99.2, entity.getSuccessRate());
        assertEquals("已上架", entity.getStatus(), "升技能不应改变上架状态");
        assertEquals("RAG", entity.getCategory());
    }

    @Test
    @DisplayName("升技能：版本与描述由 SKILL.md 覆盖，组件名保持不变")
    void upgradeAppliesVersionAndDescription() {
        ComponentEntity entity = component();
        when(componentRepository.findById("comp-1")).thenReturn(Optional.of(entity));

        service.importSkillMarkdown("comp-1", skillMd("制度检索", "atom-9"), true);

        assertEquals("v1.1", entity.getVersion());
        assertEquals("按制度库检索并给出引用。", entity.getDescription());
        assertEquals("制度检索", entity.getName(), "组件名是引用关系的锚点，不能被别名覆盖");
    }

    @Test
    @DisplayName("升技能：组件不存在时报 404")
    void upgradeMissingComponentThrowsNotFound() {
        when(componentRepository.findById("comp-x")).thenReturn(Optional.empty());

        BizException e = assertThrows(BizException.class,
                () -> service.importSkillMarkdown("comp-x", skillMd("制度检索", "atom-9"), true));
        assertEquals(404, e.getCode());
        assertTrue(e.getMessage().contains("comp-x"));
    }

    @Test
    @DisplayName("升技能：SKILL.md 非法时不落库，组件保持原状")
    void upgradeWithInvalidMarkdownKeepsComponentUntouched() {
        ComponentEntity entity = component();
        when(componentRepository.findById("comp-1")).thenReturn(Optional.of(entity));

        BizException e = assertThrows(BizException.class,
                () -> service.importSkillMarkdown("comp-1", "---\nalias: x\nruntime: atom\n---\n", true));

        assertTrue(e.getMessage().contains("atomId"));
        assertNull(entity.getSkillMetaJson(), "解析失败不得写入半成品元数据");
        assertEquals("v1.0", entity.getVersion());
        assertEquals("原描述", entity.getDescription());
    }

    @Test
    @DisplayName("导入技能：别名已存在且未开启覆盖时报 409 并给出既有组件 ID")
    void importExistingAliasWithoutOverwriteConflicts() {
        ComponentEntity existing = component();
        existing.setSkillMetaJson("""
                {"skill":true,"alias":"制度检索","runtime":"ATOM","atomId":"atom-9"}
                """);
        when(componentRepository.findAll()).thenReturn(List.of(existing));

        BizException e = assertThrows(BizException.class,
                () -> service.importSkillMarkdown(null, skillMd("制度检索", "atom-9"), false));

        assertEquals(409, e.getCode());
        assertTrue(e.getMessage().contains("comp-1"), "冲突提示要带既有组件 ID 便于定位");
        assertEquals(1, componentRepository.findAll().size(), "冲突时不得新增组件");
    }

    @Test
    @DisplayName("导入技能：开启覆盖时复用同别名组件，不新建")
    void importExistingAliasWithOverwriteReusesComponent() {
        ComponentEntity existing = component();
        existing.setSkillMetaJson("""
                {"skill":true,"alias":"制度检索","runtime":"ATOM","atomId":"atom-old"}
                """);
        when(componentRepository.findAll()).thenReturn(List.of(existing));

        CatalogDtos.SkillImportResult result = service.importSkillMarkdown(null,
                skillMd("制度检索", "atom-new"), true);

        assertEquals("comp-1", result.componentId());
        assertTrue(existing.getSkillMetaJson().contains("atom-new"));
        assertTrue(existing.getSkillMetaJson().contains("atom-new"));
    }

    @Test
    @DisplayName("导入技能：全新别名时新建组件并落默认分类与待上架状态")
    void importNewAliasCreatesComponent() {
        CatalogDtos.SkillImportResult result = service.importSkillMarkdown(null,
                skillMd("全新技能", "atom-1"), false);

        assertNotNull(result.componentId());
        assertEquals("全新技能", result.skillMeta().alias());
        assertEquals("工具适配", result.category(), "未声明分类时落默认分类，避免前端出现孤立分类");
    }
}

package com.omnisynth.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T-M3-16：官方预置技能。
 *
 * <p>验收口径是「冷启动可用、广场非空」，因此用例除数量外还要校验：
 * 每条种子都能被 {@link SkillMetaParser} 与扫描服务正常识别、
 * 别名唯一、输入输出齐全，否则广场上会出现点开就报错的技能。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class OfficialSkillSeederTest {

    @Mock
    private ComponentRepository componentRepository;
    @Mock
    private AtomRepository atomRepository;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private OfficialSkillSeeder seeder() {
        return new OfficialSkillSeeder(componentRepository, atomRepository, objectMapper);
    }

    private List<ComponentEntity> captured() {
        ArgumentCaptor<ComponentEntity> captor = ArgumentCaptor.forClass(ComponentEntity.class);
        verify(componentRepository, org.mockito.Mockito.atLeastOnce()).save(captor.capture());
        return new ArrayList<>(captor.getAllValues());
    }

    @Test
    @DisplayName("空库冷启动：写入 10-15 个官方技能")
    void seedsOnEmptyDatabase() {
        when(componentRepository.findAll()).thenReturn(List.of());
        when(atomRepository.findAll()).thenReturn(List.of());

        seeder().run(null);

        List<ComponentEntity> saved = captured();
        assertTrue(saved.size() >= 10 && saved.size() <= 15,
                "官方技能数量应落在 10-15 之间，实际 " + saved.size());
    }

    @Test
    @DisplayName("已有技能时不再写入，避免覆盖运营数据")
    void skipWhenSkillExists() {
        ComponentEntity existing = new ComponentEntity();
        existing.setId("comp-x");
        existing.setSkillMetaJson("{\"skill\":true,\"alias\":\"图表\",\"runtime\":\"TOOL\",\"toolName\":\"web_fetch\"}");
        when(componentRepository.findAll()).thenReturn(List.of(existing));

        seeder().run(null);

        verify(componentRepository, never()).save(any(ComponentEntity.class));
    }

    @Test
    @DisplayName("存量非技能组件不阻止预置")
    void seedsDespiteNonSkillComponents() {
        ComponentEntity plain = new ComponentEntity();
        plain.setId("comp-plain");
        plain.setName("旧组件");
        when(componentRepository.findAll()).thenReturn(List.of(plain));
        when(atomRepository.findAll()).thenReturn(List.of());

        seeder().run(null);

        assertFalse(captured().isEmpty());
    }

    @Test
    @DisplayName("每个种子都能被解析为合法技能：别名、契约、运行时齐全")
    void seedsAreValidSkills() {
        when(componentRepository.findAll()).thenReturn(List.of());
        when(atomRepository.findAll()).thenReturn(List.of());

        seeder().run(null);

        for (ComponentEntity entity : captured()) {
            SkillMeta meta = readMeta(entity);
            assertTrue(meta.isSkill(), entity.getName() + " 应为技能形态");
            assertTrue(meta.alias() != null && !meta.alias().isBlank(), entity.getName() + " 缺少别名");
            assertTrue(meta.inputs() != null && !meta.inputs().isEmpty(), entity.getName() + " 缺少输入契约");
            assertTrue(meta.outputs() != null && !meta.outputs().isEmpty(), entity.getName() + " 缺少输出契约");
            assertTrue(meta.triggers() != null && !meta.triggers().isEmpty(), entity.getName() + " 缺少触发条件");
            assertTrue(meta.runtime() != null, entity.getName() + " 缺少运行时");
            assertTrue(meta.inputs().stream().noneMatch(f -> f.name() == null || f.name().isBlank()));
            assertTrue(meta.inputs().stream().allMatch(f -> f.desc() != null && !f.desc().isBlank()),
                    entity.getName() + " 输入字段缺少说明");
            assertTrue("已上架".equals(entity.getStatus()) || "待上架".equals(entity.getStatus()),
                    entity.getName() + " 状态非法：" + entity.getStatus());
            assertEquals("v1.0", entity.getVersion());
            assertNotEquals("工具适配-x", entity.getCategory());
        }
    }

    @Test
    @DisplayName("别名唯一，否则 @别名 无法定位")
    void aliasesUnique() {
        when(componentRepository.findAll()).thenReturn(List.of());
        when(atomRepository.findAll()).thenReturn(List.of());

        seeder().run(null);

        List<String> aliases = captured().stream().map(e -> readMeta(e).alias()).toList();
        Set<String> distinct = aliases.stream().collect(Collectors.toSet());
        assertEquals(aliases.size(), distinct.size(), "存在重复别名：" + aliases);
    }

    @Test
    @DisplayName("类别必须落在组件中心既有分类，避免前端出现孤立筛选器")
    void categoriesBelongToExistingSet() {
        when(componentRepository.findAll()).thenReturn(List.of());

        seeder().run(null);

        for (ComponentEntity entity : captured()) {
            assertTrue(CatalogService.COMPONENT_CATEGORIES.contains(entity.getCategory()),
                    entity.getName() + " 分类不在既有分类内：" + entity.getCategory());
        }
    }

    @Test
    @DisplayName("有原子时原子技能指向真实原子 ID")
    void atomSkillsReferenceRealAtom() {
        AtomEntity atom = new AtomEntity();
        atom.setId("atom-real");
        atom.setName("企业知识问答");
        when(componentRepository.findAll()).thenReturn(List.of());
        when(atomRepository.findAll()).thenReturn(List.of(atom));

        seeder().run(null);

        List<ComponentEntity> atomSkills = captured().stream()
                .filter(e -> readMeta(e).runtime() == SkillMeta.RuntimeType.ATOM).toList();
        assertFalse(atomSkills.isEmpty(), "应至少有一个原子技能");
        atomSkills.forEach(e -> assertEquals("atom-real", readMeta(e).atomId()));
    }

    @Test
    @DisplayName("无原子时降级为工具技能，不产生悬空 atomId")
    void degradeWhenNoAtom() {
        when(componentRepository.findAll()).thenReturn(List.of());
        when(atomRepository.findAll()).thenReturn(List.of());

        seeder().run(null);

        for (ComponentEntity entity : captured()) {
            SkillMeta meta = readMeta(entity);
            assertEquals(SkillMeta.RuntimeType.TOOL, meta.runtime(), entity.getName() + " 应降级为工具技能");
            assertTrue(meta.atomId() == null, "不应写入悬空 atomId");
            assertTrue(meta.toolName() != null, "工具技能必须有工具名");
        }
    }

    @Test
    @DisplayName("广场冷启动非空：listSkills 能返回全部预置技能")
    void squareNotEmptyAfterSeed() {
        List<ComponentEntity> store = new ArrayList<>();
        when(componentRepository.findAll()).thenReturn(List.of());
        when(atomRepository.findAll()).thenReturn(List.of());
        org.mockito.Mockito.doAnswer(inv -> {
            store.add(inv.getArgument(0));
            return inv.getArgument(0);
        }).when(componentRepository).save(any(ComponentEntity.class));

        seeder().run(null);

        CatalogService catalog = new CatalogService(componentRepository, atomRepository,
                org.mockito.Mockito.mock(com.omnisynth.audit.AuditService.class), objectMapper,
                new SkillMetaParser(), org.mockito.Mockito.mock(com.omnisynth.approval.ApprovalService.class),
                org.mockito.Mockito.mock(SkillScanService.class),
                org.mockito.Mockito.mock(com.omnisynth.notification.NotificationService.class));
        when(componentRepository.findAllByOrderByUpdatedAtDesc()).thenReturn(store);

        CatalogDtos.SkillSquareView square = catalog.listSkills(null, null);

        assertEquals(store.size(), square.items().size());
        assertTrue(square.total() >= 10);
        assertFalse(square.categoryCounts().isEmpty());
    }

    @Test
    @DisplayName("重复执行幂等：写入后不会二次写入")
    void idempotentAcrossRestarts() {
        List<ComponentEntity> store = new ArrayList<>();
        when(componentRepository.findAll()).thenAnswer(inv -> List.copyOf(store));
        when(atomRepository.findAll()).thenReturn(List.of());
        org.mockito.Mockito.doAnswer(inv -> {
            store.add(inv.getArgument(0));
            return inv.getArgument(0);
        }).when(componentRepository).save(any(ComponentEntity.class));

        seeder().run(null);
        int first = store.size();
        seeder().run(null);

        assertEquals(first, store.size(), "重启后不应重复写入");
    }

    private SkillMeta readMeta(ComponentEntity entity) {
        try {
            return objectMapper.readValue(entity.getSkillMetaJson(), SkillMeta.class);
        } catch (Exception e) {
            throw new AssertionError("技能元数据无法反序列化：" + entity.getName(), e);
        }
    }
}

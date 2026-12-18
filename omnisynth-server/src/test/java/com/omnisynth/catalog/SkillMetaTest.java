package com.omnisynth.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.BizException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T-M3-01 / T-M3-02：组件升技能的元数据存储与校验。
 *
 * <p>覆盖三类路径：</p>
 * <ul>
 *   <li>存量兼容：不带 skillMeta 的组件仍是普通组件，零迁移；</li>
 *   <li>技能形态：合法元数据可存取，且 @别名、运行时目标、字段 Schema 被完整保留；</li>
 *   <li>越权/异常：alias 非法、运行时目标缺失、字段重名均给出字段级错误。</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SkillMetaTest {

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
    }

    /* ============================ 存量兼容 ============================ */

    @Test
    @DisplayName("存量组件：不带 skillMeta 时保持普通组件，不写任何技能字段")
    void legacyComponentStaysPlainWhenNoSkillMeta() {
        ComponentEntity legacy = new ComponentEntity();
        legacy.setId("c-1");
        legacy.setName("旧组件");
        legacy.setCategory("RAG");
        legacy.setStatus("已上架");
        when(componentRepository.findById("c-1")).thenReturn(Optional.of(legacy));

        CatalogDtos.ComponentView view = service.updateComponent("c-1",
                request("旧组件", "RAG", null));

        assertNull(view.skillMeta(), "未传技能元数据时不应产生技能形态");
        assertFalse(view.skill());
        verify(componentRepository).save(legacy);
    }

    @Test
    @DisplayName("存量组件：只改描述不会误清空已有技能配置")
    void partialUpdateKeepsExistingSkillMeta() {
        ComponentEntity entity = new ComponentEntity();
        entity.setId("c-2");
        entity.setName("图表技能");
        entity.setCategory("工具适配");
        entity.setStatus("待上架");
        entity.setSkillMetaJson(new ObjectMapper().valueToTree(atomSkill("图表", "atom-1")).toString());
        when(componentRepository.findById("c-2")).thenReturn(Optional.of(entity));

        // 模拟前端只提交基础字段（skillMeta 为 null）
        CatalogDtos.ComponentView view = service.updateComponent("c-2",
                request("图表技能", "工具适配", null));

        assertNotNull(view.skillMeta(), "只改描述不应丢失技能形态");
        assertTrue(view.skill());
        assertEquals("图表", view.skillMeta().alias());
    }

    /* ============================ 技能形态 ============================ */

    @Test
    @DisplayName("原子技能：完整元数据可写入并原样读回")
    void atomSkillRoundTrip() {
        ComponentEntity entity = new ComponentEntity();
        entity.setId("c-3");
        entity.setName("图表生成");
        entity.setCategory("工具适配");
        entity.setStatus("待上架");
        when(componentRepository.findById("c-3")).thenReturn(Optional.of(entity));

        SkillMeta meta = new SkillMeta(true, "图表", List.of("画个柱状图", "生成折线图"),
                "传入数据即输出图表链接",
                List.of(new SkillMeta.SkillField("data", "array", true, "数据数组", "[1,2,3]")),
                List.of(new SkillMeta.SkillField("url", "string", true, "图片地址", "https://x/y.png")),
                SkillMeta.RuntimeType.ATOM, "atom-1", null, null, List.of());

        CatalogDtos.ComponentView view = service.updateComponent("c-3",
                request("图表生成", "工具适配", meta));

        assertTrue(view.skill());
        assertEquals("图表", view.skillMeta().alias());
        assertEquals(2, view.skillMeta().triggers().size());
        assertEquals("data", view.skillMeta().inputs().get(0).name());
        assertEquals("url", view.skillMeta().outputs().get(0).name());
        assertEquals(SkillMeta.RuntimeType.ATOM, view.skillMeta().runtime());
        assertEquals("atom-1", view.skillMeta().atomId());
    }

    @Test
    @DisplayName("技能降级：显式 skill=false 可退回普通组件")
    void skillCanBeDowngradedExplicitly() {
        ComponentEntity entity = new ComponentEntity();
        entity.setId("c-4");
        entity.setName("原技能");
        entity.setCategory("工具适配");
        entity.setStatus("待上架");
        when(componentRepository.findById("c-4")).thenReturn(Optional.of(entity));

        SkillMeta off = new SkillMeta(false, null, null, null, null, null, null, null, null, null, null);
        CatalogDtos.ComponentView view = service.updateComponent("c-4",
                request("原技能", "工具适配", off));

        assertFalse(view.skill(), "显式关闭后应按普通组件呈现");
    }

    @Test
    @DisplayName("脏 JSON：技能元数据解析失败时降级为普通组件，不让列表整体 500")
    void corruptedMetaDegradesToPlainComponent() {
        ComponentEntity entity = new ComponentEntity();
        entity.setId("c-5");
        entity.setName("坏数据");
        entity.setCategory("工具适配");
        entity.setStatus("已上架");
        entity.setSkillMetaJson("{ 这不是合法 JSON");
        when(componentRepository.findById("c-5")).thenReturn(Optional.of(entity));

        CatalogDtos.ComponentView view = service.updateComponent("c-5",
                request("坏数据", "工具适配", null));

        assertNull(view.skillMeta());
        assertFalse(view.skill());
    }

    /* ============================ 校验失败（字段级错误） ============================ */

    @Test
    @DisplayName("alias 缺失：提示必须设置 @别名")
    void rejectSkillWithoutAlias() {
        BizException e = assertThrows(BizException.class,
                () -> SkillMetaValidator.validate(new SkillMeta(true, "  ", null, null, null, null,
                        SkillMeta.RuntimeType.TOOL, null, null, "web_fetch", null)));
        assertTrue(e.getMessage().contains("alias"), "错误信息须指向字段 alias");
        assertEquals(400, e.getCode());
    }

    @Test
    @DisplayName("alias 含 @ 与空格：按格式规则拒绝")
    void rejectIllegalAlias() {
        BizException e = assertThrows(BizException.class,
                () -> SkillMetaValidator.validate(new SkillMeta(true, "@我的 技能", null, null, null, null,
                        SkillMeta.RuntimeType.TOOL, null, null, "web_fetch", null)));
        assertTrue(e.getMessage().contains("alias"));
    }

    @Test
    @DisplayName("运行时目标缺失：原子缺 atomId 被拒")
    void rejectAtomRuntimeWithoutAtomId() {
        BizException e = assertThrows(BizException.class,
                () -> SkillMetaValidator.validate(new SkillMeta(true, "图表", null, null, null, null,
                        SkillMeta.RuntimeType.ATOM, null, null, null, null)));
        assertTrue(e.getMessage().contains("atomId"));
    }

    @Test
    @DisplayName("运行时类型缺失：被拒且提示可选值")
    void rejectMissingRuntime() {
        BizException e = assertThrows(BizException.class,
                () -> SkillMetaValidator.validate(new SkillMeta(true, "图表", null, null, null, null,
                        null, null, null, null, null)));
        assertTrue(e.getMessage().contains("runtime"));
    }

    @Test
    @DisplayName("字段重名与非法类型：一次性列出全部问题")
    void collectAllFieldErrorsAtOnce() {
        List<SkillMeta.SkillField> inputs = List.of(
                new SkillMeta.SkillField("data", "json", true, "非法类型", null),
                new SkillMeta.SkillField("data", "string", false, "重名", null),
                new SkillMeta.SkillField("1bad", "string", false, "非法字段名", null));
        BizException e = assertThrows(BizException.class,
                () -> SkillMetaValidator.validate(new SkillMeta(true, "图表", null, null, inputs, null,
                        SkillMeta.RuntimeType.TOOL, null, null, "web_fetch", null)));
        String msg = e.getMessage();
        assertTrue(msg.contains("inputs[0].type"), "应指出非法类型的下标");
        assertTrue(msg.contains("inputs[1].name"), "应指出重名字段的下标");
        assertTrue(msg.contains("inputs[2].name"), "应指出非法字段名的下标");
    }

    @Test
    @DisplayName("普通组件：非技能形态不触发技能相关校验")
    void plainComponentSkipsSkillValidation() {
        // runtime 为空、alias 为空，但不是技能形态，应放行
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(
                () -> SkillMetaValidator.validate(new SkillMeta(false, null, null, null, null, null,
                        null, null, null, null, null)));
    }

    /* ============================ 保存链路 ============================ */

    @Test
    @DisplayName("创建技能：保存时写入 skill_meta_json 列")
    void createSkillPersistsJsonColumn() {
        when(componentRepository.existsByName(any())).thenReturn(false);
        service.createComponent(request("新技能", "工具适配", atomSkill("新技能", "atom-9")));

        ArgumentCaptor<ComponentEntity> captor = ArgumentCaptor.forClass(ComponentEntity.class);
        verify(componentRepository).save(captor.capture());
        String json = captor.getValue().getSkillMetaJson();
        assertNotNull(json, "技能形态必须落库到 skill_meta_json");
        assertTrue(json.contains("atom-9"));
    }

    @Test
    @DisplayName("创建普通组件：不写 skill_meta_json，避免脏数据")
    void createPlainComponentLeavesJsonNull() {
        when(componentRepository.existsByName(any())).thenReturn(false);
        service.createComponent(request("普通组件", "RAG", null));

        ArgumentCaptor<ComponentEntity> captor = ArgumentCaptor.forClass(ComponentEntity.class);
        verify(componentRepository).save(captor.capture());
        assertNull(captor.getValue().getSkillMetaJson());
    }

    /* ============================ 辅助 ============================ */

    private static SkillMeta atomSkill(String alias, String atomId) {
        return new SkillMeta(true, alias, List.of("触发"), "用法", List.of(), List.of(),
                SkillMeta.RuntimeType.ATOM, atomId, null, null, List.of());
    }

    private static CatalogDtos.ComponentRequest request(String name, String category, SkillMeta meta) {
        return new CatalogDtos.ComponentRequest(name, category, "v1.0", "描述",
                List.of(), "待上架", null, null, meta);
    }
}

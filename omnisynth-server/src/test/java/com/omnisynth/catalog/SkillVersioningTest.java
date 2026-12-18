package com.omnisynth.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T-M3-14：技能版本化与更新通知。
 *
 * <p>验收口径是「版本变更触发通知」，因此用例重点区分两类修改：
 * 契约/运行时/触发条件变化算定义变更（进版本 + 通知），
 * 纯描述调整不进版本也不打扰用户。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SkillVersioningTest {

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
    private ComponentEntity skill;

    @BeforeEach
    void setUp() {
        service = new CatalogService(componentRepository, atomRepository, auditService,
                objectMapper, new SkillMetaParser(), approvalService, skillScanService, notificationService);
        skill = new ComponentEntity();
        skill.setId("comp-1");
        skill.setName("图表生成");
        skill.setCategory("工具适配");
        skill.setVersion("v1.0");
        skill.setDescription("根据数据画图表");
        skill.setStatus("已上架");
        when(componentRepository.findById("comp-1")).thenReturn(Optional.of(skill));
        when(componentRepository.findAll()).thenReturn(List.of(skill));
        ActorContext.set("alice");
    }

    @AfterEach
    void tearDown() {
        ActorContext.clear();
    }

    private static String md(String alias, String runtimeKey, String targetKey, String target,
                             String inputField) {
        return """
                ---
                alias: %s
                version: v1.0
                runtime: %s
                %s: %s
                ---

                ## 描述
                根据数据画图表

                ## 输入
                | 字段 | 类型 | 必填 | 说明 | 示例 |
                | --- | --- | --- | --- | --- |
                | %s | string | 是 | 问题 | 画个饼图 |
                """.formatted(alias, runtimeKey, targetKey, target, inputField);
    }

    @Test
    @DisplayName("首次升为技能：沿用 SKILL.md 版本，不进位也不发通知")
    void firstImportNoBump() {
        service.importSkillMarkdown("comp-1", md("图表", "atom", "atomId", "atom-1", "query"), true);

        assertEquals("v1.0", skill.getVersion());
        verify(notificationService, never()).notify(anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("输入契约变化：版本进位并通知已添加用户")
    void contractChangeBumpsAndNotifies() {
        service.importSkillMarkdown("comp-1", md("图表", "atom", "atomId", "atom-1", "query"), true);
        when(auditService.recentActorsOf(eq("图表生成"), eq("技能")))
                .thenReturn(new LinkedHashSet<>(Set.of("bob", "alice")));

        service.importSkillMarkdown("comp-1", md("图表", "atom", "atomId", "atom-1", "question"), true);

        assertEquals("v1.1", skill.getVersion());
        verify(notificationService).notify(eq("bob"), eq("技能已更新：图表生成"),
                anyString(), anyString(), anyString(), eq("comp-1"));
        verify(notificationService, never()).notify(eq("alice"), anyString(), anyString(),
                anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("运行时目标变化：版本进位并通知")
    void runtimeTargetChangeBumps() {
        service.importSkillMarkdown("comp-1", md("图表", "atom", "atomId", "atom-1", "query"), true);

        service.importSkillMarkdown("comp-1", md("图表", "atom", "atomId", "atom-2", "query"), true);

        assertEquals("v1.1", skill.getVersion());
    }

    @Test
    @DisplayName("仅描述变化：不进版本、不发通知")
    void descriptionOnlyNoBump() {
        service.importSkillMarkdown("comp-1", md("图表", "atom", "atomId", "atom-1", "query"), true);

        service.importSkillMarkdown("comp-1", md("图表", "atom", "atomId", "atom-1", "query")
                .replace("根据数据画图表", "根据数据画各种图表"), true);

        assertEquals("v1.0", skill.getVersion(), "描述微调不应刷新版本号");
        verify(notificationService, never()).notify(anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("连续两次契约变更：版本逐次进位")
    void consecutiveBumps() {
        service.importSkillMarkdown("comp-1", md("图表", "atom", "atomId", "atom-1", "query"), true);
        when(auditService.recentActorsOf(anyString(), anyString()))
                .thenReturn(new LinkedHashSet<>(Set.of("bob")));
        service.importSkillMarkdown("comp-1", md("图表", "atom", "atomId", "atom-2", "query"), true);

        assertEquals("v1.1", skill.getVersion());
        service.importSkillMarkdown("comp-1", md("图表", "atom", "atomId", "atom-3", "query"), true);
        assertEquals("v1.2", skill.getVersion());
        verify(notificationService, times(2)).notify(anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("通知文案包含新旧版本与兼容提示")
    void notificationContent() {
        service.importSkillMarkdown("comp-1", md("图表", "atom", "atomId", "atom-1", "query"), true);
        when(auditService.recentActorsOf(anyString(), anyString()))
                .thenReturn(new LinkedHashSet<>(Set.of("bob")));
        org.mockito.ArgumentCaptor<String> content = org.mockito.ArgumentCaptor.forClass(String.class);

        service.importSkillMarkdown("comp-1", md("图表", "atom", "atomId", "atom-2", "query"), true);

        verify(notificationService).notify(eq("bob"), anyString(), content.capture(),
                anyString(), anyString(), anyString());
        assertTrue(content.getValue().contains("v1.0"));
        assertTrue(content.getValue().contains("v1.1"));
        assertTrue(content.getValue().contains("兼容"));
    }

    @Test
    @DisplayName("三版本号格式：补丁位进位")
    void patchVersionBump() {
        service.importSkillMarkdown("comp-1", md("图表", "atom", "atomId", "atom-1", "query"), true);
        // 导入完成后由平台接管版本号，这里直接模拟历史已存在的 v2.3.4
        skill.setVersion("v2.3.4");

        service.importSkillMarkdown("comp-1", md("图表", "atom", "atomId", "atom-9", "query"), true);

        assertEquals("v2.3.5", skill.getVersion());
    }

    @Test
    @DisplayName("已存在技能不因 SKILL.md 里的旧版本号回退")
    void documentVersionDoesNotRollback() {
        service.importSkillMarkdown("comp-1", md("图表", "atom", "atomId", "atom-1", "query"), true);
        service.importSkillMarkdown("comp-1", md("图表", "atom", "atomId", "atom-2", "query"), true);
        assertEquals("v1.1", skill.getVersion());

        // 文档里仍写着 version: v1.0，再次导入不得把版本打回 v1.0
        service.importSkillMarkdown("comp-1", md("图表", "atom", "atomId", "atom-3", "query"), true);

        assertEquals("v1.2", skill.getVersion());
    }
}

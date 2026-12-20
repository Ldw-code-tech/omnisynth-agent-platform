package com.omnisynth.prompt;

import com.omnisynth.approval.ApprovalService;
import com.omnisynth.audit.AuditService;
import com.omnisynth.catalog.SkillExecutionService;
import com.omnisynth.common.BizException;
import com.omnisynth.common.TenantScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 专家体系：别名唯一、上架审批、导出导入、人设拼装 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ExpertServiceTest {

    @Mock
    private ExpertRepository expertRepository;
    @Mock
    private PromptTemplateService templateService;
    @Mock
    private SkillExecutionService skillExecutionService;
    @Mock
    private TenantScope tenantScope;
    @Mock
    private AuditService auditService;
    @Mock
    private ApprovalService approvalService;

    private ExpertService service;

    @BeforeEach
    void setUp() {
        service = new ExpertService(expertRepository, templateService, skillExecutionService, tenantScope,
                auditService, approvalService);
        when(tenantScope.currentTenantId()).thenReturn("t-1");
        when(expertRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(expertRepository.findByTenantIdOrderByUsageCountDescUpdatedAtDesc(anyString()))
                .thenReturn(new ArrayList<>());
        when(expertRepository.findByTenantIdAndStatusOrderByUsageCountDescUpdatedAtDesc(anyString(), anyString()))
                .thenReturn(new ArrayList<>());
        when(expertRepository.findFirstByTenantIdAndAlias(anyString(), anyString())).thenReturn(Optional.empty());
        when(templateService.resolveRef(any())).thenReturn(null);
    }

    @Test
    void createNormalizesAliasAndDefaultsToDraft() {
        Map<String, Object> view = service.create("财务分析师", "@财务", null, null, "看报表",
                "先看现金流", "1. 取数\n2. 分析", "sql", "chart", null, null);
        assertEquals("财务", view.get("alias"));
        assertEquals("草稿", view.get("status"));
        assertEquals("通用", view.get("category"));
        assertEquals(List.of("sql"), view.get("tools"));
    }

    @Test
    void createRejectsDuplicateAlias() {
        ExpertEntity other = expert("ex-9", "另一位", "财务", "已发布");
        when(expertRepository.findFirstByTenantIdAndAlias("t-1", "财务")).thenReturn(Optional.of(other));
        BizException ex = assertThrows(BizException.class,
                () -> service.create("财务分析师", "财务", null, null, null, null, null, null, null, null, null));
        assertEquals(409, ex.getCode());
        assertTrue(ex.getMessage().contains("另一位"));
    }

    @Test
    void createRejectsAliasWithSpace() {
        BizException ex = assertThrows(BizException.class,
                () -> service.create("专家", "财 务", null, null, null, null, null, null, null, null, null));
        assertEquals(400, ex.getCode());
    }

    @Test
    void createRejectsBlankName() {
        assertThrows(BizException.class,
                () -> service.create("  ", null, null, null, null, null, null, null, null, null, null));
    }

    @Test
    void submitRequiresMethodology() {
        when(expertRepository.findByIdAndTenantId("ex-1", "t-1"))
                .thenReturn(Optional.of(expert("ex-1", "空专家", "空", "草稿")));
        BizException ex = assertThrows(BizException.class, () -> service.submit("ex-1"));
        assertEquals(400, ex.getCode());
        assertTrue(ex.getMessage().contains("方法论"));
    }

    @Test
    void submitCreatesExpertApproval() {
        ExpertEntity entity = expert("ex-1", "财务分析师", "财务", "草稿");
        entity.setMethodology("先看现金流");
        when(expertRepository.findByIdAndTenantId("ex-1", "t-1")).thenReturn(Optional.of(entity));

        Map<String, Object> view = service.submit("ex-1");
        assertEquals("待审批", view.get("status"));
        verify(approvalService).createRequest(eq("EXPERT"), eq("ex-1"), eq("财务分析师"), eq("v1.0"), anyString());
    }

    @Test
    void deleteRejectsBuiltin() {
        ExpertEntity builtin = expert("ex-1", "内置", "内", "草稿");
        builtin.setBuiltin(true);
        when(expertRepository.findByIdAndTenantId("ex-1", "t-1")).thenReturn(Optional.of(builtin));
        BizException ex = assertThrows(BizException.class, () -> service.delete("ex-1"));
        assertEquals(409, ex.getCode());
        verify(expertRepository, never()).delete(any());
    }

    @Test
    void deleteRejectsPublished() {
        when(expertRepository.findByIdAndTenantId("ex-1", "t-1"))
                .thenReturn(Optional.of(expert("ex-1", "已上架", "上", "已发布")));
        BizException ex = assertThrows(BizException.class, () -> service.delete("ex-1"));
        assertEquals(409, ex.getCode());
    }

    @Test
    void systemPromptOrdersIdentityThenMethodologyThenSop() {
        ExpertEntity entity = expert("ex-1", "财务分析师", "财务", "已发布");
        entity.setDescription("看财务");
        entity.setMethodology("先看现金流");
        entity.setSop("1. 取数");
        entity.setSkills("chart,sql");
        entity.setTools("计算器");
        String prompt = service.systemPromptOf(entity);

        int identity = prompt.indexOf("财务分析师");
        int methodology = prompt.indexOf("【方法论】");
        int sop = prompt.indexOf("【标准步骤】");
        int skills = prompt.indexOf("【可用技能】");
        int tools = prompt.indexOf("【可用工具】");
        assertTrue(identity >= 0 && methodology > identity);
        assertTrue(sop > methodology);
        assertTrue(skills > sop);
        assertTrue(tools > skills);
        assertTrue(prompt.contains("chart、sql"));
    }

    @Test
    void systemPromptSkipsUnpublishedTemplate() {
        ExpertEntity entity = expert("ex-1", "专家", "专", "已发布");
        entity.setPromptTemplateId("pt-1");
        PromptTemplateEntity draft = new PromptTemplateEntity();
        draft.setId("pt-1");
        draft.setStatus("草稿");
        draft.setContent("草稿正文");
        when(templateService.resolveRef("pt-1")).thenReturn(draft);
        assertFalse(service.systemPromptOf(entity).contains("草稿正文"));
    }

    @Test
    void systemPromptOfNullReturnsEmpty() {
        assertEquals("", service.systemPromptOf(null));
    }

    @Test
    void exportPackageUsesTemplateName() {
        ExpertEntity entity = expert("ex-1", "财务分析师", "财务", "已发布");
        entity.setSkills("chart,sql");
        entity.setPromptTemplateId("pt-1");
        PromptTemplateEntity template = new PromptTemplateEntity();
        template.setId("pt-1");
        template.setName("财务模板");
        when(templateService.resolveRef("pt-1")).thenReturn(template);
        when(expertRepository.findByIdAndTenantId("ex-1", "t-1")).thenReturn(Optional.of(entity));

        Map<String, Object> pack = service.exportPackage("ex-1");
        assertEquals("omnisynth-expert-v1", pack.get("format"));
        assertEquals("财务模板", pack.get("promptTemplate"));
        assertEquals(List.of("chart", "sql"), pack.get("skills"));
    }

    @Test
    void importPackageRejectsUnknownFormat() {
        Map<String, Object> pack = new LinkedHashMap<>();
        pack.put("format", "other");
        pack.put("name", "专家");
        BizException ex = assertThrows(BizException.class, () -> service.importPackage(pack));
        assertEquals(400, ex.getCode());
    }

    @Test
    void importPackageCreatesExpert() {
        Map<String, Object> pack = new LinkedHashMap<>();
        pack.put("format", "omnisynth-expert-v1");
        pack.put("name", "法务专家");
        pack.put("alias", "法务");
        pack.put("tools", List.of("检索"));
        Map<String, Object> view = service.importPackage(pack);
        assertEquals("法务", view.get("alias"));
        assertEquals("草稿", view.get("status"));
    }

    @Test
    void listSquareOnlyPublished() {
        ExpertEntity published = expert("ex-1", "已上架", "上", "已发布");
        when(expertRepository.findByTenantIdAndStatusOrderByUsageCountDescUpdatedAtDesc("t-1", "已发布"))
                .thenReturn(List.of(published));
        assertEquals(1, service.list("square", null, null).size());
        assertEquals(0, service.list("square", "不存在", null).size());
    }

    @Test
    void touchIncrementsUsage() {
        ExpertEntity entity = expert("ex-1", "专家", "专", "已发布");
        when(expertRepository.findByIdAndTenantId("ex-1", "t-1")).thenReturn(Optional.of(entity));
        service.touch("ex-1");
        assertEquals(1, entity.getUsageCount());
    }

    @Test
    void findByAliasFallsBackToName() {
        ExpertEntity entity = expert("ex-1", "财务分析师", "财务", "已发布");
        when(expertRepository.findFirstByTenantIdAndAlias("t-1", "财务分析师")).thenReturn(Optional.empty());
        when(expertRepository.findFirstByTenantIdAndName("t-1", "财务分析师")).thenReturn(Optional.of(entity));
        assertEquals(entity, service.findByAlias("财务分析师"));
        assertNull(service.findByAlias("  "));
    }

    @Test
    void detailRejectsUnknown() {
        when(expertRepository.findByIdAndTenantId("ex-x", "t-1")).thenReturn(Optional.empty());
        BizException ex = assertThrows(BizException.class, () -> service.detail("ex-x"));
        assertEquals(404, ex.getCode());
    }

    private ExpertEntity expert(String id, String name, String alias, String status) {
        ExpertEntity entity = new ExpertEntity();
        entity.setId(id);
        entity.setTenantId("t-1");
        entity.setName(name);
        entity.setAlias(alias);
        entity.setStatus(status);
        entity.setCategory("通用");
        return entity;
    }
}

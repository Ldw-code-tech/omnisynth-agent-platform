package com.omnisynth.prompt;

import com.omnisynth.approval.ApprovalService;
import com.omnisynth.audit.AuditService;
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
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 提示词模板库：CRUD、版本、上架流转、插值 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PromptTemplateServiceTest {

    @Mock
    private PromptTemplateRepository templateRepository;
    @Mock
    private PromptTemplateVersionRepository versionRepository;
    @Mock
    private TenantScope tenantScope;
    @Mock
    private AuditService auditService;
    @Mock
    private ApprovalService approvalService;

    private PromptTemplateService service;

    @BeforeEach
    void setUp() {
        service = new PromptTemplateService(templateRepository, versionRepository, tenantScope,
                auditService, approvalService);
        when(tenantScope.currentTenantId()).thenReturn("t-1");
        when(templateRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(versionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(templateRepository.findByTenantIdOrderByUpdatedAtDesc(anyString())).thenReturn(new ArrayList<>());
        when(templateRepository.findFirstByTenantIdAndName(anyString(), anyString())).thenReturn(Optional.empty());
    }

    @Test
    void createSavesDraftAndFirstVersion() {
        Map<String, Object> view = service.create("周报模板", "写作", "周报用", "本周做了{{事}}",
                "事", null, null, false);
        assertEquals("草稿", view.get("status"));
        assertEquals("v1.0", view.get("version"));
        assertEquals(List.of("事"), view.get("variables"));
        verify(versionRepository).save(any(PromptTemplateVersionEntity.class));
        verify(auditService).success(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void createRejectsDuplicateName() {
        when(templateRepository.findFirstByTenantIdAndName("t-1", "重名"))
                .thenReturn(Optional.of(new PromptTemplateEntity()));
        BizException ex = assertThrows(BizException.class,
                () -> service.create("重名", null, null, "正文", null, null, null, false));
        assertEquals(409, ex.getCode());
    }

    @Test
    void createRejectsBlankContent() {
        BizException ex = assertThrows(BizException.class,
                () -> service.create("名字", null, null, "   ", null, null, null, false));
        assertEquals(400, ex.getCode());
    }

    @Test
    void createRejectsUndeclaredVariable() {
        BizException ex = assertThrows(BizException.class,
                () -> service.create("名字", null, null, "{{未声明}}", "已声明", null, null, false));
        assertEquals(400, ex.getCode());
        assertTrue(ex.getMessage().contains("未声明"));
    }

    @Test
    void updateContentBumpsVersionAndKeepsDraftStatus() {
        PromptTemplateEntity existing = template("pt-1", "模板", "已发布", "v1.0", "{{a}}");
        when(templateRepository.findByIdAndTenantId("pt-1", "t-1")).thenReturn(Optional.of(existing));

        Map<String, Object> view = service.update("pt-1", null, null, null, "{{a}} 新内容", null,
                null, null, null, "调整措辞");
        assertEquals("v1.1", view.get("version"));
        // 正文变了 → 退回草稿，避免未审内容继续被引用
        assertEquals("草稿", view.get("status"));
    }

    @Test
    void updateMetaOnlyDoesNotBumpVersion() {
        PromptTemplateEntity existing = template("pt-1", "模板", "已发布", "v1.0", "{{a}}");
        when(templateRepository.findByIdAndTenantId("pt-1", "t-1")).thenReturn(Optional.of(existing));

        Map<String, Object> view = service.update("pt-1", null, "分析", "新描述", null, null,
                null, null, null, null);
        assertEquals("v1.0", view.get("version"));
        assertEquals("已发布", view.get("status"));
        assertEquals("分析", view.get("category"));
    }

    @Test
    void deleteRejectsPublishedTemplate() {
        when(templateRepository.findByIdAndTenantId("pt-1", "t-1"))
                .thenReturn(Optional.of(template("pt-1", "模板", "已发布", "v1.0", "x")));
        BizException ex = assertThrows(BizException.class, () -> service.delete("pt-1"));
        assertEquals(409, ex.getCode());
        verify(templateRepository, never()).delete(any());
    }

    @Test
    void deleteDraftRemovesVersions() {
        PromptTemplateEntity draft = template("pt-1", "模板", "草稿", "v1.0", "x");
        when(templateRepository.findByIdAndTenantId("pt-1", "t-1")).thenReturn(Optional.of(draft));
        service.delete("pt-1");
        verify(versionRepository).deleteByTemplateId("pt-1");
        verify(templateRepository).delete(draft);
    }

    @Test
    void submitCreatesApprovalAndMarksPending() {
        when(templateRepository.findByIdAndTenantId("pt-1", "t-1"))
                .thenReturn(Optional.of(template("pt-1", "模板", "草稿", "v1.0", "x")));
        Map<String, Object> view = service.submit("pt-1");
        assertEquals("待审批", view.get("status"));
        verify(approvalService).createRequest(eq("PROMPT"), eq("pt-1"), anyString(), eq("v1.0"), anyString());
    }

    @Test
    void submitRejectsNonDraft() {
        when(templateRepository.findByIdAndTenantId("pt-1", "t-1"))
                .thenReturn(Optional.of(template("pt-1", "模板", "已发布", "v1.0", "x")));
        BizException ex = assertThrows(BizException.class, () -> service.submit("pt-1"));
        assertEquals(409, ex.getCode());
    }

    @Test
    void renderRejectsUnpublishedWhenStrict() {
        when(templateRepository.findByIdAndTenantId("pt-1", "t-1"))
                .thenReturn(Optional.of(template("pt-1", "模板", "草稿", "v1.0", "x")));
        BizException ex = assertThrows(BizException.class, () -> service.render("pt-1", Map.of(), false));
        assertEquals(400, ex.getCode());
    }

    @Test
    void renderIncrementsUsage() {
        PromptTemplateEntity published = template("pt-1", "模板", "已发布", "v1.0", "你好{{a}}");
        when(templateRepository.findByIdAndTenantId("pt-1", "t-1")).thenReturn(Optional.of(published));

        PromptInterpolator.Result result = service.render("pt-1", Map.of("a", "世界"), false);
        assertEquals("你好世界", result.text());
        assertEquals(1, published.getUsageCount());
    }

    @Test
    void rollbackRestoresContentAndBumpsVersion() {
        PromptTemplateEntity published = template("pt-1", "模板", "已发布", "v1.2", "新正文");
        when(templateRepository.findByIdAndTenantId("pt-1", "t-1")).thenReturn(Optional.of(published));
        PromptTemplateVersionEntity history = new PromptTemplateVersionEntity();
        history.setId("ptv-1");
        history.setTemplateId("pt-1");
        history.setVersion("v1.0");
        history.setContent("旧正文");
        when(versionRepository.findById("ptv-1")).thenReturn(Optional.of(history));

        Map<String, Object> view = service.rollback("pt-1", "ptv-1");
        assertEquals("旧正文", view.get("content"));
        assertEquals("v1.3", view.get("version"));
        assertEquals("草稿", view.get("status"));
    }

    @Test
    void rollbackRejectsForeignVersion() {
        when(templateRepository.findByIdAndTenantId("pt-1", "t-1"))
                .thenReturn(Optional.of(template("pt-1", "模板", "已发布", "v1.0", "x")));
        PromptTemplateVersionEntity foreign = new PromptTemplateVersionEntity();
        foreign.setId("ptv-9");
        foreign.setTemplateId("other");
        when(versionRepository.findById("ptv-9")).thenReturn(Optional.of(foreign));
        assertThrows(BizException.class, () -> service.rollback("pt-1", "ptv-9"));
    }

    @Test
    void resolveRefFallsBackToName() {
        PromptTemplateEntity entity = template("pt-1", "周报模板", "已发布", "v1.0", "x");
        when(templateRepository.findByIdAndTenantId("周报模板", "t-1")).thenReturn(Optional.empty());
        when(templateRepository.findFirstByTenantIdAndName("t-1", "周报模板")).thenReturn(Optional.of(entity));
        assertNotNull(service.resolveRef("周报模板"));
    }

    @Test
    void listFiltersByKeywordAndStatus() {
        PromptTemplateEntity draft = template("pt-1", "周报模板", "草稿", "v1.0", "x");
        draft.setDescription("写周报");
        when(templateRepository.findByTenantIdOrderByUpdatedAtDesc("t-1")).thenReturn(List.of(draft));
        assertEquals(1, service.list("周报", null).size());
        assertEquals(0, service.list("月报", null).size());
    }

    @Test
    void categoriesIncludeBuiltInAndStored() {
        PromptTemplateEntity custom = template("pt-1", "模板", "草稿", "v1.0", "x");
        custom.setCategory("合同");
        when(templateRepository.findByTenantIdOrderByUpdatedAtDesc("t-1")).thenReturn(List.of(custom));
        List<String> categories = service.categories();
        assertTrue(categories.contains("通用"));
        assertTrue(categories.contains("合同"));
    }

    @Test
    void detailRejectsCrossTenant() {
        when(templateRepository.findByIdAndTenantId("pt-x", "t-1")).thenReturn(Optional.empty());
        BizException ex = assertThrows(BizException.class, () -> service.detail("pt-x"));
        assertEquals(404, ex.getCode());
    }

    @Test
    void nextVersionHandlesUnexpectedFormat() {
        assertEquals("v1.1", PromptTemplateService.nextVersion(null));
        assertEquals("v1.1", PromptTemplateService.nextVersion("v1"));
        assertEquals("v2.0", PromptTemplateService.nextVersion("v1.9"));
        assertEquals("v1.1", PromptTemplateService.nextVersion("abc"));
    }

    @Test
    void offlineIsIdempotent() {
        PromptTemplateEntity offline = template("pt-1", "模板", "已下架", "v1.0", "x");
        when(templateRepository.findByIdAndTenantId("pt-1", "t-1")).thenReturn(Optional.of(offline));
        Map<String, Object> view = service.offline("pt-1");
        assertEquals("已下架", view.get("status"));
        verify(templateRepository, never()).save(any());
    }

    private PromptTemplateEntity template(String id, String name, String status, String version, String content) {
        PromptTemplateEntity entity = new PromptTemplateEntity();
        entity.setId(id);
        entity.setTenantId("t-1");
        entity.setName(name);
        entity.setStatus(status);
        entity.setVersion(version);
        entity.setContent(content);
        entity.setCategory("通用");
        return entity;
    }
}

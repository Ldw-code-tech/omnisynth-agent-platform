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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T-M3-15：下架与删除约束。
 *
 * <p>核心口径：已上架技能直接删除必须被拒并提示先下架；
 * 下架走 已上架→已下架，恢复走 已下架→待上架，其余迁移一律拒绝，
 * 防止绕过审批直接上架。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SkillLifecycleTest {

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
    private ComponentEntity skill;

    @BeforeEach
    void setUp() {
        service = new CatalogService(componentRepository, atomRepository, auditService,
                new ObjectMapper(), new SkillMetaParser(), approvalService, skillScanService, notificationService);
        skill = new ComponentEntity();
        skill.setId("comp-9");
        skill.setName("网页抓取");
        skill.setCategory("工具适配");
        skill.setVersion("v1.0");
        skill.setStatus("已上架");
        skill.setSkillMetaJson("{\"skill\":true,\"alias\":\"抓取\",\"runtime\":\"ATOM\",\"atomId\":\"atom-1\"}");
        when(componentRepository.findById("comp-9")).thenReturn(Optional.of(skill));
        when(componentRepository.findAllByOrderByUpdatedAtDesc()).thenReturn(List.of(skill));
    }

    @Test
    @DisplayName("已上架技能直接删除被拒，并提示先下架")
    void deletePublishedSkillRejected() {
        BizException ex = assertThrows(BizException.class, () -> service.deleteComponent("comp-9"));

        assertTrue(ex.getMessage().contains("先下架"), "提示必须引导用户先下架：" + ex.getMessage());
        verify(componentRepository, never()).delete(any(ComponentEntity.class));
    }

    @Test
    @DisplayName("待上架技能可直接删除")
    void deleteDraftSkillAllowed() {
        skill.setStatus("待上架");

        service.deleteComponent("comp-9");

        verify(componentRepository).delete(skill);
    }

    @Test
    @DisplayName("已下架技能可直接删除")
    void deleteOfflineSkillAllowed() {
        skill.setStatus("已下架");

        service.deleteComponent("comp-9");

        verify(componentRepository).delete(skill);
    }

    @Test
    @DisplayName("下架：已上架 → 已下架")
    void offlinePublishedSkill() {
        CatalogDtos.SkillCardView card = service.changeSkillStatus("comp-9", "已下架");

        assertEquals("已下架", skill.getStatus());
        assertEquals("已下架", card.status());
        verify(componentRepository).save(skill);
    }

    @Test
    @DisplayName("恢复：已下架 → 待上架")
    void restoreOfflineSkill() {
        skill.setStatus("已下架");

        service.changeSkillStatus("comp-9", "待上架");

        assertEquals("待上架", skill.getStatus());
    }

    @Test
    @DisplayName("不允许绕过审批直接上架")
    void cannotPublishDirectly() {
        skill.setStatus("已下架");

        BizException ex = assertThrows(BizException.class,
                () -> service.changeSkillStatus("comp-9", "已上架"));

        assertTrue(ex.getMessage().contains("审批"), "提示应引导走审批：" + ex.getMessage());
        assertEquals("已下架", skill.getStatus());
    }

    @Test
    @DisplayName("已下架技能无法再次下架")
    void offlineTwiceRejected() {
        skill.setStatus("已下架");

        BizException ex = assertThrows(BizException.class,
                () -> service.changeSkillStatus("comp-9", "已下架"));

        assertEquals(400, ex.getCode());
    }

    @Test
    @DisplayName("非技能组件不允许走技能上下架接口")
    void nonSkillRejected() {
        skill.setSkillMetaJson("{\"skill\":false}");

        BizException ex = assertThrows(BizException.class,
                () -> service.changeSkillStatus("comp-9", "已下架"));

        assertTrue(ex.getMessage().contains("不是技能"));
    }

    @Test
    @DisplayName("技能不存在时返回 404")
    void missingSkillNotFound() {
        when(componentRepository.findById("nope")).thenReturn(Optional.empty());

        BizException ex = assertThrows(BizException.class,
                () -> service.changeSkillStatus("nope", "已下架"));

        assertEquals(404, ex.getCode());
    }
}

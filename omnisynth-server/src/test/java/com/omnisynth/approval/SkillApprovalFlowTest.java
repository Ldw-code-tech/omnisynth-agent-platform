package com.omnisynth.approval;

import com.omnisynth.catalog.ComponentEntity;
import com.omnisynth.catalog.ComponentRepository;
import com.omnisynth.catalog.SkillMeta;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.notification.NotificationService;
import com.omnisynth.auth.UserEntity;
import com.omnisynth.auth.UserRepository;import com.omnisynth.workflow.WorkflowRepository;
import com.omnisynth.agent.AgentRepository;
import org.junit.jupiter.api.AfterEach;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T-M3-11：技能上架审核复用发布审批链路。
 *
 * <p>验证三件事：审批通过把组件推到「已上架」（而非 Agent 的「灰度中」）、
 * 驳回退回「待上架」、以及技能不是技能时不能提交审核。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SkillApprovalFlowTest {

    @Mock
    private ApprovalRepository approvalRepository;
    @Mock
    private AgentRepository agentRepository;
    @Mock
    private WorkflowRepository workflowRepository;
    @Mock
    private ComponentRepository componentRepository;
    @Mock
    private com.omnisynth.prompt.PromptTemplateRepository promptTemplateRepository;
    @Mock
    private com.omnisynth.prompt.ExpertRepository expertRepository;
    @Mock
    private com.omnisynth.mcp.connector.ConnectorRepository connectorRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private AuditService auditService;
    @Mock
    private NotificationService notificationService;
    @Mock
    private com.omnisynth.governance.gray.GrayReleaseService grayReleaseService;

    private ApprovalService approvalService;
    private ComponentEntity skill;

    @BeforeEach
    void setUp() {
        approvalService = new ApprovalService(approvalRepository, agentRepository, workflowRepository,
                componentRepository, promptTemplateRepository, expertRepository, connectorRepository, userRepository,
                auditService, notificationService, grayReleaseService);
        skill = new ComponentEntity();
        skill.setId("comp-1");
        skill.setName("图表生成");
        skill.setVersion("v1.0");
        skill.setStatus("待上架");

        when(componentRepository.findById("comp-1")).thenReturn(Optional.of(skill));
        when(approvalRepository.save(any(ApprovalEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(approvalRepository.findById("ap-1")).thenReturn(Optional.of(approval("待审批")));

        // 申请人 admin，审批人也是 admin：平台管理员允许自审，避免单管理员环境审批链中断
        when(userRepository.findFirstByName("admin")).thenReturn(Optional.of(user("admin")));
        when(userRepository.findAll()).thenReturn(List.of(user("admin")));
    }

    @AfterEach
    void tearDown() {
        ActorContext.clear();
    }

    private static UserEntity user(String name) {
        UserEntity u = new UserEntity();
        u.setName(name);
        u.setRole("admin");
        return u;
    }

    private static ApprovalEntity approval(String status) {
        ApprovalEntity e = new ApprovalEntity();
        e.setId("ap-1");
        e.setTargetType("SKILL");
        e.setTargetId("comp-1");
        e.setTargetName("图表生成");
        e.setTargetVersion("v1.0");
        e.setApplicant("admin");
        e.setStatus(status);
        e.setCreatedAt(java.time.LocalDateTime.now());
        return e;
    }

    @Test
    @DisplayName("提交技能上架：生成 SKILL 类型审批单并通知审批人")
    void submitCreatesSkillApproval() {
        ActorContext.set("alice");
        when(userRepository.findFirstByName("alice")).thenReturn(Optional.of(user("alice")));
        when(userRepository.findAll()).thenReturn(List.of(user("alice"), user("admin")));

        approvalService.createRequest("SKILL", "comp-1", "图表生成", "v1.0", "{}");

        verify(approvalRepository).save(any(ApprovalEntity.class));
        verify(notificationService).notify(anyString(), anyString(), anyString(), anyString(),
                anyString(), anyString());
    }

    @Test
    @DisplayName("审批通过：技能组件状态写回「已上架」")
    void approvePutsSkillOnline() {
        ActorContext.set("admin");

        approvalService.approve("ap-1", "同意上架");

        assertEquals("已上架", skill.getStatus(), "技能没有灰度流程，通过后应直接可检索");
        verify(componentRepository).save(skill);
    }

    @Test
    @DisplayName("审批驳回：技能退回「待上架」")
    void rejectPutsSkillBackToPending() {
        ActorContext.set("admin");

        approvalService.reject("ap-1", "缺少触发条件");

        assertEquals("待上架", skill.getStatus());
    }

    @Test
    @DisplayName("撤回申请：技能退回「待上架」")
    void withdrawPutsSkillBackToPending() {
        ActorContext.set("admin");

        approvalService.withdraw("ap-1");

        assertEquals("待上架", skill.getStatus());
    }

    @Test
    @DisplayName("组件不存在时审批不抛错，仅不影响状态")
    void approveMissingComponentIgnored() {
        ActorContext.set("admin");
        ApprovalEntity orphan = approval("待审批");
        orphan.setTargetId("comp-missing");
        when(approvalRepository.findById("ap-1")).thenReturn(Optional.of(orphan));
        when(componentRepository.findById("comp-missing")).thenReturn(Optional.empty());

        approvalService.approve("ap-1", "同意");

        verify(componentRepository, never()).save(any(ComponentEntity.class));
    }

    @Test
    @DisplayName("平台管理员可审批自己提交的技能上架申请")
    void adminCanApproveOwnSkillSubmit() {
        ActorContext.set("admin");

        ApprovalDtos.View view = approvalService.approve("ap-1", "同意");

        assertEquals("已通过", view.status());
        assertEquals("已上架", skill.getStatus());
    }

    @Test
    @DisplayName("审批通过：站内通知申请人「技能已上架」，不能沿用 Agent 的灰度说法")
    void approveNotifiesApplicantWithSkillWording() {
        ActorContext.set("admin");

        approvalService.approve("ap-1", "同意上架");

        org.mockito.ArgumentCaptor<String> content = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(notificationService).notify(org.mockito.ArgumentMatchers.eq("admin"),
                org.mockito.ArgumentMatchers.eq("发布审批已通过"), content.capture(),
                anyString(), anyString(), anyString());
        assertTrue(content.getValue().contains("技能已上架"), "通知文案需与技能实际状态一致");
        assertTrue(!content.getValue().contains("进入灰度"), "技能没有灰度流程，不能误导用户");
    }

    @Test
    @DisplayName("审批驳回：站内通知申请人「已退回待上架」")
    void rejectNotifiesApplicantWithPendingWording() {
        ActorContext.set("admin");

        approvalService.reject("ap-1", "缺少触发条件");

        org.mockito.ArgumentCaptor<String> content = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(notificationService).notify(org.mockito.ArgumentMatchers.eq("admin"),
                org.mockito.ArgumentMatchers.eq("发布审批被驳回"), content.capture(),
                anyString(), anyString(), anyString());
        assertTrue(content.getValue().contains("退回待上架"));
        assertTrue(content.getValue().contains("缺少触发条件"));
    }

    @Test
    @DisplayName("非审核角色不能审批技能上架")
    void nonReviewerCannotApprove() {
        ActorContext.set("alice");
        UserEntity viewer = new UserEntity();
        viewer.setName("alice");
        viewer.setRole("viewer");
        when(userRepository.findFirstByName("alice")).thenReturn(Optional.of(viewer));

        BizException ex = assertThrows(BizException.class, () -> approvalService.approve("ap-1", "同意"));
        assertEquals(403, ex.getCode());
        assertTrue(ex.getMessage().contains("无发布审批权限"));
    }
}

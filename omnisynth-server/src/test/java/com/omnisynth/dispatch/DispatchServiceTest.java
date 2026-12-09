package com.omnisynth.dispatch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.audit.AuditService;
import com.omnisynth.auth.UserEntity;
import com.omnisynth.auth.UserRepository;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.notification.NotificationService;
import com.omnisynth.workflow.WorkflowDsl;
import com.omnisynth.workflow.WorkflowDslService;
import com.omnisynth.workflow.WorkflowEntity;
import com.omnisynth.workflow.WorkflowRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 调度中心领域规则回归：覆盖租户隔离、状态机、依赖校验与 DSL 拦截。
 *
 * <p>这里只验证领域编排规则，不依赖真实数据库与大模型调用；
 * 真实接口的端到端冒烟由启动脚本单独执行。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DispatchServiceTest {

    @Mock
    private DispatchProjectRepository projectRepository;
    @Mock
    private DispatchProjectMemberRepository memberRepository;
    @Mock
    private DispatchProjectAgentRepository projectAgentRepository;
    @Mock
    private DispatchTaskRepository taskRepository;
    @Mock
    private DispatchTaskEventRepository eventRepository;
    @Mock
    private DispatchNodeBindingRepository bindingRepository;
    @Mock
    private DispatchEventPublisher eventPublisher;
    @Mock
    private DispatchPermissionService permission;
    @Mock
    private AgentRepository agentRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private WorkflowRepository workflowRepository;
    @Mock
    private WorkflowDslService dslService;
    @Mock
    private com.omnisynth.common.TenantScope tenantScope;
    @Mock
    private AuditService auditService;
    @Mock
    private NotificationService notificationService;

    private DispatchService service;

    @BeforeEach
    void setUp() {
        service = new DispatchService(projectRepository, memberRepository, projectAgentRepository,
                taskRepository, eventRepository, bindingRepository, eventPublisher, permission,
                agentRepository, userRepository, workflowRepository, dslService, tenantScope,
                auditService, notificationService, new ObjectMapper());
        ActorContext.set("刘董");
    }

    @AfterEach
    void tearDown() {
        ActorContext.clear();
    }

    @Test
    void createProjectScopesTenantAndOwner() {
        when(permission.currentTenantId()).thenReturn("t-1");
        when(projectRepository.save(any(DispatchProjectEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(memberRepository.save(any(DispatchProjectMemberEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        service.createProject(new DispatchDtos.SaveProjectRequest("季度交付", "描述", "{}"));

        ArgumentCaptor<DispatchProjectEntity> projectCaptor = ArgumentCaptor.forClass(DispatchProjectEntity.class);
        verify(projectRepository).save(projectCaptor.capture());
        assertEquals("t-1", projectCaptor.getValue().getTenantId());
        assertEquals("刘董", projectCaptor.getValue().getOwnerId());
        verify(memberRepository).save(org.mockito.ArgumentMatchers.argThat(member ->
                "owner".equals(member.getRole()) && "刘董".equals(member.getUserId())
                        && "t-1".equals(member.getTenantId())));
    }

    @Test
    void transitionRejectsIllegalStateWithoutEvent() {
        DispatchTaskEntity task = task("backlog");
        when(permission.currentTenantId()).thenReturn("t-1");
        when(taskRepository.findByIdAndTenantId("dpt-1", "t-1")).thenReturn(Optional.of(task));
        when(permission.requireProjectForTask(task)).thenReturn(project());

        BizException error = assertThrows(BizException.class,
                () -> service.transition("dpt-1", new DispatchDtos.TransitionRequest("done", "跳过验收")));

        assertEquals(409, error.getCode());
        verify(eventRepository, never()).save(any(DispatchTaskEventEntity.class));
    }

    @Test
    void saveMembersRejectsCrossTenantUser() {
        when(permission.requireProject("dsp-1")).thenReturn(project());
        UserEntity outsider = new UserEntity();
        outsider.setName("外租户同事");
        outsider.setTenantId("t-2");
        when(userRepository.findFirstByName("外租户同事")).thenReturn(Optional.of(outsider));

        BizException error = assertThrows(BizException.class,
                () -> service.saveMembers("dsp-1",
                        new DispatchDtos.SaveMembersRequest(List.of("外租户同事"), "member")));

        assertEquals(403, error.getCode());
        verify(memberRepository, never()).save(any(DispatchProjectMemberEntity.class));
    }

    @Test
    void addAgentRejectsAgentFromOtherTenant() {
        when(permission.requireProject("dsp-1")).thenReturn(project());
        AgentEntity agent = onlineAgent("a-1", "t-2");
        when(agentRepository.findById("a-1")).thenReturn(Optional.of(agent));

        BizException error = assertThrows(BizException.class,
                () -> service.addAgent("dsp-1", new DispatchDtos.AddAgentRequest(
                        "a-1", "数据分析", "清洗数据", null, null, null, null)));

        assertEquals(403, error.getCode());
        verify(projectAgentRepository, never()).save(any(DispatchProjectAgentEntity.class));
    }

    @Test
    void createTaskRejectsUnknownDependency() {
        when(permission.requireProject("dsp-1")).thenReturn(project());
        when(taskRepository.findByProjectIdAndTenantIdOrderByUpdatedAtDesc("dsp-1", "t-1"))
                .thenReturn(List.of());
        DispatchProjectAgentEntity poolAgent = new DispatchProjectAgentEntity();
        poolAgent.setAgentId("a-1");
        poolAgent.setStatus("active");
        when(projectAgentRepository.findByProjectIdAndAgentIdAndTenantId("dsp-1", "a-1", "t-1"))
                .thenReturn(Optional.of(poolAgent));

        BizException error = assertThrows(BizException.class,
                () -> service.createTask("dsp-1", new DispatchDtos.CreateTaskRequest(
                        "生成报告", "{}", "ROLE", "AGENT", "a-1", "分析员",
                        List.of("missing-task"), null, null)));

        assertEquals(400, error.getCode());
        assertTrue(error.getMessage().contains("依赖任务不存在"));
        verify(taskRepository, never()).save(any(DispatchTaskEntity.class));
    }

    @Test
    void saveNodeBindingsRejectsInvalidWorkflowDsl() {
        when(permission.requireProject("dsp-1")).thenReturn(project());
        WorkflowEntity workflow = new WorkflowEntity();
        workflow.setId("wf-1");
        workflow.setName("交付流程");
        workflow.setTenantId("t-1");
        when(workflowRepository.findByIdAndTenantId("wf-1", "t-1")).thenReturn(Optional.of(workflow));
        WorkflowDsl invalidDsl = new WorkflowDsl("非法流程", "v0.1", List.of(
                new WorkflowDsl.DslNode("n1", "unknown", "未知节点", 0.0, 0.0, Map.of())), List.of());
        when(dslService.read(workflow)).thenReturn(invalidDsl);
        when(dslService.validate(invalidDsl)).thenReturn(new WorkflowDsl.ValidationResult(
                false, List.of("存在非法节点类型"), List.of(), 1, 0, List.of()));

        BizException error = assertThrows(BizException.class,
                () -> service.saveNodeBindings("dsp-1",
                        new DispatchDtos.SaveNodeBindingsRequest("wf-1", List.of())));

        assertEquals(400, error.getCode());
        assertTrue(error.getMessage().contains("DSL 校验失败"));
        verify(bindingRepository, never())
                .deleteByProjectIdAndWorkflowIdAndTenantId("dsp-1", "wf-1", "t-1");
    }

    private DispatchProjectEntity project() {
        DispatchProjectEntity project = new DispatchProjectEntity();
        project.setId("dsp-1");
        project.setTenantId("t-1");
        project.setName("季度交付");
        project.setOwnerId("刘董");
        project.setGoalJson("{}");
        project.setGoalVersion(1);
        project.setStatus("active");
        project.setCreatedAt(LocalDateTime.now());
        project.setUpdatedAt(LocalDateTime.now());
        return project;
    }

    private DispatchTaskEntity task(String status) {
        DispatchTaskEntity task = new DispatchTaskEntity();
        task.setId("dpt-1");
        task.setTenantId("t-1");
        task.setProjectId("dsp-1");
        task.setTitle("生成报告");
        task.setMode("ROLE");
        task.setAssigneeType("AGENT");
        task.setAssigneeId("a-1");
        task.setStatus(status);
        task.setCreatedBy("刘董");
        task.setCreatedAt(LocalDateTime.now());
        task.setUpdatedAt(LocalDateTime.now());
        return task;
    }

    private AgentEntity onlineAgent(String id, String tenantId) {
        AgentEntity agent = new AgentEntity();
        agent.setId(id);
        agent.setName("分析助手");
        agent.setTenantId(tenantId);
        agent.setStatus("已上线");
        return agent;
    }
}

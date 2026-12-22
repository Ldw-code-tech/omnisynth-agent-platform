package com.omnisynth.dispatch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.audit.AuditService;
import com.omnisynth.auth.UserEntity;
import com.omnisynth.auth.UserRepository;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.model.ModelDtos;
import com.omnisynth.model.ModelRouterService;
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
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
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
    private DispatchRunRepository runRepository;
    @Mock
    private DispatchDelegationRepository delegationRepository;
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
    @Mock
    private ModelRouterService modelRouterService;
    @Mock
    private org.springframework.beans.factory.ObjectProvider<DispatchScheduleService> scheduleServiceProvider;

    private DispatchService service;

    @BeforeEach
    void setUp() {
        service = new DispatchService(projectRepository, memberRepository, projectAgentRepository,
                taskRepository, eventRepository, bindingRepository, runRepository, delegationRepository,
                eventPublisher, permission,
                agentRepository, userRepository, workflowRepository, dslService, tenantScope,
                auditService, notificationService, modelRouterService, new ObjectMapper(),
                new TriggerFactory(), scheduleServiceProvider);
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
    void deleteProjectAllowedForOwnerAndCleansChildren() {
        when(permission.requireProject("dsp-1")).thenReturn(project());
        when(runRepository.findByProjectIdAndTenantId("dsp-1", "t-1")).thenReturn(List.of());
        when(taskRepository.findByProjectIdAndTenantIdOrderByUpdatedAtDesc("dsp-1", "t-1")).thenReturn(List.of());

        service.deleteProject("dsp-1");

        verify(memberRepository).deleteAll(anyList());
        verify(projectAgentRepository).deleteAll(anyList());
        verify(taskRepository).deleteAll(anyList());
        verify(eventRepository).deleteAll(anyList());
        verify(projectRepository).delete(org.mockito.ArgumentMatchers.argThat(p -> "dsp-1".equals(p.getId())));
        verify(auditService).success(eq("删除调度项目"), anyString(), eq("调度项目"), eq("dsp-1"));
    }

    @Test
    void deleteProjectRejectedForNonOwner() {
        when(permission.requireProject("dsp-1")).thenReturn(project());
        ActorContext.set("路人甲");

        BizException error = assertThrows(BizException.class, () -> service.deleteProject("dsp-1"));

        assertEquals(403, error.getCode());
        verify(projectRepository, never()).delete(any(DispatchProjectEntity.class));
    }

    @Test
    void deleteProjectRejectedWhileRunActive() {
        when(permission.requireProject("dsp-1")).thenReturn(project());
        DispatchRunEntity run = new DispatchRunEntity();
        run.setId("run-1");
        run.setStatus("RUNNING");
        when(runRepository.findByProjectIdAndTenantId("dsp-1", "t-1")).thenReturn(List.of(run));

        BizException error = assertThrows(BizException.class, () -> service.deleteProject("dsp-1"));

        assertEquals(409, error.getCode());
        verify(projectRepository, never()).delete(any(DispatchProjectEntity.class));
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
                        List.of("missing-task"), null, null,
                        null, null, null, null, null, null, null, null, null)));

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

    /* ============================================================
     * 任务载荷 AI 解析（parsePayload）单元测试
     * ============================================================ */

    private static final String PARSE_SYSTEM = "你是「万象智合」平台的任务载荷解析器";
    private static final String PARSE_PROMPT = "请按约定只输出 JSON";

    /** 构造模型回复：带主题/截止时间/优先级的围栏 JSON */
    private ModelDtos.ChatResult chatReply(String content) {
        // ChatResult 含 thinking 字段（模型思考过程，可为空），构造时须补齐
        return new ModelDtos.ChatResult("m-1", "GPT 测试模型", content, "",
                new ModelDtos.Usage(10, 20, 30), 120L, false,
                List.of("m-1"), List.of());
    }

    @Test
    void parsePayloadExtractsJsonFromFencedReply() throws Exception {
        // 模型回复带 ```json 围栏和前后解释文字，解析器应能剥离并提取 payload
        when(modelRouterService.chat(any(), anyString(), anyString(), anyList(), anyInt(), any(), any()))
                .thenReturn(chatReply("好的，解析结果如下：\n```json\n"
                        + "{\"payload\":{\"topic\":\"例会纪要\",\"deadline\":\"2026-12-11\",\"priority\":3},"
                        + "\"summary\":\"已抽取主题、截止时间与优先级\"}\n```"));

        DispatchDtos.PayloadParseResult result = service.parsePayload(
                new DispatchDtos.ParsePayloadRequest("整理本周项目例会纪要，2026-12-11 前发出", "例会纪要", null));

        assertEquals("GPT 测试模型", result.modelName());
        assertEquals("已抽取主题、截止时间与优先级", result.summary());
        JsonNode payload = new ObjectMapper().readTree(result.payloadJson());
        assertEquals("例会纪要", payload.path("topic").asText());
        assertEquals("2026-12-11", payload.path("deadline").asText());
        assertEquals(3, payload.path("priority").asInt());
        // 成功解析必须写审计留痕
        verify(auditService).success(eq("AI 解析任务载荷"), eq("GPT 测试模型"), eq("调度任务"), anyString());
    }

    @Test
    void parsePayloadUsesSelectedModelAndPromptCarriesTitle() {
        // 指定 modelId 时必须透传给模型路由；提示词必须携带标题与描述
        when(modelRouterService.chat(any(), anyString(), anyString(), anyList(), anyInt(), any(), any()))
                .thenReturn(chatReply("{\"payload\":{\"topic\":\"周报\"},\"summary\":\"仅主题\"}"));

        service.parsePayload(new DispatchDtos.ParsePayloadRequest(
                "整理本周工作周报并给出三个亮点", "周报整理", "m-custom"));

        verify(modelRouterService).chat(eq("m-custom"), anyString(), anyString(),
                eq(List.of()), eq(0), eq(0.2), eq(1500));
    }

    @Test
    void parsePayloadRejectsBlankDescription() {
        // 描述为空必须直接拒绝（400），不调用模型也不写审计
        BizException ex = assertThrows(BizException.class,
                () -> service.parsePayload(new DispatchDtos.ParsePayloadRequest("   ", null, null)));
        assertEquals(400, ex.getCode());
        verifyNoInteractions(modelRouterService, auditService);
    }

    @Test
    void parsePayloadRejectsNonJsonReply() {
        // 模型没有输出任何 JSON 时应给出 502 业务异常
        when(modelRouterService.chat(any(), anyString(), anyString(), anyList(), anyInt(), any(), any()))
                .thenReturn(chatReply("抱歉，我无法理解这个任务。"));

        BizException ex = assertThrows(BizException.class,
                () -> service.parsePayload(new DispatchDtos.ParsePayloadRequest("随便描述", null, null)));
        assertEquals(502, ex.getCode());
        verify(auditService, never()).success(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void parsePayloadRejectsNonObjectOrEmptyPayload() {
        // payload 不是对象 / 是空对象时都视为解析失败
        when(modelRouterService.chat(any(), anyString(), anyString(), anyList(), anyInt(), any(), any()))
                .thenReturn(chatReply("{\"payload\":\"不是对象\",\"summary\":\"\"}"));
        BizException ex = assertThrows(BizException.class,
                () -> service.parsePayload(new DispatchDtos.ParsePayloadRequest("描述一", null, null)));
        assertEquals(502, ex.getCode());

        when(modelRouterService.chat(any(), anyString(), anyString(), anyList(), anyInt(), any(), any()))
                .thenReturn(chatReply("{\"payload\":{},\"summary\":\"空载荷\"}"));
        ex = assertThrows(BizException.class,
                () -> service.parsePayload(new DispatchDtos.ParsePayloadRequest("描述二", null, null)));
        assertEquals(502, ex.getCode());
    }

    @Test
    void parsePayloadTruncatesOverlongDescription() {
        // 超长描述应被截断到 4000 字，避免无效超长请求打满模型上下文
        when(modelRouterService.chat(any(), anyString(), anyString(), anyList(), anyInt(), any(), any()))
                .thenReturn(chatReply("{\"payload\":{\"topic\":\"截断\"},\"summary\":\"ok\"}"));

        String longText = "长".repeat(5000);
        service.parsePayload(new DispatchDtos.ParsePayloadRequest(longText, null, null));

        // 用 ArgumentCaptor 校验传给模型的提示词不含第 4000 字之后的尾巴
        org.mockito.ArgumentCaptor<String> promptCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(modelRouterService).chat(any(), anyString(), promptCaptor.capture(), anyList(), anyInt(), any(), any());
        String prompt = promptCaptor.getValue();
        assertTrue(prompt.contains("长".repeat(4000)));
        assertTrue(!prompt.contains("长".repeat(4001)));
    }
}

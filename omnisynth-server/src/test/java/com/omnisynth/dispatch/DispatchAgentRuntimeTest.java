package com.omnisynth.dispatch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.chat.ChatService;
import com.omnisynth.model.ModelDtos;
import com.omnisynth.model.ModelRouterService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.core.task.TaskExecutor;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T-M14：多智能体自主委派的运行时约束回归。
 *
 * <p>覆盖：非群任务禁止委派、委派成环拒绝、深度超限拒绝、参与人数超限拒绝、
 * 委派目标必须属于项目池、以及 delegate_work 调用块解析。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DispatchAgentRuntimeTest {

    @Mock
    private DispatchService dispatchService;
    @Mock
    private DispatchPermissionService permission;
    @Mock
    private DispatchRunRepository runRepository;
    @Mock
    private DispatchDelegationRepository delegationRepository;
    @Mock
    private DispatchTaskEventRepository eventRepository;
    @Mock
    private DispatchProjectAgentRepository projectAgentRepository;
    @Mock
    private AgentRepository agentRepository;
    @Mock
    private ChatService chatService;
    @Mock
    private ModelRouterService modelRouterService;
    @Mock
    private TaskExecutor taskExecutor;

    private DispatchAgentRuntime runtime;

    @BeforeEach
    void setUp() {
        runtime = new DispatchAgentRuntime(dispatchService, permission, runRepository, delegationRepository,
                eventRepository, projectAgentRepository, agentRepository, chatService, modelRouterService,
                taskExecutor, new ObjectMapper());
        lenient().when(permission.currentTenantId()).thenReturn("t1");
        lenient().when(runRepository.save(any(DispatchRunEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(projectAgentRepository.findByProjectIdAndAgentIdAndTenantId(anyString(), anyString(), anyString()))
                .thenReturn(Optional.of(activeMember()));
        AgentEntity online = new AgentEntity();
        online.setId("a1");
        online.setName("智能体一号");
        online.setStatus("已上线");
        lenient().when(agentRepository.findById(anyString())).thenReturn(Optional.of(online));
    }

    @Test
    void delegateRejectsRunOutsideGroupTask() {
        DelegateWorkTool tool = new DelegateWorkTool(runtime);
        com.omnisynth.planner.tools.ToolContext ctx = new com.omnisynth.planner.tools.ToolContext(
                "task", "ws", null, "step", "title", java.util.Map.of());
        assertThrows(com.omnisynth.planner.tools.ToolException.class,
                () -> tool.invoke(ctx, java.util.Map.of("agents", List.of("a2"), "brief", "做事")));
    }

    @Test
    void delegateRejectsCycleBetweenAgents() {
        givenRun("RUNNING", 1);
        // 已有 a1 → a2，再从 a2 派回 a1 必须被拒绝
        DispatchDelegationEntity edge = edge("a1", "a2", 1);
        when(delegationRepository.findByRunIdAndTenantId(anyString(), anyString())).thenReturn(List.of(edge));

        RuntimeException error = assertThrows(RuntimeException.class,
                () -> runtime.delegate("run1", "a2", List.of("a1"), "回派", true));
        assertTrue(error.getMessage().contains("成环"), error.getMessage());
        verify(delegationRepository, never()).saveAll(anyList());
    }

    @Test
    void delegateRejectsDepthBeyondLimit() {
        givenRun("RUNNING", 1);
        // 当前 a3 已处于深度 3，再往下派即为第 4 层
        when(delegationRepository.findByRunIdAndTenantId(anyString(), anyString()))
                .thenReturn(List.of(edge("a2", "a3", 3)));

        RuntimeException error = assertThrows(RuntimeException.class,
                () -> runtime.delegate("run1", "a3", List.of("a4"), "加深", true));
        assertTrue(error.getMessage().contains("层级"), error.getMessage());
    }

    @Test
    void delegateRejectsTooManyAgents() {
        DispatchRunEntity run = givenRun("RUNNING", 1);
        run.setMaxAgents(2);
        when(delegationRepository.findDistinctToAgentIds(anyString(), anyString())).thenReturn(new ArrayList<>());
        when(delegationRepository.findByRunIdAndTenantId(anyString(), anyString())).thenReturn(List.of());

        RuntimeException error = assertThrows(RuntimeException.class,
                () -> runtime.delegate("run1", "a1", List.of("a2", "a3", "a4"), "人太多", true));
        assertTrue(error.getMessage().contains("上限"), error.getMessage());
    }

    @Test
    void delegateRejectsAgentOutsideProjectPool() {
        givenRun("RUNNING", 1);
        when(projectAgentRepository.findByProjectIdAndAgentIdAndTenantId(anyString(), anyString(), anyString()))
                .thenReturn(Optional.empty());

        RuntimeException error = assertThrows(RuntimeException.class,
                () -> runtime.delegate("run1", "a1", List.of("outsider"), "越界", true));
        assertTrue(error.getMessage().contains("项目池"), error.getMessage());
    }

    @Test
    void assistantTextWithoutCallBlockDoesNotDelegate() {
        givenRun("RUNNING", 1);
        ChatService.AgentConfig config = new ChatService.AgentConfig("a1", "一号", "系统提示", "m1", List.of());
        when(chatService.loadAgentConfig("a1")).thenReturn(config);
        when(projectAgentRepository.findByProjectIdAndTenantIdAndStatus(anyString(), anyString(), anyString()))
                .thenReturn(List.of());
        when(modelRouterService.chatMessages(any(), any(), anyList(), any(), anyList(), anyInt(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(new ModelDtos.ChatResult("我先直接给结论，不需要委派", "", "", "", null, 0L,
                        false, List.of(), List.of()));

        runtime.wake("run1", "a1", null, "开始");

        verify(delegationRepository, never()).saveAll(anyList());
        verify(dispatchService).appendExecutionEvent(anyString(),
                org.mockito.ArgumentMatchers.eq("COMMENT"), anyString(), anyString(), anyString(), anyString());
    }

    /* ---------------- 辅助 ---------------- */

    private static int anyInt() {
        return org.mockito.ArgumentMatchers.anyInt();
    }

    private DispatchRunEntity givenRun(String status, int batchSeq) {
        DispatchRunEntity run = new DispatchRunEntity();
        run.setId("run1");
        run.setTenantId("t1");
        run.setProjectId("p1");
        run.setTaskId("task1");
        run.setRootAgentId("a1");
        run.setStatus(status);
        run.setBatchSeq(batchSeq);
        run.setStallCount(0);
        run.setMaxDepth(3);
        run.setMaxAgents(8);
        run.setCreatedAt(LocalDateTime.now());
        run.setUpdatedAt(LocalDateTime.now());
        when(runRepository.findByIdAndTenantId("run1", "t1")).thenReturn(Optional.of(run));
        DispatchTaskEntity task = new DispatchTaskEntity();
        task.setId("task1");
        task.setTenantId("t1");
        task.setProjectId("p1");
        task.setTitle("演示任务");
        when(dispatchService.requireTask("task1")).thenReturn(task);
        return run;
    }

    private DispatchProjectAgentEntity activeMember() {
        DispatchProjectAgentEntity member = new DispatchProjectAgentEntity();
        member.setAgentId("a2");
        member.setProjectId("p1");
        member.setTenantId("t1");
        member.setRoleName("后端");
        member.setResponsibility("接口与数据");
        member.setStatus("active");
        return member;
    }

    private DispatchDelegationEntity edge(String from, String to, int depth) {
        DispatchDelegationEntity row = new DispatchDelegationEntity();
        row.setId("ddl-" + from + "-" + to);
        row.setRunId("run1");
        row.setTenantId("t1");
        row.setTaskId("task1");
        row.setFromAgentId(from);
        row.setToAgentId(to);
        row.setDepth(depth);
        row.setBatchNo(1);
        row.setStatus("DONE");
        row.setTokens(0);
        row.setCreatedAt(LocalDateTime.now());
        return row;
    }
}

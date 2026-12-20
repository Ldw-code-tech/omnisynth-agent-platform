package com.omnisynth.planner;

import com.omnisynth.engine.ExecutionEntity;
import com.omnisynth.engine.ExecutionNodeEntity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * 控制闸单元测试（M2 / T-M2-07）。
 *
 * <p>重点是三道闸的口径差异：步数看「剩余」、Token 看「用满即停」、超时看「墙钟」，
 * 以及续跑时不能把已完成的步骤重复计入。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TaskBudgetGuardTest {

    @Mock
    private TaskStore taskStore;
    @Mock
    private com.omnisynth.engine.ExecutionNodeRepository nodeRepository;

    private TaskBudgetGuard guard;

    @BeforeEach
    void setUp() {
        guard = new TaskBudgetGuard(taskStore);
        when(taskStore.node(anyString(), anyString())).thenReturn(Optional.empty());
        when(taskStore.nodeRepository()).thenReturn(nodeRepository);
    }

    private ExecutionEntity task(int usedTokens, LocalDateTime startedAt) {
        ExecutionEntity task = new ExecutionEntity();
        task.setId("task-1");
        task.setUsedTokens(usedTokens);
        task.setStartedAt(startedAt);
        return task;
    }

    private TaskPlan plan(int steps) {
        List<TaskPlan.PlanStep> list = new java.util.ArrayList<>();
        for (int i = 1; i <= steps; i++) {
            list.add(new TaskPlan.PlanStep("s" + i, "步骤" + i, "", "TOOL", "FileRead",
                    java.util.Map.of(), null, null, List.of(), List.of(), "执行", false, 0, null));
        }
        return new TaskPlan("目标", "摘要", 1, list);
    }

    @Test
    void timeoutGatePassesWithinLimit() {
        TaskBudgetGuard.BudgetVerdict verdict = guard.checkTimeout(
                task(0, LocalDateTime.now().minusSeconds(10)), new TaskBudget(20, 1000, 600));
        assertFalse(verdict.exhausted());
    }

    @Test
    void timeoutGateStopsWhenWallClockExceeded() {
        TaskBudgetGuard.BudgetVerdict verdict = guard.checkTimeout(
                task(0, LocalDateTime.now().minusSeconds(900)), new TaskBudget(20, 1000, 600));

        assertTrue(verdict.exhausted());
        assertEquals(TaskBudgetGuard.GATE_TIMEOUT, verdict.gate());
        assertTrue(verdict.reason().contains("执行超时"));
    }

    @Test
    void timeoutGateIgnoresTaskWithoutStartedAt() {
        // 尚未点「开始执行」的任务没有墙钟起点，不能一创建就判超时
        assertFalse(guard.checkTimeout(task(0, null), new TaskBudget(20, 1000, 600)).exhausted());
    }

    @Test
    void timeoutGateDisabledWhenLimitNotPositive() {
        assertFalse(guard.checkTimeout(task(0, LocalDateTime.now().minusDays(1)),
                new TaskBudget(20, 1000, 0)).exhausted());
    }

    @Test
    void tokenGateStopsWhenBudgetFullyUsed() {
        TaskBudgetGuard.BudgetVerdict verdict = guard.checkTokens(task(1000, null), new TaskBudget(20, 1000, 600));
        assertTrue(verdict.exhausted());
        assertEquals(TaskBudgetGuard.GATE_TOKEN, verdict.gate());
    }

    @Test
    void stepGateCountsOnlyRemainingSteps() {
        TaskPlan plan = plan(3);
        ExecutionEntity task = task(0, null);
        when(taskStore.node("task-1", "s1")).thenReturn(Optional.of(node("s1", 1, "SUCCESS")));

        // 剩余 2 步，上限 2 步应当放行
        assertFalse(guard.checkSteps(task, plan, new TaskBudget(2, 1000, 600), 1).exhausted());
        // 上限 1 步则触顶
        TaskBudgetGuard.BudgetVerdict verdict = guard.checkSteps(task, plan, new TaskBudget(1, 1000, 600), 1);
        assertTrue(verdict.exhausted());
        assertEquals(TaskBudgetGuard.GATE_STEP, verdict.gate());
    }

    @Test
    void checkRunsGatesInOrder() {
        // 步数超限优先于 Token 超限返回，便于前端给出更具体的原因
        ExecutionEntity task = task(9999, LocalDateTime.now().minusSeconds(9999));
        TaskBudgetGuard.BudgetVerdict verdict = guard.check(task, plan(5), new TaskBudget(1, 100, 60), 1);
        assertEquals(TaskBudgetGuard.GATE_STEP, verdict.gate());
    }

    @Test
    void requireStartableThrowsOnExhausted() {
        ExecutionEntity task = task(0, null);
        TaskBudget budget = new TaskBudget(1, 1000, 600);
        com.omnisynth.common.BizException e = org.junit.jupiter.api.Assertions.assertThrows(
                com.omnisynth.common.BizException.class,
                () -> guard.requireStartable(task, plan(3), budget, 1));
        assertEquals(409, e.getCode());
    }

    @Test
    void snapshotExposesTimeoutFields() {
        TaskPlan plan = plan(2);
        ExecutionEntity task = task(100, LocalDateTime.now().minusSeconds(120));
        when(taskStore.readPlan(task)).thenReturn(Optional.of(plan));

        TaskDtos.BudgetView view = guard.snapshot(task, new TaskBudget(10, 1000, 60), 1);

        assertEquals(60, view.timeoutSeconds());
        assertTrue(view.elapsedSeconds() >= 119);
        assertTrue(view.exhausted());
    }

    @Test
    void markStoppedOnlyTouchesRunningRows() {
        ExecutionNodeEntity running = node("s1", 1, "RUNNING");
        ExecutionNodeEntity done = node("s2", 2, "SUCCESS");
        guard.markStopped(List.of(running, done),
                TaskBudgetGuard.BudgetVerdict.stop(TaskBudgetGuard.GATE_TIMEOUT, "超时"));

        assertEquals("FAILED", running.getStatus());
        assertNotNull(running.getFinishedAt());
        assertEquals("SUCCESS", done.getStatus());
        assertNull(done.getErrorMessage());
    }

    private ExecutionNodeEntity node(String stepId, int seq, String status) {
        ExecutionNodeEntity node = new ExecutionNodeEntity();
        node.setNodeId(stepId);
        node.setSeq(seq);
        node.setStatus(status);
        return node;
    }
}

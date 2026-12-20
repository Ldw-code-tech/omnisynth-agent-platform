package com.omnisynth.tuning;

import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.TenantScope;
import com.omnisynth.eval.entity.EvalCaseEntity;
import com.omnisynth.eval.entity.EvalCaseRepository;
import com.omnisynth.tuning.entity.TuningFinetuneJobEntity;
import com.omnisynth.tuning.entity.TuningFinetuneJobRepository;
import com.omnisynth.tuning.entity.TuningSampleEntity;
import com.omnisynth.tuning.entity.TuningSampleRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 闭环联动单测（T-M13-05）。
 *
 * <p>覆盖四步状态判定与「回流样本 → 评测用例」同步的幂等、信号过滤。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LoopServiceTest {

    @Mock
    private TuningFinetuneJobRepository jobRepository;
    @Mock
    private TuningSampleRepository sampleRepository;
    @Mock
    private AgentRepository agentRepository;
    @Mock
    private EvalCaseRepository evalCaseRepository;
    @Mock
    private TenantScope tenantScope;
    @Mock
    private AuditService auditService;

    @InjectMocks
    private LoopService service;

    @BeforeEach
    void setUp() {
        ActorContext.set("运营小王");
        when(tenantScope.currentTenantId()).thenReturn("t-1");
        when(sampleRepository.findByStatus("已入库")).thenReturn(List.of());
        when(evalCaseRepository.existsByDedupKey(anyString())).thenReturn(false);
        when(evalCaseRepository.save(any(EvalCaseEntity.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        ActorContext.clear();
    }

    private TuningFinetuneJobEntity job(String stage) {
        TuningFinetuneJobEntity job = new TuningFinetuneJobEntity();
        job.setId("ftj1");
        job.setName("纠错 SFT");
        job.setStage(stage);
        job.setBaseModel("qwen2.5-7b-instruct");
        job.setSampleScope("已入库");
        job.setSampleCount(30);
        job.setFailureReason("已降级".equals(stage) ? "训练平台未配置" : null);
        return job;
    }

    private TuningSampleEntity sample(String id, String type, String expect) {
        TuningSampleEntity row = new TuningSampleEntity();
        row.setId(id);
        row.setStatus("已入库");
        row.setFeedbackType(type);
        row.setInputText("输入-" + id);
        row.setExpectText(expect);
        row.setCreatedAt(LocalDateTime.now());
        return row;
    }

    /* ============================================================
     * 四步追踪
     * ============================================================ */

    @Test
    void traceListsFourStepsInOrder() {
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job("已完成")));
        when(sampleRepository.countByStatus("已入库")).thenReturn(40L);

        TuningDtos.LoopView loop = service.trace("ftj1");

        assertEquals(4, loop.steps().size());
        assertEquals("feedback", loop.steps().get(0).step());
        assertEquals("eval", loop.steps().get(1).step());
        assertEquals("version", loop.steps().get(2).step());
        assertEquals("gray", loop.steps().get(3).step());
        assertEquals("已完成", loop.steps().get(0).status());
        assertEquals("已完成", loop.steps().get(2).status());
    }

    @Test
    void traceEvalStepPendingUntilSynced() {
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job("已完成")));
        when(sampleRepository.countByStatus("已入库")).thenReturn(40L);
        when(evalCaseRepository.countBySourceTypeAndSourceId("tuning", "ftj1")).thenReturn(0L);

        TuningDtos.LoopStepView eval = service.trace("ftj1").steps().get(1);

        assertEquals("进行中", eval.status());
        assertTrue(eval.detail().contains("/sync-eval"));
    }

    @Test
    void traceEvalStepDoneAfterSync() {
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job("已完成")));
        when(sampleRepository.countByStatus("已入库")).thenReturn(40L);
        when(evalCaseRepository.countBySourceTypeAndSourceId("tuning", "ftj1")).thenReturn(12L);

        TuningDtos.LoopStepView eval = service.trace("ftj1").steps().get(1);

        assertEquals("已完成", eval.status());
        assertTrue(eval.detail().contains("12 条"));
    }

    @Test
    void traceGrayStepNotReadyWhenJobNotProduced() {
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job("训练中")));
        when(sampleRepository.countByStatus("已入库")).thenReturn(40L);

        TuningDtos.LoopView loop = service.trace("ftj1");

        assertEquals("等待中", loop.steps().get(2).status());
        assertEquals("未就绪", loop.steps().get(3).status());
        assertFalse(loop.finished());
    }

    @Test
    void traceGrayStepWaitingWithoutLinkedAgent() {
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job("已完成")));
        when(sampleRepository.countByStatus("已入库")).thenReturn(40L);
        when(evalCaseRepository.countBySourceTypeAndSourceId("tuning", "ftj1")).thenReturn(8L);

        TuningDtos.LoopStepView gray = service.trace("ftj1").steps().get(3);

        assertEquals("等待中", gray.status());
        assertTrue(gray.detail().contains("尚未关联智能体"));
    }

    @Test
    void traceGrayStepDoneWhenAgentInGray() {
        TuningFinetuneJobEntity job = job("已完成");
        job.setAgentId("a1");
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job));
        when(sampleRepository.countByStatus("已入库")).thenReturn(40L);
        when(evalCaseRepository.countBySourceTypeAndSourceId("tuning", "ftj1")).thenReturn(8L);
        AgentEntity agent = new AgentEntity();
        agent.setId("a1");
        agent.setName("合同助手");
        agent.setStatus("灰度中");
        when(agentRepository.findById("a1")).thenReturn(Optional.of(agent));

        TuningDtos.LoopView loop = service.trace("ftj1");

        assertEquals("已完成", loop.steps().get(3).status());
        assertTrue(loop.steps().get(3).detail().contains("灰度中"));
        assertTrue(loop.finished());
    }

    @Test
    void traceGrayWaitingWhenEvalNotSyncedEvenIfAgentInGray() {
        TuningFinetuneJobEntity job = job("已完成");
        job.setAgentId("a1");
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job));
        when(sampleRepository.countByStatus("已入库")).thenReturn(40L);
        when(evalCaseRepository.countBySourceTypeAndSourceId("tuning", "ftj1")).thenReturn(0L);
        AgentEntity agent = new AgentEntity();
        agent.setId("a1");
        agent.setName("合同助手");
        agent.setStatus("已上线");
        when(agentRepository.findById("a1")).thenReturn(Optional.of(agent));

        TuningDtos.LoopStepView gray = service.trace("ftj1").steps().get(3);

        // 没有回归依据就不算走完灰度
        assertEquals("等待中", gray.status());
        assertTrue(gray.detail().contains("评测集尚未同步"));
    }

    @Test
    void traceDegradedJobShowsFallbackVersion() {
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job("已降级")));
        when(sampleRepository.countByStatus("已入库")).thenReturn(40L);

        TuningDtos.LoopView loop = service.trace("ftj1");

        assertEquals("降级通过", loop.steps().get(2).status());
        assertTrue(loop.steps().get(2).detail().contains("提示词"));
        // 降级路径也允许进入灰度：手段退化为改提示词，闭环仍可走完
        assertEquals("等待中", loop.steps().get(3).status());
    }

    @Test
    void traceMissingJobFails() {
        when(jobRepository.findById("nope")).thenReturn(Optional.empty());

        BizException error = assertThrows(BizException.class, () -> service.trace("nope"));
        assertEquals(404, error.getCode());
    }

    /* ============================================================
     * 回流样本 → 评测用例
     * ============================================================ */

    @Test
    void syncEvalCasesCreatesOneCasePerSample() {
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job("已完成")));
        when(sampleRepository.findByStatus("已入库")).thenReturn(List.of(
                sample("s1", "纠错", "正确答案1"),
                sample("s2", "点赞", "正确答案2")));

        assertEquals(2, service.syncEvalCases("ftj1"));

        ArgumentCaptor<EvalCaseEntity> captor = ArgumentCaptor.forClass(EvalCaseEntity.class);
        verify(evalCaseRepository, times(2)).save(captor.capture());
        EvalCaseEntity first = captor.getAllValues().get(0);
        assertEquals("tuning", first.getSourceType());
        assertEquals("ftj1", first.getSourceId());
        assertEquals("调优回流", first.getCategory());
        assertEquals("启用", first.getStatus());
        assertEquals("精确", first.getScoring());
        assertEquals("tuning:ftj1:s1", first.getDedupKey());
        assertEquals("t-1", first.getTenantId());
    }

    @Test
    void syncEvalCasesDegradesScoringWithoutExpect() {
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job("已完成")));
        when(sampleRepository.findByStatus("已入库")).thenReturn(List.of(sample("s1", "纠错", null)));

        service.syncEvalCases("ftj1");

        ArgumentCaptor<EvalCaseEntity> captor = ArgumentCaptor.forClass(EvalCaseEntity.class);
        verify(evalCaseRepository).save(captor.capture());
        assertEquals("包含", captor.getValue().getScoring());
        assertNull(captor.getValue().getExpectText());
    }

    @Test
    void syncEvalCasesIsIdempotent() {
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job("已完成")));
        when(sampleRepository.findByStatus("已入库")).thenReturn(List.of(sample("s1", "纠错", "答案")));
        when(evalCaseRepository.existsByDedupKey("tuning:ftj1:s1")).thenReturn(true);

        assertEquals(0, service.syncEvalCases("ftj1"));
        verify(evalCaseRepository, never()).save(any(EvalCaseEntity.class));
    }

    @Test
    void syncEvalCasesFiltersBySignal() {
        TuningFinetuneJobEntity job = job("已完成");
        job.setSampleScope("纠错");
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job));
        when(sampleRepository.findByStatus("已入库")).thenReturn(List.of(
                sample("s1", "纠错", "答案1"),
                sample("s2", "点赞", "答案2"),
                sample("s3", "采纳", "答案3")));

        assertEquals(1, service.syncEvalCases("ftj1"));
        verify(evalCaseRepository, times(1)).save(any(EvalCaseEntity.class));
    }

    @Test
    void syncEvalCasesSkipsBlankInput() {
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job("已完成")));
        TuningSampleEntity blank = sample("s1", "纠错", "答案");
        blank.setInputText("  ");
        when(sampleRepository.findByStatus("已入库")).thenReturn(new ArrayList<>(List.of(blank)));

        assertEquals(0, service.syncEvalCases("ftj1"));
        verify(evalCaseRepository, never()).save(any(EvalCaseEntity.class));
    }

    @Test
    void syncEvalCasesMissingJobFails() {
        when(jobRepository.findById("nope")).thenReturn(Optional.empty());

        BizException error = assertThrows(BizException.class, () -> service.syncEvalCases("nope"));
        assertEquals(404, error.getCode());
    }

    /* ============================================================
     * 应用到智能体
     * ============================================================ */

    @Test
    void applyBumpsAgentMinorVersion() {
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job("已完成")));
        AgentEntity agent = new AgentEntity();
        agent.setId("a1");
        agent.setName("合同助手");
        agent.setVersion("v1.2");
        when(agentRepository.findById("a1")).thenReturn(Optional.of(agent));

        TuningDtos.LoopStepView step = service.applyToAgent("ftj1", "a1");

        assertEquals("v1.3", agent.getVersion());
        assertEquals("已完成", step.status());
        verify(agentRepository).save(agent);
    }

    @Test
    void applyHandlesUnparsableVersion() {
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job("已降级")));
        AgentEntity agent = new AgentEntity();
        agent.setId("a1");
        agent.setName("合同助手");
        agent.setVersion("beta");
        when(agentRepository.findById("a1")).thenReturn(Optional.of(agent));

        service.applyToAgent("ftj1", "a1");

        assertEquals("beta.1", agent.getVersion());
    }

    @Test
    void applyBlockedWhenJobNotFinished() {
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job("训练中")));

        BizException error = assertThrows(BizException.class,
                () -> service.applyToAgent("ftj1", "a1"));
        assertEquals(409, error.getCode());
    }

    @Test
    void applyMissingAgentFails() {
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job("已完成")));
        when(agentRepository.findById("a1")).thenReturn(Optional.empty());

        BizException error = assertThrows(BizException.class,
                () -> service.applyToAgent("ftj1", "a1"));
        assertEquals(404, error.getCode());
    }

    @Test
    void applyIsAudited() {
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job("已完成")));
        AgentEntity agent = new AgentEntity();
        agent.setId("a1");
        agent.setName("合同助手");
        agent.setVersion("v2.0");
        when(agentRepository.findById("a1")).thenReturn(Optional.of(agent));

        service.applyToAgent("ftj1", "a1");

        verify(auditService).success(anyString(), anyString(), anyString(), anyString());
    }
}

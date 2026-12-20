package com.omnisynth.tuning;

import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.tuning.entity.TuningFinetuneJobEntity;
import com.omnisynth.tuning.entity.TuningFinetuneJobRepository;
import com.omnisynth.tuning.entity.TuningSampleRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 闭环联动单测（T-M13-05）。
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
    private AuditService auditService;

    @InjectMocks
    private LoopService service;

    @BeforeEach
    void setUp() {
        ActorContext.set("运营小王");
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
    }

    @Test
    void traceMarksUndevelopedModulesNotReady() {
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job("已完成")));
        when(sampleRepository.countByStatus("已入库")).thenReturn(40L);

        TuningDtos.LoopView loop = service.trace("ftj1");

        // M9 / M15 未上线，必须如实标记未就绪而不是假成功
        assertEquals("未就绪", loop.steps().get(1).status());
        assertEquals("未就绪", loop.steps().get(3).status());
        assertTrue(loop.steps().get(1).detail().contains("M9"));
        assertTrue(loop.steps().get(3).detail().contains("M15"));
    }

    @Test
    void traceFinishedOnlyWhenNoStepPending() {
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job("已完成")));
        when(sampleRepository.countByStatus("已入库")).thenReturn(40L);

        assertFalse(service.trace("ftj1").finished());
    }

    @Test
    void traceDegradedJobShowsFallbackVersion() {
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job("已降级")));
        when(sampleRepository.countByStatus("已入库")).thenReturn(40L);

        TuningDtos.LoopView loop = service.trace("ftj1");

        assertEquals("降级通过", loop.steps().get(2).status());
        assertTrue(loop.steps().get(2).detail().contains("提示词"));
    }

    @Test
    void traceMissingJobFails() {
        when(jobRepository.findById("nope")).thenReturn(Optional.empty());

        BizException error = assertThrows(BizException.class, () -> service.trace("nope"));
        assertEquals(404, error.getCode());
    }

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

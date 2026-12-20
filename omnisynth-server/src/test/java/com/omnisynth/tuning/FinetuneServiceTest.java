package com.omnisynth.tuning;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.TenantScope;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.tuning.entity.TuningFinetuneJobEntity;
import com.omnisynth.tuning.entity.TuningFinetuneJobRepository;
import com.omnisynth.tuning.entity.TuningSampleEntity;
import com.omnisynth.tuning.entity.TuningSampleRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 微调任务与降级建议单测（T-M13-04）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class FinetuneServiceTest {

    @Mock
    private TuningFinetuneJobRepository jobRepository;
    @Mock
    private TuningSampleRepository sampleRepository;
    @Mock
    private AuditService auditService;
    @Mock
    private TenantScope tenantScope;

    private OmniProperties properties;
    private FinetuneService service;

    @BeforeEach
    void setUp() {
        ActorContext.set("运营小王");
        when(tenantScope.currentTenantId()).thenReturn("t-1");
        properties = new OmniProperties();
        service = new FinetuneService(jobRepository, sampleRepository, properties, auditService, tenantScope);
        when(jobRepository.save(any(TuningFinetuneJobEntity.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        ActorContext.clear();
    }

    private List<TuningSampleEntity> samples(int count, String type) {
        List<TuningSampleEntity> rows = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            TuningSampleEntity sample = new TuningSampleEntity();
            sample.setId("smp" + i);
            sample.setStatus("已入库");
            sample.setFeedbackType(type);
            sample.setInputText("输入" + i);
            sample.setExpectText("期望输出" + i);
            sample.setCreatedAt(LocalDateTime.now());
            rows.add(sample);
        }
        return rows;
    }

    @Test
    void createJobSubmitsWhenProviderConfigured() {
        properties.getTuning().setProvider("lingjun");
        when(sampleRepository.findByStatus("已入库")).thenReturn(samples(30, "纠错"));

        TuningDtos.FinetuneView view = service.create(
                new TuningDtos.FinetuneRequest("纠错 SFT", null, "已入库", "{\"epoch\":3}"));

        assertEquals("已提交", view.stage());
        assertEquals("lingjun", view.provider());
        assertNotNull(view.providerJobId());
        assertEquals(30, view.sampleCount());
        // 未指定基座模型时使用预置 SFT 模型
        assertEquals(properties.getTuning().getDefaultBaseModel(), view.baseModel());
        assertNull(view.suggestion());
    }

    @Test
    void createJobDegradesWhenProviderMissing() {
        when(sampleRepository.findByStatus("已入库")).thenReturn(samples(30, "纠错"));

        TuningDtos.FinetuneView view = service.create(
                new TuningDtos.FinetuneRequest("纠错 SFT", "qwen2.5-7b", "纠错", null));

        assertEquals("已降级", view.stage());
        assertNull(view.provider());
        assertEquals("训练平台未配置", view.failureReason());
        assertTrue(view.suggestion().contains("提示词优化建议"));
        // 不允许伪造训练指标
        assertNull(view.metrics());
        assertNull(view.chartJson());
        // 只取纠错语料，不应把其他信号计入
        assertTrue(view.sampleCount() <= 30);
    }

    @Test
    void createJobRefusesWhenCorpusTooSmall() {
        when(sampleRepository.findByStatus("已入库")).thenReturn(samples(3, "点赞"));

        TuningDtos.FinetuneView view = service.create(
                new TuningDtos.FinetuneRequest("小样本", null, "点赞", null));

        assertEquals("已降级", view.stage());
        assertEquals("样本量不足", view.failureReason());
        assertTrue(view.suggestion().contains("可用样本仅 3 条"));
    }

    @Test
    void suggestionQuotesSignalDistribution() {
        when(sampleRepository.findByStatus("已入库")).thenReturn(samples(30, "纠错"));

        String suggestion = service.create(
                new TuningDtos.FinetuneRequest("纠错 SFT", null, "纠错", null)).suggestion();

        assertTrue(suggestion.contains("纠错 30 条"));
        assertTrue(suggestion.contains("omni.tuning.provider"));
    }

    @Test
    void presetsReturnThreeRecipesWithCorpusCount() {
        when(sampleRepository.findByStatus("已入库")).thenReturn(samples(5, "纠错"));

        List<TuningDtos.FinetuneView> presets = service.presets();

        assertEquals(3, presets.size());
        assertEquals("草稿", presets.get(0).stage());
        assertEquals(properties.getTuning().getDefaultBaseModel(), presets.get(0).baseModel());
    }

    @Test
    void advanceRejectsUnknownStage() {
        TuningFinetuneJobEntity job = new TuningFinetuneJobEntity();
        job.setId("ftj1");
        job.setStage("已提交");
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job));

        BizException error = assertThrows(BizException.class, () -> service.advance("ftj1", "已归档"));
        assertEquals(400, error.getCode());
    }

    @Test
    void advanceBlockedOnDegradedJob() {
        TuningFinetuneJobEntity job = new TuningFinetuneJobEntity();
        job.setId("ftj1");
        job.setStage("已降级");
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job));

        BizException error = assertThrows(BizException.class, () -> service.advance("ftj1", "训练中"));
        assertEquals(409, error.getCode());
    }

    @Test
    void advanceMovesSubmittedJobToTraining() {
        TuningFinetuneJobEntity job = new TuningFinetuneJobEntity();
        job.setId("ftj1");
        job.setStage("已提交");
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job));

        assertEquals("训练中", service.advance("ftj1", "训练中").stage());
        verify(jobRepository).save(job);
    }

    @Test
    void advanceMissingJobFails() {
        when(jobRepository.findById("nope")).thenReturn(Optional.empty());

        BizException error = assertThrows(BizException.class, () -> service.advance("nope", "训练中"));
        assertEquals(404, error.getCode());
    }
}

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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 微调任务单测（T-M13-04）。
 *
 * <p>覆盖三条分支：样本不足降级、训练平台未配置降级（给提示词建议）、
 * 平台已配置真实提交（成功 / 失败都不伪造任务号），以及进度同步的边界。</p>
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
    @Mock
    private FinetunePlatformClient platformClient;

    private OmniProperties properties;
    private FinetuneService service;

    @BeforeEach
    void setUp() {
        ActorContext.set("运营小王");
        when(tenantScope.currentTenantId()).thenReturn("t-1");
        properties = new OmniProperties();
        properties.getTuning().setProvider("lingjun");
        properties.getTuning().setDefaultBaseModel("qwen2.5-7b-instruct");
        // 默认按「平台未配置」起步，各用例按需覆写
        when(platformClient.configured()).thenReturn(false);
        when(platformClient.missingReason()).thenReturn("训练平台地址未配置（omni.tuning.endpoint）");
        service = new FinetuneService(jobRepository, sampleRepository, properties, auditService,
                tenantScope, platformClient);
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
    void createJobSubmitsToPlatformWhenConfigured() {
        when(platformClient.configured()).thenReturn(true);
        when(platformClient.submit(any(), any(), any(Integer.class), any()))
                .thenReturn(new FinetunePlatformClient.SubmitResult("plat-9527", null));
        when(sampleRepository.findByStatus("已入库")).thenReturn(samples(30, "纠错"));

        TuningDtos.FinetuneView view = service.create(
                new TuningDtos.FinetuneRequest("纠错 SFT", null, "已入库", "{\"epoch\":3}", "agent-1"));

        assertEquals("训练中", view.stage());
        assertEquals("lingjun", view.provider());
        assertEquals("plat-9527", view.providerJobId());
        assertEquals(30, view.sampleCount());
        // 未指定基座模型时使用预置 SFT 模型
        assertEquals("qwen2.5-7b-instruct", view.baseModel());
        assertNull(view.suggestion());
        // 关联智能体必须落库，闭环灰度步骤依赖它
        verify(jobRepository).save(any(TuningFinetuneJobEntity.class));
    }

    @Test
    void createJobRecordsFailureWithoutFakeJobId() {
        when(platformClient.configured()).thenReturn(true);
        when(platformClient.submit(any(), any(), any(Integer.class), any()))
                .thenReturn(new FinetunePlatformClient.SubmitResult(null, "训练平台返回 502：gateway"));
        when(sampleRepository.findByStatus("已入库")).thenReturn(samples(30, "纠错"));

        TuningDtos.FinetuneView view = service.create(
                new TuningDtos.FinetuneRequest("纠错 SFT", null, "已入库", null));

        assertEquals("失败", view.stage());
        // 提交失败时绝不能凭空造一个平台任务号
        assertNull(view.providerJobId());
        assertEquals("训练平台返回 502：gateway", view.failureReason());
        assertTrue(view.suggestion().contains("重试"));
        assertNull(view.chartJson());
    }

    @Test
    void createJobDegradesWhenProviderMissing() {
        when(sampleRepository.findByStatus("已入库")).thenReturn(samples(30, "纠错"));

        TuningDtos.FinetuneView view = service.create(
                new TuningDtos.FinetuneRequest("纠错 SFT", "qwen2.5-7b", "已入库", null));

        assertEquals("已降级", view.stage());
        assertNull(view.provider());
        assertNull(view.providerJobId());
        assertEquals("训练平台地址未配置（omni.tuning.endpoint）", view.failureReason());
        assertTrue(view.suggestion().contains("提示词优化建议"));
        // 不允许伪造训练指标
        assertNull(view.metrics());
        assertNull(view.chartJson());
        verify(platformClient, never()).submit(any(), any(), any(Integer.class), any());
    }

    @Test
    void createJobRefusesWhenCorpusTooSmall() {
        when(sampleRepository.findByStatus("已入库")).thenReturn(samples(3, "点赞"));

        TuningDtos.FinetuneView view = service.create(
                new TuningDtos.FinetuneRequest("小样本", null, "点赞", null));

        assertEquals("已降级", view.stage());
        assertEquals("样本量不足", view.failureReason());
        assertTrue(view.suggestion().contains("可用样本仅 3 条"));
        // 样本不足时连平台都不应尝试提交
        verify(platformClient, never()).submit(any(), any(), any(Integer.class), any());
    }

    @Test
    void corpusOnlyTakesSignalMatchedSamples() {
        when(sampleRepository.findByStatus("已入库"))
                .thenReturn(samples(20, "纠错"));

        TuningDtos.FinetuneView view = service.create(
                new TuningDtos.FinetuneRequest("纠错 SFT", null, "correction", null));

        assertEquals(20, view.sampleCount());
        assertEquals("correction", view.sampleScope());
    }

    @Test
    void suggestionQuotesSignalDistribution() {
        when(sampleRepository.findByStatus("已入库")).thenReturn(samples(30, "纠错"));

        String suggestion = service.create(
                new TuningDtos.FinetuneRequest("纠错 SFT", null, "已入库", null)).suggestion();

        assertTrue(suggestion.contains("纠错 30 条"));
        assertTrue(suggestion.contains("omni.tuning.provider"));
    }

    @Test
    void presetsReturnThreeRecipesWithCorpusCount() {
        when(sampleRepository.findByStatus("已入库")).thenReturn(samples(5, "纠错"));

        List<TuningDtos.FinetuneView> presets = service.presets();

        assertEquals(3, presets.size());
        assertEquals("草稿", presets.get(0).stage());
        assertEquals("qwen2.5-7b-instruct", presets.get(0).baseModel());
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

    /* ============================================================
     * 进度同步（真实平台）
     * ============================================================ */

    private TuningFinetuneJobEntity trainingJob() {
        TuningFinetuneJobEntity job = new TuningFinetuneJobEntity();
        job.setId("ftj1");
        job.setName("纠错 SFT");
        job.setStage("训练中");
        job.setProviderJobId("plat-1");
        job.setUpdatedAt(LocalDateTime.now());
        return job;
    }

    @Test
    void syncUpdatesStageFromPlatform() {
        when(platformClient.configured()).thenReturn(true);
        when(platformClient.queryStage("plat-1")).thenReturn("已完成");
        TuningFinetuneJobEntity job = trainingJob();
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job));

        TuningDtos.FinetuneView view = service.sync("ftj1");

        assertEquals("已完成", view.stage());
        verify(jobRepository).save(job);
        verify(auditService).success(any(), any(), any(), any());
    }

    @Test
    void syncRejectsWhenPlatformNotConfigured() {
        TuningFinetuneJobEntity job = trainingJob();
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job));

        BizException error = assertThrows(BizException.class, () -> service.sync("ftj1"));

        assertEquals(409, error.getCode());
        assertTrue(error.getMessage().contains("无法同步训练进度"));
        verify(jobRepository, never()).save(any());
    }

    @Test
    void syncRejectsJobWithoutProviderJobId() {
        when(platformClient.configured()).thenReturn(true);
        TuningFinetuneJobEntity job = trainingJob();
        job.setProviderJobId(null);
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job));

        BizException error = assertThrows(BizException.class, () -> service.sync("ftj1"));

        assertEquals(409, error.getCode());
        verify(jobRepository, never()).save(any());
    }

    @Test
    void syncKeepsStageWhenPlatformUnavailable() {
        when(platformClient.configured()).thenReturn(true);
        when(platformClient.queryStage("plat-1")).thenReturn(null);
        TuningFinetuneJobEntity job = trainingJob();
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job));

        BizException error = assertThrows(BizException.class, () -> service.sync("ftj1"));

        assertEquals(502, error.getCode());
        assertEquals("训练中", job.getStage());
        verify(jobRepository, never()).save(any());
    }

    @Test
    void syncSkipsWriteWhenStageUnchanged() {
        when(platformClient.configured()).thenReturn(true);
        when(platformClient.queryStage("plat-1")).thenReturn("训练中");
        TuningFinetuneJobEntity job = trainingJob();
        when(jobRepository.findById("ftj1")).thenReturn(Optional.of(job));

        assertEquals("训练中", service.sync("ftj1").stage());
        verify(jobRepository, never()).save(any());
    }

    @Test
    void syncMissingJobFails() {
        when(jobRepository.findById("nope")).thenReturn(Optional.empty());

        BizException error = assertThrows(BizException.class, () -> service.sync("nope"));
        assertEquals(404, error.getCode());
    }

    @Test
    void createKeepsAgentBindingNullWhenAbsent() {
        when(sampleRepository.findByStatus("已入库")).thenReturn(samples(30, "纠错"));
        final TuningFinetuneJobEntity[] saved = new TuningFinetuneJobEntity[1];
        when(jobRepository.save(any(TuningFinetuneJobEntity.class))).thenAnswer(inv -> {
            saved[0] = inv.getArgument(0);
            return inv.getArgument(0);
        });

        service.create(new TuningDtos.FinetuneRequest("纠错 SFT", null, "已入库", null));

        assertNotNull(saved[0]);
        assertNull(saved[0].getAgentId());
    }
}

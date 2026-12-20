package com.omnisynth.tuning;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.TenantScope;
import com.omnisynth.notification.NotificationService;
import com.omnisynth.tuning.entity.TuningAnnotationEntity;
import com.omnisynth.tuning.entity.TuningAnnotationRepository;
import com.omnisynth.tuning.entity.TuningSampleEntity;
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

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 标注分配 / 提交 / 质检驳回回退单测（T-M13-03）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AnnotationServiceTest {

    @Mock
    private TuningAnnotationRepository annotationRepository;
    @Mock
    private TuningSampleRepository sampleRepository;
    @Mock
    private NotificationService notificationService;
    @Mock
    private AuditService auditService;
    @Mock
    private TenantScope tenantScope;

    @InjectMocks
    private AnnotationService service;

    @BeforeEach
    void setUp() {
        ActorContext.set("运营小王");
        when(tenantScope.currentTenantId()).thenReturn("t-1");
        when(annotationRepository.save(any(TuningAnnotationEntity.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(sampleRepository.save(any(TuningSampleEntity.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        ActorContext.clear();
    }

    private TuningSampleEntity sample(String status) {
        TuningSampleEntity sample = new TuningSampleEntity();
        sample.setId("smp1");
        sample.setStatus(status);
        sample.setInputText("这份合同有什么风险？");
        sample.setOutputText("没有风险。");
        sample.setQualityScore(60);
        return sample;
    }

    private TuningAnnotationEntity annotation(String status, String assignee) {
        TuningAnnotationEntity entity = new TuningAnnotationEntity();
        entity.setId("ann1");
        entity.setSampleId("smp1");
        entity.setStatus(status);
        entity.setAssignee(assignee);
        entity.setRejectCount(0);
        entity.setCreatedAt(LocalDateTime.now());
        return entity;
    }

    @Test
    void assignMovesSampleToAnnotatingAndNotifies() {
        when(sampleRepository.findById("smp1")).thenReturn(Optional.of(sample("待标注")));

        TuningDtos.AnnotationView view = service.assign(
                new TuningDtos.AssignRequest("smp1", "标注员小李", null));

        assertEquals("标注中", view.status());
        assertEquals("标注员小李", view.assignee());
        assertEquals("运营小王", view.assignedBy());
        verify(notificationService).notify(eq("标注员小李"), anyString(), anyString(), anyString(),
                anyString(), anyString());
    }

    @Test
    void assignBlockedWhenSampleAlreadyStored() {
        when(sampleRepository.findById("smp1")).thenReturn(Optional.of(sample("已入库")));

        BizException error = assertThrows(BizException.class,
                () -> service.assign(new TuningDtos.AssignRequest("smp1", "标注员小李", null)));
        assertEquals(409, error.getCode());
    }

    @Test
    void assignRejectsBlankAssignee() {
        BizException error = assertThrows(BizException.class,
                () -> service.assign(new TuningDtos.AssignRequest("smp1", "  ", null)));
        assertEquals(400, error.getCode());
    }

    @Test
    void assignRejectsMalformedDeadline() {
        when(sampleRepository.findById("smp1")).thenReturn(Optional.of(sample("待标注")));

        BizException error = assertThrows(BizException.class,
                () -> service.assign(new TuningDtos.AssignRequest("smp1", "小李", "2026/12/30")));
        assertEquals(400, error.getCode());
    }

    @Test
    void submitMovesToPendingReview() {
        TuningAnnotationEntity entity = annotation("标注中", "标注员小李");
        when(annotationRepository.findById("ann1")).thenReturn(Optional.of(entity));
        when(sampleRepository.findById("smp1")).thenReturn(Optional.of(sample("标注中")));
        ActorContext.set("标注员小李");

        TuningDtos.AnnotationView view = service.submit(new TuningDtos.SubmitRequest(
                "ann1", "存在付款条款缺失的风险。", "修正"));

        assertEquals("待质检", view.status());
        assertEquals("修正", view.judge());
    }

    @Test
    void submitRejectsOtherAssignee() {
        TuningAnnotationEntity entity = annotation("标注中", "标注员小李");
        when(annotationRepository.findById("ann1")).thenReturn(Optional.of(entity));
        ActorContext.set("另一个人");

        BizException error = assertThrows(BizException.class, () -> service.submit(
                new TuningDtos.SubmitRequest("ann1", "答案", "修正")));
        assertEquals(403, error.getCode());
    }

    @Test
    void submitRejectsUnknownJudge() {
        TuningAnnotationEntity entity = annotation("标注中", "运营小王");
        when(annotationRepository.findById("ann1")).thenReturn(Optional.of(entity));

        BizException error = assertThrows(BizException.class, () -> service.submit(
                new TuningDtos.SubmitRequest("ann1", "答案", "差不多")));
        assertEquals(400, error.getCode());
    }

    @Test
    void reviewApproveStoresSampleAndUpgradesQuality() {
        TuningAnnotationEntity entity = annotation("待质检", "标注员小李");
        entity.setResultText("存在付款条款缺失的风险。");
        TuningSampleEntity sample = sample("标注中");
        when(annotationRepository.findById("ann1")).thenReturn(Optional.of(entity));
        when(sampleRepository.findById("smp1")).thenReturn(Optional.of(sample));

        TuningDtos.AnnotationView view = service.review(
                new TuningDtos.ReviewRequest("ann1", true, "结论准确"));

        assertEquals("已完成", view.status());
        assertEquals("已入库", sample.getStatus());
        assertEquals("存在付款条款缺失的风险。", sample.getExpectText());
        assertTrue(sample.getQualityScore() >= 95);
    }

    @Test
    void reviewRejectRollsBackToAnnotating() {
        TuningAnnotationEntity entity = annotation("待质检", "标注员小李");
        TuningSampleEntity sample = sample("标注中");
        when(annotationRepository.findById("ann1")).thenReturn(Optional.of(entity));
        when(sampleRepository.findById("smp1")).thenReturn(Optional.of(sample));

        TuningDtos.AnnotationView view = service.review(
                new TuningDtos.ReviewRequest("ann1", false, "结论与原文不符，请重新核对"));

        assertEquals("标注中", view.status());
        assertEquals(1, view.rejectCount());
        // 样本回退到标注中，可再次提交，不会入库
        assertEquals("标注中", sample.getStatus());
        verify(notificationService).notify(eq("标注员小李"), anyString(), anyString(), anyString(),
                anyString(), anyString());
    }

    @Test
    void reviewRejectRequiresComment() {
        TuningAnnotationEntity entity = annotation("待质检", "标注员小李");
        when(annotationRepository.findById("ann1")).thenReturn(Optional.of(entity));
        when(sampleRepository.findById("smp1")).thenReturn(Optional.of(sample("标注中")));

        BizException error = assertThrows(BizException.class, () -> service.review(
                new TuningDtos.ReviewRequest("ann1", false, " ")));
        assertEquals(400, error.getCode());
    }

    @Test
    void reviewRejectsNonPendingTask() {
        TuningAnnotationEntity entity = annotation("标注中", "标注员小李");
        when(annotationRepository.findById("ann1")).thenReturn(Optional.of(entity));

        BizException error = assertThrows(BizException.class, () -> service.review(
                new TuningDtos.ReviewRequest("ann1", true, "通过")));
        assertEquals(409, error.getCode());
        verify(annotationRepository, never()).save(any());
    }

    @Test
    void mineScopeShowsMyTasksAndUnassignedBacklog() {
        TuningAnnotationEntity mine = annotation("标注中", "标注员小李");
        TuningAnnotationEntity other = annotation("标注中", "别人");
        other.setId("ann2");
        TuningAnnotationEntity backlog = annotation("待分配", null);
        backlog.setId("ann3");
        when(annotationRepository.findAllByOrderByCreatedAtDesc())
                .thenReturn(List.of(mine, other, backlog));
        when(sampleRepository.findById("smp1")).thenReturn(Optional.of(sample("标注中")));
        ActorContext.set("标注员小李");

        List<TuningDtos.AnnotationView> rows = service.list("mine", null);

        assertEquals(2, rows.size());
        verify(sampleRepository, org.mockito.Mockito.times(2)).findById("smp1");
    }

    @Test
    void annotateMissingSampleFails() {
        when(annotationRepository.findById("ann1"))
                .thenReturn(Optional.of(annotation("待质检", "小李")));
        when(sampleRepository.findById("smp1")).thenReturn(Optional.empty());

        BizException error = assertThrows(BizException.class, () -> service.review(
                new TuningDtos.ReviewRequest("ann1", true, "通过")));
        assertEquals(404, error.getCode());
    }
}

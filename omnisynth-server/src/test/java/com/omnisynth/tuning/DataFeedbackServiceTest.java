package com.omnisynth.tuning;

import com.omnisynth.audit.AuditService;
import com.omnisynth.chat.ChatMessageEntity;
import com.omnisynth.chat.ChatMessageRepository;
import com.omnisynth.chat.ChatSessionEntity;
import com.omnisynth.chat.ChatSessionRepository;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.TenantScope;
import com.omnisynth.engine.ExecutionEntity;
import com.omnisynth.engine.ExecutionRepository;
import com.omnisynth.feedback.FeedbackEntity;
import com.omnisynth.feedback.FeedbackRepository;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 数据回流单测（T-M13-02）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DataFeedbackServiceTest {

    @Mock
    private TuningSampleRepository sampleRepository;
    @Mock
    private ChatMessageRepository messageRepository;
    @Mock
    private ChatSessionRepository sessionRepository;
    @Mock
    private ExecutionRepository executionRepository;
    @Mock
    private FeedbackRepository feedbackRepository;
    @Mock
    private AuditService auditService;
    @Mock
    private TenantScope tenantScope;

    @InjectMocks
    private DataFeedbackService service;

    @BeforeEach
    void setUp() {
        ActorContext.set("张三");
        when(tenantScope.currentTenantId()).thenReturn("t-1");
        when(sampleRepository.count()).thenReturn(0L);
    }

    @AfterEach
    void tearDown() {
        ActorContext.clear();
    }

    private ChatSessionEntity session(String id) {
        ChatSessionEntity entity = new ChatSessionEntity();
        entity.setId(id);
        entity.setAgentId("a1");
        entity.setAgentName("合同助手");
        entity.setTitle("合同审查");
        entity.setOwner("李四");
        entity.setTenantId("t-1");
        return entity;
    }

    private ChatMessageEntity message(String role, String content, String feedback, String feedbackText) {
        ChatMessageEntity entity = new ChatMessageEntity();
        entity.setId("m-" + System.nanoTime());
        entity.setRole(role);
        entity.setContent(content);
        entity.setFeedback(feedback);
        entity.setFeedbackText(feedbackText);
        entity.setCreatedAt(LocalDateTime.now());
        return entity;
    }

    @Test
    void collectChatIngestsLikeAsPositiveSample() {
        when(sessionRepository.findAll()).thenReturn(List.of(session("s1")));
        when(messageRepository.findBySessionIdOrderByCreatedAtAsc("s1")).thenReturn(List.of(
                message("user", "这份合同有什么风险？", null, null),
                message("assistant", "存在付款条款缺失的风险。", "up", null)));
        when(sampleRepository.existsByDedupKey(anyString())).thenReturn(false);
        when(feedbackRepository.findAllByOrderByCreatedAtDesc()).thenReturn(List.of());

        int created = service.collect("chat");

        assertEquals(1, created);
        verify(sampleRepository).save(any(TuningSampleEntity.class));
    }

    @Test
    void collectSkipsDuplicateSample() {
        when(sessionRepository.findAll()).thenReturn(List.of(session("s1")));
        when(messageRepository.findBySessionIdOrderByCreatedAtAsc("s1")).thenReturn(List.of(
                message("user", "问题", null, null),
                message("assistant", "回答", "up", null)));
        // 已回流过：幂等，不重复入库
        when(sampleRepository.existsByDedupKey(anyString())).thenReturn(true);

        assertEquals(0, service.collect("chat"));
        verify(sampleRepository, never()).save(any(TuningSampleEntity.class));
    }

    @Test
    void collectChatIngestsCorrectionWithExpectation() {
        when(sessionRepository.findAll()).thenReturn(List.of(session("s1")));
        when(messageRepository.findBySessionIdOrderByCreatedAtAsc("s1")).thenReturn(List.of(
                message("user", "赔偿上限是多少？", null, null),
                message("assistant", "没有上限。", "down", "应为合同总额的 20%")));
        when(sampleRepository.existsByDedupKey(anyString())).thenReturn(false);
        when(feedbackRepository.findAllByOrderByCreatedAtDesc()).thenReturn(List.of());

        assertEquals(1, service.collect("chat"));
        verify(sampleRepository).save(any(TuningSampleEntity.class));
    }

    @Test
    void collectIgnoresDownFeedbackWithoutReason() {
        when(sessionRepository.findAll()).thenReturn(List.of(session("s1")));
        when(messageRepository.findBySessionIdOrderByCreatedAtAsc("s1")).thenReturn(List.of(
                message("user", "问题", null, null),
                message("assistant", "回答", "down", "  ")));
        when(sampleRepository.existsByDedupKey(anyString())).thenReturn(false);

        // 只有情绪没有原因，没有可学习内容
        assertEquals(0, service.collect("chat"));
    }

    @Test
    void collectTaskOnlyTakesSuccessfulExecution() {
        ExecutionEntity execution = new ExecutionEntity();
        execution.setId("e1");
        execution.setWorkflowName("季度报表");
        execution.setStatus("SUCCESS");
        execution.setGoal("生成季度报表");
        execution.setOutputJson("{\"file\":\"q3.xlsx\"}");
        execution.setInitiator("王五");
        execution.setTenantId("t-1");
        when(executionRepository.findTop50ByStatusOrderByStartedAtDesc("SUCCESS"))
                .thenReturn(List.of(execution));
        when(sampleRepository.existsByDedupKey(anyString())).thenReturn(false);

        assertEquals(1, service.collect("task"));
    }

    @Test
    void createManualRejectsDuplicatedSource() {
        when(sampleRepository.existsByDedupKey(anyString())).thenReturn(true);
        TuningDtos.FeedbackRequest request = new TuningDtos.FeedbackRequest(
                "chat", "m1", "点赞", "问", "答", null, null);

        BizException error = assertThrows(BizException.class, () -> service.createManual(request));
        assertEquals(409, error.getCode());
    }

    @Test
    void createManualRejectsUnknownSignal() {
        TuningDtos.FeedbackRequest request = new TuningDtos.FeedbackRequest(
                "chat", "m1", "随便", "问", "答", null, null);

        BizException error = assertThrows(BizException.class, () -> service.createManual(request));
        assertEquals(400, error.getCode());
    }

    @Test
    void createManualPersistsSampleWithOwner() {
        when(sampleRepository.existsByDedupKey(anyString())).thenReturn(false);
        when(sampleRepository.save(any(TuningSampleEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        TuningDtos.SampleView view = service.createManual(new TuningDtos.FeedbackRequest(
                "task", "e9", "采纳", "写周报", "已生成", null, "办公"));

        assertEquals("采纳", view.feedbackType());
        assertEquals("张三", view.owner());
        assertEquals("待标注", view.status());
    }

    @Test
    void discardBlockedWhenSampleAlreadyStored() {
        TuningSampleEntity entity = new TuningSampleEntity();
        entity.setId("smp1");
        entity.setStatus("已入库");
        when(sampleRepository.findById("smp1")).thenReturn(Optional.of(entity));

        BizException error = assertThrows(BizException.class, () -> service.discard("smp1", "质量差"));
        assertEquals(409, error.getCode());
    }

    @Test
    void discardMarksSampleAbandoned() {
        TuningSampleEntity entity = new TuningSampleEntity();
        entity.setId("smp1");
        entity.setStatus("待标注");
        when(sampleRepository.findById("smp1")).thenReturn(Optional.of(entity));
        when(sampleRepository.save(any(TuningSampleEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        TuningDtos.SampleView view = service.discard("smp1", "内容为空");

        assertEquals("已废弃", view.status());
        verify(auditService).success(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void statsComputesReadyRate() {
        when(sampleRepository.count()).thenReturn(10L);
        when(sampleRepository.countByFeedbackType("点赞")).thenReturn(4L);
        when(sampleRepository.countByFeedbackType("采纳")).thenReturn(3L);
        when(sampleRepository.countByFeedbackType("纠错")).thenReturn(3L);
        when(sampleRepository.countByStatus("已入库")).thenReturn(5L);
        when(sampleRepository.countByStatus("待标注")).thenReturn(2L);

        TuningDtos.SampleStatsView stats = service.stats();

        assertEquals(10, stats.total());
        assertEquals(50.0, stats.readyRate());
        assertTrue(stats.ready() == 5);
    }
}

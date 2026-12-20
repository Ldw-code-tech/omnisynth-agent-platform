package com.omnisynth.governance.gray;

import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.common.BizException;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.engine.ExecutionEntity;
import com.omnisynth.engine.ExecutionRepository;
import com.omnisynth.feedback.FeedbackEntity;
import com.omnisynth.feedback.FeedbackRepository;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * 灰度观测单测（T-M15-04 灰度组 vs 基线组同口径对比）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class GrayObservationServiceTest {

    @Mock
    private GrayReleaseRepository releaseRepository;
    @Mock
    private AgentRepository agentRepository;
    @Mock
    private ExecutionRepository executionRepository;
    @Mock
    private FeedbackRepository feedbackRepository;

    private GrayObservationService service;

    private static final LocalDateTime SPLIT = LocalDateTime.of(2026, 12, 10, 10, 0);

    private int seq = 0;

    @BeforeEach
    void setUp() {
        OmniProperties properties = new OmniProperties();
        properties.getEval().setTokenPricePerK(0.002);
        AgentEntity agent = new AgentEntity();
        agent.setId("agent-1");
        agent.setName("销售分析助手");
        when(agentRepository.findById("agent-1")).thenReturn(Optional.of(agent));
        service = new GrayObservationService(releaseRepository, agentRepository, executionRepository,
                feedbackRepository, properties);
    }

    private GrayReleaseEntity release() {
        GrayReleaseEntity entity = new GrayReleaseEntity();
        entity.setId("gray-1");
        entity.setTargetType("AGENT");
        entity.setTargetId("agent-1");
        entity.setTargetName("销售分析助手");
        entity.setStatus("灰度中");
        entity.setRatio(20);
        entity.setGrayVersion("v2");
        entity.setBaselineVersion("v1");
        entity.setLastAdjustedAt(SPLIT);
        entity.setCreatedAt(SPLIT.minusDays(1));
        return entity;
    }

    private ExecutionEntity execution(LocalDateTime at, String status, long durationMs, long tokens) {
        ExecutionEntity entity = new ExecutionEntity();
        // ID 用递增序号：同一分钟内的多条记录用时间戳会撞成重复 ID
        entity.setId("exec-" + (seq++));
        entity.setWorkflowId("agent-1");
        entity.setWorkflowName("销售分析助手");
        entity.setAgentId("agent-1");
        entity.setStatus(status);
        entity.setStartedAt(at);
        entity.setDurationMs(durationMs);
        entity.setUsedTokens(tokens);
        return entity;
    }

    private FeedbackEntity feedback(LocalDateTime at, int rating) {
        FeedbackEntity entity = new FeedbackEntity();
        entity.setId("fb-" + at.toEpochSecond(java.time.ZoneOffset.UTC) + rating);
        entity.setSessionId("s-1");
        entity.setAgentId("agent-1");
        entity.setUserId("u-1");
        entity.setRating(rating);
        entity.setCreatedAt(at);
        return entity;
    }

    @Test
    void splitsByAdjustTimeAndComparesBothSides() {
        when(releaseRepository.findByTargetTypeAndTargetId("AGENT", "agent-1"))
                .thenReturn(Optional.of(release()));
        AgentEntity agent = new AgentEntity();
        agent.setId("agent-1");
        agent.setName("销售分析助手");
        when(agentRepository.findById("agent-1")).thenReturn(Optional.of(agent));
        when(executionRepository.findTop50ByOrderByStartedAtDesc()).thenReturn(List.of(
                // 灰度组：2 次，1 次成功
                execution(SPLIT.plusHours(1), "SUCCESS", 2000, 1000),
                execution(SPLIT.plusHours(2), "FAILED", 4000, 1000),
                // 基线组：2 次全成功
                execution(SPLIT.minusHours(1), "SUCCESS", 1000, 500),
                execution(SPLIT.minusHours(2), "SUCCESS", 1000, 500)));
        when(feedbackRepository.findByAgentIdOrderByCreatedAtDesc("agent-1")).thenReturn(List.of(
                feedback(SPLIT.plusHours(3), 2),
                feedback(SPLIT.minusHours(3), 5)));

        GrayDtos.ObservationView view = service.observe("AGENT", "agent-1");

        assertEquals(2, view.gray().total());
        assertEquals(0.5, view.gray().successRate());
        assertEquals(3000, view.gray().avgLatencyMs());
        // 2000 token × 0.002 / 1000
        assertEquals(0.004, view.gray().totalCost());
        assertEquals(1, view.gray().negativeCount());

        assertEquals(2, view.baseline().total());
        assertEquals(1.0, view.baseline().successRate());
        assertEquals(1000, view.baseline().avgLatencyMs());
        assertEquals(0, view.baseline().negativeCount());
    }

    @Test
    void flagsRegressionWhenSuccessDrops() {
        when(releaseRepository.findByTargetTypeAndTargetId("AGENT", "agent-1"))
                .thenReturn(Optional.of(release()));
        // 灰度组 12 条（3 成）+ 基线组 12 条（全成）
        List<ExecutionEntity> rows = new java.util.ArrayList<>();
        for (int i = 0; i < 12; i++) {
            rows.add(execution(SPLIT.plusMinutes(i * 3 + 1), i < 3 ? "SUCCESS" : "FAILED", 500, 100));
            rows.add(execution(SPLIT.minusMinutes(i * 3 + 1), "SUCCESS", 500, 100));
        }
        when(executionRepository.findTop50ByOrderByStartedAtDesc()).thenReturn(rows);
        when(feedbackRepository.findByAgentIdOrderByCreatedAtDesc("agent-1")).thenReturn(List.of());

        GrayDtos.ObservationView view = service.observe("AGENT", "agent-1");

        assertTrue(view.notes().stream().anyMatch(n -> n.contains("建议回滚")));
    }

    @Test
    void flagsLatencyRegressionAboveFiftyPercent() {
        when(releaseRepository.findByTargetTypeAndTargetId("AGENT", "agent-1"))
                .thenReturn(Optional.of(release()));
        List<ExecutionEntity> rows = new java.util.ArrayList<>();
        for (int i = 0; i < 10; i++) {
            rows.add(execution(SPLIT.plusMinutes(i * 3 + 1), "SUCCESS", 2000, 100));
            rows.add(execution(SPLIT.minusMinutes(i * 3 + 1), "SUCCESS", 1000, 100));
        }
        when(executionRepository.findTop50ByOrderByStartedAtDesc()).thenReturn(rows);
        when(feedbackRepository.findByAgentIdOrderByCreatedAtDesc("agent-1")).thenReturn(List.of());

        GrayDtos.ObservationView view = service.observe("AGENT", "agent-1");

        assertTrue(view.notes().stream().anyMatch(n -> n.contains("性能退化")));
    }

    @Test
    void emptySamplesAreReportedNotInvented() {
        when(releaseRepository.findByTargetTypeAndTargetId("AGENT", "agent-1"))
                .thenReturn(Optional.of(release()));
        when(executionRepository.findTop50ByOrderByStartedAtDesc()).thenReturn(List.of());
        when(feedbackRepository.findByAgentIdOrderByCreatedAtDesc("agent-1")).thenReturn(List.of());

        GrayDtos.ObservationView view = service.observe("AGENT", "agent-1");

        assertEquals(0, view.gray().total());
        assertEquals(0, view.baseline().total());
        assertTrue(view.notes().stream().anyMatch(n -> n.contains("暂无可对比样本")));
    }

    @Test
    void missingPolicyRaises404() {
        when(releaseRepository.findByTargetTypeAndTargetId("AGENT", "ghost")).thenReturn(Optional.empty());

        BizException error = assertThrows(BizException.class, () -> service.observe("AGENT", "ghost"));

        assertEquals(404, error.getCode());
    }
}

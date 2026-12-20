package com.omnisynth.governance.gray;

import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.common.BizException;
import com.omnisynth.engine.ExecutionEntity;
import com.omnisynth.engine.ExecutionRepository;
import com.omnisynth.feedback.FeedbackEntity;
import com.omnisynth.feedback.FeedbackRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 灰度观测（M15 / T-M15-04）。
 *
 * <p>放量决策必须有数据支撑：本服务把「灰度组」与「基线组」放在同一口径下对比
 * 成功率、平均耗时、成本与差评率，任一项显著劣化都应在面板上明确提示。</p>
 *
 * <p>口径说明（与 M10 trace 对齐）：
 * 成本取 {@code os_execution.usedTokens} × 单价，单价沿用 {@code omni.eval.token-price-per-k}，
 * 与评测看板同一配置项，避免同一系统里出现两套成本口径。</p>
 *
 * <p>局限：{@code os_execution} 没有版本列（一期建表即如此），
 * 因此本服务按「时间窗」切分灰度组与基线组——灰度开始时间之后为灰度组，
 * 之前为基线组，并在 notes 里如实标注这一口径，不伪造精确分组。</p>
 */
@Service
public class GrayObservationService {

    /** 差评阈值：3 分及以下视为差评 */
    private static final int NEGATIVE_RATING = 3;

    private static final java.time.format.DateTimeFormatter TIME_FMT =
            java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final GrayReleaseRepository releaseRepository;
    private final AgentRepository agentRepository;
    private final ExecutionRepository executionRepository;
    private final FeedbackRepository feedbackRepository;
    private final com.omnisynth.config.OmniProperties properties;

    public GrayObservationService(GrayReleaseRepository releaseRepository, AgentRepository agentRepository,
                                  ExecutionRepository executionRepository, FeedbackRepository feedbackRepository,
                                  com.omnisynth.config.OmniProperties properties) {
        this.releaseRepository = releaseRepository;
        this.agentRepository = agentRepository;
        this.executionRepository = executionRepository;
        this.feedbackRepository = feedbackRepository;
        this.properties = properties;
    }

    @Transactional(readOnly = true)
    public GrayDtos.ObservationView observe(String targetType, String targetId) {
        String type = targetType == null ? GrayReleaseService.TYPE_AGENT
                : targetType.trim().toUpperCase(java.util.Locale.ROOT);
        GrayReleaseEntity release = releaseRepository.findByTargetTypeAndTargetId(type, targetId)
                .orElseThrow(() -> BizException.notFound("该对象尚未配置放量策略"));

        AgentEntity agent = GrayReleaseService.TYPE_AGENT.equals(type)
                ? agentRepository.findById(targetId).orElse(null) : null;
        String name = agent != null ? agent.getName() : release.getTargetName();

        // 切分点：最近一次调档时间即灰度开始时间；没有调档记录时用策略创建时间
        LocalDateTime splitAt = release.getLastAdjustedAt() != null
                ? release.getLastAdjustedAt() : release.getCreatedAt();

        List<ExecutionEntity> executions = agent == null ? List.of()
                : executionRepository.findTop50ByOrderByStartedAtDesc().stream()
                .filter(e -> targetId.equals(e.getAgentId()))
                .toList();
        List<FeedbackEntity> feedbacks = feedbackRepository.findByAgentIdOrderByCreatedAtDesc(targetId);

        GrayDtos.MetricSide gray = side("灰度组", executions, feedbacks, splitAt, true);
        GrayDtos.MetricSide baseline = side("基线组", executions, feedbacks, splitAt, false);

        List<String> notes = new ArrayList<>();
        notes.add("成本口径：usedTokens × omni.eval.token-price-per-k，与评测看板同源");
        notes.add("分组口径：以最近一次调档时间 "
                + (splitAt == null ? "未知" : splitAt.format(TIME_FMT)) + " 为界，之后为灰度组、之前为基线组");
        if (executions.isEmpty() && feedbacks.isEmpty()) {
            notes.add("暂无可对比样本：灰度刚开始或对象尚未产生调用，不据此下结论");
        } else if (gray.total() < 10 || baseline.total() < 10) {
            notes.add("样本不足 10 条，指标波动大，建议继续观察后再决定是否放全量");
        }
        if (baseline.total() > 0 && gray.total() > 0 && gray.successRate() + 0.05 < baseline.successRate()) {
            notes.add("灰度组成功率低于基线 5 个百分点以上，建议回滚");
        }
        if (baseline.avgLatencyMs() > 0 && gray.avgLatencyMs() > baseline.avgLatencyMs() * 1.5) {
            notes.add("灰度组平均耗时超过基线 50%，请检查新版本是否存在性能退化");
        }

        return new GrayDtos.ObservationView(type, targetId, name, release.getGrayVersion(),
                release.getBaselineVersion(), release.getRatio(), gray, baseline, notes);
    }

    /** 计算一侧指标：after=true 取切分点之后（灰度组），否则取之前（基线组） */
    private GrayDtos.MetricSide side(String label, List<ExecutionEntity> executions,
                                     List<FeedbackEntity> feedbacks, LocalDateTime splitAt, boolean after) {
        double price = properties.getEval().getTokenPricePerK();
        long total = 0;
        long success = 0;
        long latencySum = 0;
        long tokens = 0;
        for (ExecutionEntity execution : executions) {
            LocalDateTime at = execution.getStartedAt();
            if (at == null || splitAt == null) {
                continue;
            }
            boolean inSide = after ? !at.isBefore(splitAt) : at.isBefore(splitAt);
            if (!inSide) {
                continue;
            }
            total++;
            if ("SUCCESS".equals(execution.getStatus())) {
                success++;
            }
            latencySum += execution.getDurationMs();
            tokens += execution.getUsedTokens();
        }

        long negative = 0;
        long feedbackCount = 0;
        for (FeedbackEntity feedback : feedbacks) {
            LocalDateTime at = feedback.getCreatedAt();
            if (at == null || splitAt == null) {
                continue;
            }
            boolean inSide = after ? !at.isBefore(splitAt) : at.isBefore(splitAt);
            if (!inSide) {
                continue;
            }
            feedbackCount++;
            if (feedback.getRating() <= NEGATIVE_RATING) {
                negative++;
            }
        }

        double successRate = total == 0 ? 0 : round(success * 1.0 / total);
        double avgLatency = total == 0 ? 0 : round(latencySum * 1.0 / total);
        double cost = price <= 0 ? 0 : round(tokens * price / 1000.0);
        double negativeRate = feedbackCount == 0 ? 0 : round(negative * 1.0 / feedbackCount);
        return new GrayDtos.MetricSide(label, total, success, successRate, avgLatency, cost,
                negative, negativeRate);
    }

    private double round(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }
}

package com.omnisynth.tuning;

import com.omnisynth.audit.AuditService;
import com.omnisynth.chat.ChatMessageEntity;
import com.omnisynth.chat.ChatMessageRepository;
import com.omnisynth.chat.ChatSessionEntity;
import com.omnisynth.chat.ChatSessionRepository;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.common.TenantScope;
import com.omnisynth.engine.ExecutionEntity;
import com.omnisynth.engine.ExecutionRepository;
import com.omnisynth.feedback.FeedbackEntity;
import com.omnisynth.feedback.FeedbackRepository;
import com.omnisynth.tuning.entity.TuningSampleEntity;
import com.omnisynth.tuning.entity.TuningSampleRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * 数据回流服务（T-M13-02）。
 *
 * <p>把用户真实使用中产生的三类信号沉淀为可训练语料：</p>
 * <ul>
 *   <li><b>点赞</b>：会话消息 {@code feedback=up}，视为高质量正例；</li>
 *   <li><b>采纳</b>：任务 / 工作流执行成功且未被用户放弃，视为任务级正例；</li>
 *   <li><b>纠错</b>：会话消息 {@code feedback=down} 且填写了点踩原因，
 *       原因即「期望输出」的线索，交标注环节修正。</li>
 * </ul>
 *
 * <p>去重：同一来源（会话+消息 / 执行）同一信号只回流一次，靠 dedupKey 唯一键在入库前拦住，
 * 采集可重复执行（幂等）。每条样本都保留 sourceType/sourceId/sourceFeedbackId，
 * 支持从样本反查原始会话或执行。</p>
 */
@Service
public class DataFeedbackService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /** 回流信号与质量分：点赞/采纳为强正例，纠错作为负例进入标注修正 */
    private static final String LIKE = "点赞";
    private static final String ADOPT = "采纳";
    private static final String CORRECTION = "纠错";

    private final TuningSampleRepository sampleRepository;
    private final ChatMessageRepository messageRepository;
    private final ChatSessionRepository sessionRepository;
    private final ExecutionRepository executionRepository;
    private final FeedbackRepository feedbackRepository;
    private final AuditService auditService;
    private final TenantScope tenantScope;

    public DataFeedbackService(TuningSampleRepository sampleRepository,
                               ChatMessageRepository messageRepository,
                               ChatSessionRepository sessionRepository,
                               ExecutionRepository executionRepository,
                               FeedbackRepository feedbackRepository,
                               AuditService auditService,
                               TenantScope tenantScope) {
        this.sampleRepository = sampleRepository;
        this.messageRepository = messageRepository;
        this.sessionRepository = sessionRepository;
        this.executionRepository = executionRepository;
        this.feedbackRepository = feedbackRepository;
        this.auditService = auditService;
        this.tenantScope = tenantScope;
    }

    /**
     * 批量采集：扫描全部会话消息与成功执行，把未回流过的信号入库。
     * 返回本次新增条数；重复执行不会产生重复样本。
     */
    @Transactional
    public int collect(String sourceType) {
        int created = 0;
        String scope = sourceType == null ? "" : sourceType.trim().toLowerCase(Locale.ROOT);
        if (scope.isEmpty() || "chat".equals(scope)) {
            created += collectChat();
        }
        if (scope.isEmpty() || "task".equals(scope)) {
            created += collectTask();
        }
        auditService.success("采集调优样本", "数据回流", "调优", "本次新增 " + created + " 条样本");
        return created;
    }

    /** 会话信号回流：点赞 → 正例，点踩 + 原因 → 纠错样本 */
    private int collectChat() {
        int created = 0;
        for (ChatSessionEntity session : sessionRepository.findAll()) {
            List<ChatMessageEntity> messages = messageRepository.findBySessionIdOrderByCreatedAtAsc(session.getId());
            for (int i = 0; i < messages.size(); i++) {
                ChatMessageEntity message = messages.get(i);
                String signal = signalOf(message);
                if (signal == null) {
                    continue;
                }
                String input = previousUserContent(messages, i);
                String dedupKey = key("chat", message.getId(), signal);
                if (sampleRepository.existsByDedupKey(dedupKey)) {
                    continue;
                }
                FeedbackEntity feedback = latestFeedbackOf(session.getId());
                TuningSampleEntity entity = new TuningSampleEntity();
                entity.setId(Ids.next("smp"));
                entity.setSourceType("chat");
                entity.setSourceId(message.getId());
                entity.setSourceFeedbackId(feedback == null ? null : feedback.getId());
                entity.setSessionId(session.getId());
                entity.setAgentId(session.getAgentId());
                entity.setFeedbackType(signal);
                entity.setInputText(limit(input, 4000));
                entity.setOutputText(limit(message.getContent(), 4000));
                entity.setExpectText(CORRECTION.equals(signal) ? limit(message.getFeedbackText(), 2000) : null);
                entity.setQualityScore(scoreOf(signal));
                entity.setStatus("待标注");
                entity.setDedupKey(dedupKey);
                entity.setScene(session.getAgentName());
                entity.setOwner(session.getOwner());
                entity.setTenantId(session.getTenantId() == null || session.getTenantId().isBlank()
                        ? tenantScope.currentTenantId() : session.getTenantId());
                entity.setCreatedAt(LocalDateTime.now());
                entity.setUpdatedAt(LocalDateTime.now());
                sampleRepository.save(entity);
                created++;
            }
        }
        return created;
    }

    /**
     * 任务信号回流：成功执行视为「被采纳」。
     *
     * <p>只采成功执行：失败执行没有可学习的输出，强行回流会污染训练集。
     * 同一执行只回流一次，用户后续再次重跑也不会重复计数。</p>
     */
    private int collectTask() {
        int created = 0;
        for (ExecutionEntity execution : executionRepository.findTop50ByStatusOrderByStartedAtDesc("SUCCESS")) {
            String dedupKey = key("task", execution.getId(), ADOPT);
            if (sampleRepository.existsByDedupKey(dedupKey)) {
                continue;
            }
            TuningSampleEntity entity = new TuningSampleEntity();
            entity.setId(Ids.next("smp"));
            entity.setSourceType("task");
            entity.setSourceId(execution.getId());
            entity.setSessionId(null);
            entity.setAgentId(execution.getAgentId());
            entity.setFeedbackType(ADOPT);
            entity.setInputText(limit(execution.getGoal() != null ? execution.getGoal() : execution.getInputJson(), 4000));
            entity.setOutputText(limit(execution.getOutputJson(), 4000));
            entity.setQualityScore(scoreOf(ADOPT));
            entity.setStatus("待标注");
            entity.setDedupKey(dedupKey);
            entity.setScene(execution.getWorkflowName());
            entity.setOwner(execution.getInitiator());
            entity.setTenantId(execution.getTenantId() == null || execution.getTenantId().isBlank()
                    ? tenantScope.currentTenantId() : execution.getTenantId());
            entity.setCreatedAt(LocalDateTime.now());
            entity.setUpdatedAt(LocalDateTime.now());
            sampleRepository.save(entity);
            created++;
        }
        return created;
    }

    /** 手动回流：运营从指定会话消息或执行补录一条样本 */
    @Transactional
    public TuningDtos.SampleView createManual(TuningDtos.FeedbackRequest request) {
        String signal = normalizeSignal(request.feedbackType());
        String dedupKey = key(request.sourceType(), request.sourceId(), signal);
        if (sampleRepository.existsByDedupKey(dedupKey)) {
            throw BizException.conflict("该来源已回流过「" + signal + "」样本，无需重复提交");
        }
        TuningSampleEntity entity = new TuningSampleEntity();
        entity.setId(Ids.next("smp"));
        entity.setSourceType(request.sourceType());
        entity.setSourceId(request.sourceId());
        entity.setFeedbackType(signal);
        entity.setInputText(limit(request.inputText(), 4000));
        entity.setOutputText(limit(request.outputText(), 4000));
        entity.setExpectText(limit(request.expectText(), 2000));
        entity.setQualityScore(scoreOf(signal));
        entity.setStatus("待标注");
        entity.setDedupKey(dedupKey);
        entity.setScene(request.scene());
        entity.setOwner(ActorContext.get());
        entity.setTenantId(tenantScope.currentTenantId());
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        sampleRepository.save(entity);
        auditService.success("手动回流样本", entity.getId(), "调优", "信号 " + signal);
        return toView(entity);
    }

    /** 样本列表：status / feedbackType 均可选过滤 */
    @Transactional(readOnly = true)
    public List<TuningDtos.SampleView> samples(String status, String feedbackType) {
        List<TuningSampleEntity> rows;
        if (status != null && !status.isBlank()) {
            rows = sampleRepository.findByStatusOrderByCreatedAtDesc(status);
        } else if (feedbackType != null && !feedbackType.isBlank()) {
            rows = sampleRepository.findByFeedbackTypeOrderByCreatedAtDesc(feedbackType);
        } else {
            rows = sampleRepository.findAllByOrderByCreatedAtDesc();
        }
        return rows.stream().map(this::toView).toList();
    }

    @Transactional(readOnly = true)
    public TuningDtos.SampleStatsView stats() {
        long total = sampleRepository.count();
        long likes = sampleRepository.countByFeedbackType(LIKE);
        long adopted = sampleRepository.countByFeedbackType(ADOPT);
        long corrections = sampleRepository.countByFeedbackType(CORRECTION);
        long ready = sampleRepository.countByStatus("已入库");
        long pending = sampleRepository.countByStatus("待标注");
        double rate = total == 0 ? 0 : Math.round(ready * 1000.0 / total) / 10.0;
        return new TuningDtos.SampleStatsView(total, likes, adopted, corrections, ready, pending, rate);
    }

    /** 废弃样本：标注判定「无法学习」的样本从训练集中剔除，但不删除，保留追溯 */
    @Transactional
    public TuningDtos.SampleView discard(String id, String reason) {
        TuningSampleEntity entity = sampleRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("样本不存在：" + id));
        if ("已入库".equals(entity.getStatus())) {
            throw BizException.conflict("已入库样本不可废弃，请先确认是否已在微调任务中使用");
        }
        entity.setStatus("已废弃");
        entity.setUpdatedAt(LocalDateTime.now());
        sampleRepository.save(entity);
        auditService.success("废弃调优样本", entity.getId(), "调优",
                reason == null || reason.isBlank() ? "未填写原因" : reason);
        return toView(entity);
    }

    // ---------------- 内部工具 ----------------

    /** 消息反馈 → 回流信号；未评价返回 null */
    private String signalOf(ChatMessageEntity message) {
        if (!"assistant".equals(message.getRole())) {
            return null;
        }
        if ("up".equals(message.getFeedback())) {
            return LIKE;
        }
        if ("down".equals(message.getFeedback())
                && message.getFeedbackText() != null && !message.getFeedbackText().isBlank()) {
            // 只点踩不写原因属于「情绪信号」，没有可学习内容，不入样本
            return CORRECTION;
        }
        return null;
    }

    /** 取该助手回复前最近的一条用户输入，构成输入-输出对 */
    private String previousUserContent(List<ChatMessageEntity> messages, int index) {
        for (int i = index - 1; i >= 0; i--) {
            if ("user".equals(messages.get(i).getRole())) {
                return messages.get(i).getContent();
            }
        }
        return "";
    }

    private FeedbackEntity latestFeedbackOf(String sessionId) {
        return feedbackRepository.findAllByOrderByCreatedAtDesc().stream()
                .filter(row -> sessionId.equals(row.getSessionId()))
                .findFirst()
                .orElse(null);
    }

    private String normalizeSignal(String raw) {
        if (LIKE.equals(raw) || ADOPT.equals(raw) || CORRECTION.equals(raw)) {
            return raw;
        }
        throw BizException.badRequest("回流信号仅支持：点赞 / 采纳 / 纠错");
    }

    private int scoreOf(String signal) {
        if (LIKE.equals(signal)) {
            return 90;
        }
        if (ADOPT.equals(signal)) {
            return 85;
        }
        return 60;
    }

    private String key(String sourceType, String sourceId, String signal) {
        return sourceType + ":" + sourceId + ":" + signal;
    }

    private String limit(String text, int max) {
        if (text == null) {
            return null;
        }
        return text.length() <= max ? text : text.substring(0, max);
    }

    private TuningDtos.SampleView toView(TuningSampleEntity entity) {
        return new TuningDtos.SampleView(entity.getId(), entity.getSourceType(), entity.getSourceId(),
                entity.getSourceFeedbackId(), entity.getSessionId(), entity.getAgentId(),
                entity.getFeedbackType(), entity.getInputText(), entity.getOutputText(),
                entity.getExpectText(), entity.getQualityScore(), entity.getStatus(),
                entity.getScene(), entity.getOwner(),
                entity.getCreatedAt() == null ? "" : entity.getCreatedAt().format(TIME_FMT));
    }
}

package com.omnisynth.feedback;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.audit.AuditService;
import com.omnisynth.auth.UserEntity;
import com.omnisynth.auth.UserRepository;
import com.omnisynth.chat.ChatSessionEntity;
import com.omnisynth.chat.ChatSessionRepository;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 反馈中心服务：会话评价、列表与满意度统计。
 */
@Service
public class FeedbackService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final FeedbackRepository repository;
    private final ChatSessionRepository sessionRepository;
    private final AgentRepository agentRepository;
    private final UserRepository userRepository;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public FeedbackService(FeedbackRepository repository, ChatSessionRepository sessionRepository,
                           AgentRepository agentRepository, UserRepository userRepository,
                           AuditService auditService, ObjectMapper objectMapper) {
        this.repository = repository;
        this.sessionRepository = sessionRepository;
        this.agentRepository = agentRepository;
        this.userRepository = userRepository;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public FeedbackDtos.View create(FeedbackDtos.CreateRequest request) {
        ChatSessionEntity session = sessionRepository.findById(request.sessionId())
                .orElseThrow(() -> BizException.notFound("会话不存在：" + request.sessionId()));
        FeedbackEntity entity = new FeedbackEntity();
        entity.setId(Ids.next("fb"));
        entity.setSessionId(session.getId());
        entity.setAgentId(session.getAgentId());
        entity.setAgentName(session.getAgentName());
        entity.setUserId(ActorContext.get());
        entity.setRating(request.rating());
        entity.setTagsJson(write(request.tags()));
        entity.setComment(request.comment() == null ? "" : request.comment().trim());
        entity.setTenantId("t-1");
        entity.setCreatedAt(LocalDateTime.now());
        repository.save(entity);
        refreshAgentSatisfaction(session.getAgentId());
        auditService.success("提交会话评价", session.getTitle(), "会话", "评分 " + request.rating());
        return toView(entity);
    }

    /** scope=mine 仅本人；all 仅管理员 / 审计可查看 */
    @Transactional(readOnly = true)
    public List<FeedbackDtos.View> list(String scope) {
        String actor = ActorContext.get();
        boolean all = "all".equalsIgnoreCase(scope);
        if (all && !canReviewAll(actor)) {
            throw new BizException(403, "仅管理员或审计角色可查看全部评价");
        }
        List<FeedbackEntity> rows = all
                ? repository.findAllByOrderByCreatedAtDesc()
                : repository.findByUserIdOrderByCreatedAtDesc(actor);
        return rows.stream().map(this::toView).toList();
    }

    @Transactional(readOnly = true)
    public FeedbackDtos.StatsView stats() {
        List<FeedbackEntity> rows = repository.findAll();
        long total = rows.size();
        double average = rows.stream().mapToInt(FeedbackEntity::getRating).average().orElse(0);
        long positive = rows.stream().filter(r -> r.getRating() >= 4).count();
        long negative = rows.stream().filter(r -> r.getRating() <= 2).count();
        double rate = total == 0 ? 0 : Math.round(positive * 1000.0 / total) / 10.0;
        return new FeedbackDtos.StatsView(total, Math.round(average * 10) / 10.0, positive, negative, rate);
    }

    /** 评价回写智能体满意度：取该智能体近 100 条评价的均值 */
    private void refreshAgentSatisfaction(String agentId) {
        if (agentId == null || agentId.isBlank()) {
            return;
        }
        agentRepository.findById(agentId).ifPresent(agent -> {
            List<FeedbackEntity> rows = repository.findByAgentIdOrderByCreatedAtDesc(agentId);
            double avg = rows.stream().limit(100).mapToInt(FeedbackEntity::getRating).average().orElse(0);
            agent.setSatisfaction(Math.round(avg * 10) / 10.0);
            agent.setUpdatedAt(LocalDateTime.now());
            agentRepository.save(agent);
        });
    }

    private boolean canReviewAll(String actor) {
        String role = userRepository.findFirstByName(actor).map(UserEntity::getRole).orElse("");
        return "admin".equals(role) || "auditor".equals(role) || "operator".equals(role);
    }

    private FeedbackDtos.View toView(FeedbackEntity entity) {
        return new FeedbackDtos.View(entity.getId(), entity.getSessionId(), entity.getAgentId(),
                entity.getAgentName(), entity.getUserId(), entity.getRating(),
                readList(entity.getTagsJson()), entity.getComment(),
                entity.getCreatedAt() == null ? "" : entity.getCreatedAt().format(TIME_FMT));
    }

    private List<String> readList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }

    private String write(List<String> values) {
        try {
            return objectMapper.writeValueAsString(values == null ? List.of() : values);
        } catch (Exception e) {
            return "[]";
        }
    }
}

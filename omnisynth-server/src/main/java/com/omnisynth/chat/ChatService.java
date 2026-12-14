package com.omnisynth.chat;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.governance.GovernanceService;
import com.omnisynth.model.ModelDtos;
import com.omnisynth.model.ModelRouterService;
import com.omnisynth.model.LiteLlmClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;

/**
 * 会话服务。
 *
 * <p>负责会话生命周期、消息落库与大模型回复。普通请求返回完整回复；
 * 流式接口通过 SSE 先回会话信息，再推送回复内容与用量。模型调用复用
 * {@link ModelRouterService}，自动享受知识增强与备用模型降级能力。</p>
 */
@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final String DEFAULT_SYSTEM_PROMPT = "你是企业智能助手，请用中文简明、准确地回答。";

    private final ChatSessionRepository sessionRepository;
    private final ChatMessageRepository messageRepository;
    private final ModelRouterService modelRouterService;
    private final AgentRepository agentRepository;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final Executor chatExecutor;
    private final com.omnisynth.common.TenantScope tenantScope;
    private final GovernanceService governanceService;
    /** M14 安全围栏：敏感词前置拦截（复用一期词库，T-M14-02） */
    private final com.omnisynth.governance.SensitiveWordFilter sensitiveWordFilter;
    /** M14 安全围栏：提示词注入检测（规则 + 模型双路，T-M14-01） */
    private final com.omnisynth.governance.PromptInjectionDetector promptInjectionDetector;

    public ChatService(ChatSessionRepository sessionRepository, ChatMessageRepository messageRepository,
                       ModelRouterService modelRouterService, AgentRepository agentRepository,
                       AuditService auditService, ObjectMapper objectMapper,
                       @Qualifier("chatExecutor") Executor chatExecutor,
                       com.omnisynth.common.TenantScope tenantScope,
                       GovernanceService governanceService,
                       com.omnisynth.governance.SensitiveWordFilter sensitiveWordFilter,
                       com.omnisynth.governance.PromptInjectionDetector promptInjectionDetector) {
        this.sessionRepository = sessionRepository;
        this.messageRepository = messageRepository;
        this.modelRouterService = modelRouterService;
        this.agentRepository = agentRepository;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.chatExecutor = chatExecutor;
        this.tenantScope = tenantScope;
        this.governanceService = governanceService;
        this.sensitiveWordFilter = sensitiveWordFilter;
        this.promptInjectionDetector = promptInjectionDetector;
    }

    /**
     * M14 输入侧双闸（T-M14-01 + T-M14-02），聊天发送与流式两条链路共用。
     *
     * <p>顺序：敏感词前置拦截（成本最低、命中即断）→ 提示词注入检测（规则 + 模型）。
     * 任一命中都抛 403，聊天入口不再进入模型调用。</p>
     *
     * @param scene   场景名（写入风险事件）
     * @param content 用户输入
     * @param target  关联对象（会话 ID），可为空
     */
    private void enforceInputGuards(String scene, String content, String target) {
        sensitiveWordFilter.requireClean(content);
        var verdict = promptInjectionDetector.detect(scene, content, target);
        if (verdict.injected()) {
            throw new com.omnisynth.common.BizException(403,
                    "输入疑似提示词注入攻击，已被安全策略拦截：" + verdict.reason());
        }
    }

    /* ============================================================
     * 会话管理
     * ============================================================ */

    @Transactional(readOnly = true)
    public List<ChatDtos.SessionView> listSessions() {
        return sessionRepository.findByOwnerOrderByUpdatedAtDesc(ActorContext.get()).stream()
                .filter(s -> tenantScope.canAccess(s.getTenantId()))
                .map(this::toView).toList();
    }

    @Transactional(readOnly = true)
    public ChatDtos.SessionView detail(String id) {
        return toView(require(id));
    }

    @Transactional
    public ChatDtos.SessionView create(ChatDtos.SessionRequest request) {
        String actor = ActorContext.get();
        ChatSessionEntity entity = new ChatSessionEntity();
        entity.setId(Ids.next("chat"));
        entity.setOwner(actor);
        entity.setTenantId(tenantScope.currentTenantId());
        entity.setStatus("进行中");
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        applyAgent(entity, request.agentId(), request.agentName());
        entity.setTitle(defaultIfBlank(request.title(),
                defaultIfBlank(entity.getAgentName(), "新会话")));
        if (request.modelId() != null && !request.modelId().isBlank()) {
            entity.setModelId(request.modelId().trim());
        }
        entity.setKbIdsJson(write(request.knowledgeBaseIds()));
        sessionRepository.save(entity);
        auditService.success("新建会话", entity.getTitle(), "会话", entity.getId());
        return toView(entity);
    }

    @Transactional
    public ChatDtos.SessionView close(String id) {
        ChatSessionEntity entity = require(id);
        entity.setStatus("已结束");
        entity.setUpdatedAt(LocalDateTime.now());
        sessionRepository.save(entity);
        return toView(entity);
    }

    @Transactional
    public void delete(String id) {
        ChatSessionEntity entity = require(id);
        messageRepository.deleteBySessionId(id);
        sessionRepository.delete(entity);
        auditService.success("删除会话", entity.getTitle(), "会话", id);
    }

    /* ============================================================
     * 非流式回复
     * ============================================================ */

    /** 非流式回复：先落用户消息，再调用模型，最后落助手消息，避免长事务占住连接 */
    public ChatDtos.ReplyView send(String sessionId, String content) {
        ChatSessionEntity session = require(sessionId);
        String question = content == null ? "" : content.trim();
        if (question.isEmpty()) {
            throw BizException.badRequest("消息内容不能为空");
        }
        // 运行时治理：用户输入先过敏感词与数据分级策略，违规抛错中断本次回复
        governanceService.enforceRuntime("对话消息", question);
        // M14 双闸：敏感词前置拦截 + 提示词注入检测（T-M14-01 / T-M14-02）
        enforceInputGuards("对话消息", question, sessionId);
        appendMessage(sessionId, "user", question, 0, 0);
        ChatSessionEntity updated = touch(session, question);

        ModelDtos.ChatResult result = modelRouterService.chat(
                updated.getModelId(), systemPromptOf(updated), question,
                readList(updated.getKbIdsJson()), 5, null, null);
        ChatMessageEntity assistant = appendMessage(sessionId, "assistant", result.content(),
                result.usage() == null ? 0 : result.usage().totalTokens(), result.latencyMs());
        assistant.setThinking(result.thinking());
        assistant.setSourcesJson(writeSources(result.contextHits()));
        messageRepository.save(assistant);
        return new ChatDtos.ReplyView(sessionId, toMessageView(assistant),
                assistant.getTokens(), assistant.getLatencyMs());
    }

    /* ============================================================
     * 消息级操作：反馈 / 重新生成 / 提示词只读
     * ============================================================ */

    /** 消息点赞或点踩：幂等覆盖，重复提交同一评价以最后一次为准 */
    @Transactional
    public ChatDtos.MessageView feedback(String messageId, ChatDtos.FeedbackRequest request) {
        ChatMessageEntity entity = requireMessage(messageId);
        String rating = request.rating() == null ? "" : request.rating().trim().toLowerCase();
        if (!"up".equals(rating) && !"down".equals(rating)) {
            throw BizException.badRequest("评价类型仅支持 up（点赞）或 down（点踩）");
        }
        entity.setFeedback(rating);
        entity.setFeedbackText("down".equals(rating) ? request.reason() : null);
        messageRepository.save(entity);
        auditService.success("down".equals(rating) ? "点踩回答" : "点赞回答",
                defaultIfBlank(entity.getSessionId(), "-"), "会话消息", messageId);
        return toMessageView(entity);
    }

    /**
     * 重新生成：以该助手消息上一条用户提问为准，重新调用模型并覆盖原回答。
     *
     * <p>覆盖而非新增，避免同一问出现两条回答导致上下文错乱；
     * 重新生成后清空原有评价，让用户可以重新评判。</p>
     */
    @Transactional
    public ChatDtos.MessageView regenerate(String messageId) {
        ChatMessageEntity target = requireMessage(messageId);
        if (!"assistant".equals(target.getRole())) {
            throw BizException.badRequest("只能对助手回答执行重新生成");
        }
        ChatSessionEntity session = require(target.getSessionId());
        String question = messageRepository
                .findBySessionIdOrderByCreatedAtAsc(session.getId()).stream()
                .filter(item -> "user".equals(item.getRole()))
                .filter(item -> !item.getCreatedAt().isAfter(target.getCreatedAt()))
                .map(ChatMessageEntity::getContent)
                .reduce((a, b) -> b)
                .orElseThrow(() -> BizException.badRequest("未找到对应的用户提问，无法重新生成"));
        governanceService.enforceRuntime("对话消息", question);
        enforceInputGuards("对话消息", question, session.getId());

        ModelDtos.ChatResult result = modelRouterService.chat(
                session.getModelId(), systemPromptOf(session), question,
                readList(session.getKbIdsJson()), 5, null, null);
        target.setContent(result.content());
        target.setThinking(result.thinking());
        target.setTokens(result.usage() == null ? 0 : result.usage().totalTokens());
        target.setLatencyMs(result.latencyMs());
        target.setSourcesJson(writeSources(result.contextHits()));
        target.setFeedback(null);
        target.setFeedbackText(null);
        messageRepository.save(target);
        auditService.success("重新生成回答", session.getTitle(), "会话消息", messageId);
        return toMessageView(target);
    }

    /**
     * 智能体提示词只读视图：供对话页「系统提示词」面板展示。
     *
     * <p>只读不提供写接口，修改提示词仍走智能体配置页，避免对话页成为后门；
     * 智能体未配置提示词时 inherited=true，表示使用平台默认人设。</p>
     */
    @Transactional(readOnly = true)
    public ChatDtos.AgentPromptView agentPrompt(String agentId) {
        AgentEntity agent = agentRepository.findById(agentId)
                .orElseThrow(() -> BizException.notFound("智能体不存在：" + agentId));
        boolean inherited = agent.getPrompt() == null || agent.getPrompt().isBlank();
        return new ChatDtos.AgentPromptView(agent.getId(), agent.getName(), agent.getModelId(),
                inherited ? DEFAULT_SYSTEM_PROMPT : agent.getPrompt(),
                readList(agent.getKnowledgeIdsJson()), inherited);
    }

    /** 会话内附件上传：抽取纯文本内容，作为下一轮提问的上下文素材 */
    @Transactional
    public ChatDtos.MessageView uploadAttachment(String sessionId, org.springframework.web.multipart.MultipartFile file) {
        ChatSessionEntity session = require(sessionId);
        if (file == null || file.isEmpty()) {
            throw BizException.badRequest("请选择要上传的文件");
        }
        String name = defaultIfBlank(file.getOriginalFilename(), "附件");
        long maxBytes = 10L * 1024 * 1024;
        if (file.getSize() > maxBytes) {
            throw BizException.badRequest("附件不能超过 10MB");
        }
        String text;
        try {
            text = AttachmentTextExtractor.extract(name, file.getBytes());
        } catch (Exception e) {
            throw BizException.badRequest("附件解析失败：" + e.getMessage());
        }
        if (text.isBlank()) {
            throw BizException.badRequest("未能从附件中提取到文本内容，请上传文本类文件");
        }
        // 附件内容同样过安全闸，避免通过文件绕过输入侧检测
        enforceInputGuards("对话附件", text, session.getId());
        String content = "【附件】" + name + "\n" + text;
        ChatMessageEntity entity = appendMessage(session.getId(), "user", content, 0, 0);
        session.setUpdatedAt(LocalDateTime.now());
        sessionRepository.save(session);
        auditService.success("上传会话附件", name, "会话", session.getId());
        return toMessageView(entity);
    }

    private ChatMessageEntity requireMessage(String messageId) {
        ChatMessageEntity entity = messageRepository.findById(messageId)
                .orElseThrow(() -> BizException.notFound("消息不存在：" + messageId));
        // 越权保护：只能操作自己会话内的消息
        require(entity.getSessionId());
        return entity;
    }

    /* ============================================================
     * 流式回复
     * ============================================================ */

    /** SSE 流式回复：异步执行模型调用，逐段推送事件 */
    public SseEmitter stream(ChatDtos.StreamRequest request) {
        // 运行时治理：SSE 对话同样在入口拦用户输入，违规直接返回中文错误，不进入异步执行
        governanceService.enforceRuntime("对话消息", request.content());
        // M14 双闸：敏感词前置拦截 + 提示词注入检测（T-M14-01 / T-M14-02）
        enforceInputGuards("对话消息", request.content(), request.sessionId());
        // 异步线程取不到 ThreadLocal 操作人，这里先捕获
        String actor = ActorContext.get();
        SseEmitter emitter = new SseEmitter(120_000L);
        chatExecutor.execute(() -> doStream(actor, request, emitter));
        return emitter;
    }

    private void doStream(String actor, ChatDtos.StreamRequest request, SseEmitter emitter) {
        StreamSender sender = new StreamSender(emitter);
        try {
            ChatSessionEntity session = resolveStreamSession(actor, request);
            emitter.send(SseEmitter.event().name("start")
                    .data(Map.of("sessionId", session.getId(), "title", session.getTitle()),
                            MediaType.APPLICATION_JSON));

            String question = request.content().trim();
            ChatMessageEntity userMessage = appendMessage(session.getId(), "user", question, 0, 0);
            ChatSessionEntity updated = touch(session, question);

            // 真实逐 token 流式：上游增量直接转发给前端，不再整包取回后回放
            ModelDtos.ChatResult result = modelRouterService.streamChat(
                    updated.getModelId(), systemPromptOf(updated), question,
                    readList(updated.getKbIdsJson()), 5, null, null,
                    new LiteLlmClient.StreamHandler() {
                        @Override
                        public void onThinking(String piece) {
                            sender.emit("thinking", Map.of("text", piece));
                        }

                        @Override
                        public void onContent(String piece) {
                            sender.emit("delta", Map.of("text", piece));
                        }
                    });

            // 落库：思考过程与引用来源一并保存，回看历史时同样可展开
            ChatMessageEntity assistant = appendMessage(updated.getId(), "assistant",
                    result.content(), result.usage() == null ? 0 : result.usage().totalTokens(),
                    result.latencyMs());
            assistant.setThinking(result.thinking());
            assistant.setSourcesJson(writeSources(result.contextHits()));
            messageRepository.save(assistant);

            Map<String, Object> done = new LinkedHashMap<>();
            done.put("sessionId", updated.getId());
            done.put("messageId", assistant.getId());
            done.put("userMessageId", userMessage.getId());
            done.put("tokens", result.usage() == null ? 0 : result.usage().totalTokens());
            done.put("promptTokens", result.usage() == null ? 0 : result.usage().promptTokens());
            done.put("completionTokens", result.usage() == null ? 0 : result.usage().completionTokens());
            done.put("latencyMs", result.latencyMs());
            done.put("model", result.modelName());
            done.put("fallback", result.fallback());
            done.put("sources", result.contextHits() == null ? List.of()
                    : result.contextHits().stream().map(this::toSourceView).toList());
            emitter.send(SseEmitter.event().name("done").data(done, MediaType.APPLICATION_JSON));
            emitter.complete();
        } catch (Exception e) {
            log.warn("会话流式回复失败：{}", e.getMessage());
            try {
                emitter.send(SseEmitter.event().name("error")
                        .data(Map.of("message", e.getMessage() == null ? "回复失败" : e.getMessage()),
                                MediaType.APPLICATION_JSON));
            } catch (Exception ignored) {
                // 连接已断开时无需再次发送
            }
            emitter.completeWithError(e);
        }
    }

    /**
     * SSE 推送器。
     *
     * <p>增量来自模型线程，客户端可能随时断开；单次推送失败直接标记断开，
     * 后续片静默丢弃，避免刷出成百上千条 IOException 日志。</p>
     */
    private static final class StreamSender {
        private final SseEmitter emitter;
        private boolean closed;

        private StreamSender(SseEmitter emitter) {
            this.emitter = emitter;
        }

        private synchronized void emit(String event, Map<String, Object> data) {
            if (closed) {
                return;
            }
            try {
                emitter.send(SseEmitter.event().name(event).data(data, MediaType.APPLICATION_JSON));
            } catch (Exception e) {
                closed = true;
            }
        }
    }

    private ChatSessionEntity resolveStreamSession(String actor, ChatDtos.StreamRequest request) {        if (request.sessionId() != null && !request.sessionId().isBlank()) {
            return require(request.sessionId());
        }
        ChatSessionEntity entity = new ChatSessionEntity();
        entity.setId(Ids.next("chat"));
        entity.setOwner(actor);
        entity.setTenantId(tenantScope.currentTenantId());
        entity.setStatus("进行中");
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        applyAgent(entity, request.agentId(), request.agentName());
        entity.setTitle(defaultIfBlank(entity.getAgentName(), "新会话"));
        if (request.modelId() != null && !request.modelId().isBlank()) {
            entity.setModelId(request.modelId().trim());
        }
        entity.setKbIdsJson(write(request.knowledgeBaseIds()));
        return sessionRepository.save(entity);
    }

    /* ============================================================
     * 内部工具
     * ============================================================ */

    private ChatSessionEntity require(String id) {
        return sessionRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("会话不存在：" + id));
    }

    private ChatSessionEntity touch(ChatSessionEntity session, String firstQuestion) {
        // 仅当这是会话中的第一条用户消息时，用其摘要作为标题
        if (messageRepository.findBySessionIdOrderByCreatedAtAsc(session.getId()).size() == 1) {
            session.setTitle(firstQuestion.length() > 20 ? firstQuestion.substring(0, 20) : firstQuestion);
        }
        session.setUpdatedAt(LocalDateTime.now());
        session.setStatus("进行中");
        return sessionRepository.save(session);
    }

    private ChatMessageEntity appendMessage(String sessionId, String role, String content,
                                            int tokens, long latencyMs) {
        ChatMessageEntity entity = new ChatMessageEntity();
        entity.setId(Ids.next("msg"));
        entity.setSessionId(sessionId);
        entity.setRole(role);
        entity.setContent(content);
        entity.setTokens(tokens);
        entity.setLatencyMs(latencyMs);
        entity.setCreatedAt(LocalDateTime.now());
        return messageRepository.save(entity);
    }

    private void applyAgent(ChatSessionEntity entity, String agentId, String agentName) {
        if (agentId == null || agentId.isBlank()) {
            entity.setAgentName(defaultIfBlank(agentName, "通用助手"));
            return;
        }
        AgentEntity agent = agentRepository.findById(agentId)
                .orElseThrow(() -> BizException.notFound("智能体不存在：" + agentId));
        entity.setAgentId(agent.getId());
        entity.setAgentName(agent.getName());
        if (entity.getModelId() == null || entity.getModelId().isBlank()) {
            entity.setModelId(agent.getModelId());
        }
        if (entity.getKbIdsJson() == null || entity.getKbIdsJson().isBlank()) {
            entity.setKbIdsJson(agent.getKnowledgeIdsJson());
        }
    }

    /**
     * 供智能体调度中心读取智能体运行配置。
     *
     * <p>只返回提示词、模型别名与知识库 ID 摘要，不返回任何密钥字段，
     * 避免敏感信息流出服务端。调度侧仍通过会话接口执行真实调用。</p>
     */
    public AgentConfig loadAgentConfig(String agentId) {
        AgentEntity agent = agentRepository.findById(agentId)
                .orElseThrow(() -> BizException.notFound("智能体不存在：" + agentId));
        return new AgentConfig(agent.getId(), agent.getName(), agent.getPrompt(),
                agent.getModelId(), readList(agent.getKnowledgeIdsJson()));
    }

    /** 智能体运行配置摘要（不含密钥） */
    public record AgentConfig(String agentId, String name, String prompt, String modelId,
                              List<String> knowledgeIds) {
    }

    private String systemPromptOf(ChatSessionEntity session) {
        if (session.getAgentId() == null || session.getAgentId().isBlank()) {
            return DEFAULT_SYSTEM_PROMPT;
        }
        return agentRepository.findById(session.getAgentId())
                .map(AgentEntity::getPrompt)
                .filter(prompt -> prompt != null && !prompt.isBlank())
                .orElse(DEFAULT_SYSTEM_PROMPT);
    }

    private ChatDtos.SessionView toView(ChatSessionEntity entity) {
        List<ChatDtos.MessageView> messages = messageRepository
                .findBySessionIdOrderByCreatedAtAsc(entity.getId()).stream()
                .map(this::toMessageView).toList();
        return new ChatDtos.SessionView(entity.getId(), entity.getAgentId(), entity.getAgentName(),
                entity.getTitle(),
                entity.getUpdatedAt() == null ? "" : entity.getUpdatedAt().format(TIME_FMT),
                entity.getStatus(), messages);
    }

    private ChatDtos.MessageView toMessageView(ChatMessageEntity entity) {
        return new ChatDtos.MessageView(entity.getId(), entity.getRole(), entity.getContent(),
                entity.getCreatedAt() == null ? "" : entity.getCreatedAt().format(TIME_FMT),
                entity.getThinking(), entity.getTokens(), entity.getLatencyMs(),
                entity.getFeedback(), entity.getFeedbackText(), readSources(entity.getSourcesJson()));
    }

    private ChatDtos.SourceView toSourceView(ModelDtos.ContextHit hit) {
        return new ChatDtos.SourceView(hit.kbId(), hit.kbName(), hit.docName(),
                hit.chunkNo(), hit.similarity(), hit.text());
    }

    private String writeSources(List<ModelDtos.ContextHit> hits) {
        if (hits == null || hits.isEmpty()) {
            return "[]";
        }
        try {
            return objectMapper.writeValueAsString(
                    hits.stream().map(this::toSourceView).toList());
        } catch (Exception e) {
            return "[]";
        }
    }

    private List<ChatDtos.SourceView> readSources(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<ChatDtos.SourceView>>() {
            });
        } catch (Exception e) {
            return List.of();
        }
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

    private String defaultIfBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }
}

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
import com.omnisynth.model.GenerationParams;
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
import java.util.ArrayList;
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
    /** 多模态装配（T-M5-01）：把 content + parts 转成模型提问与图片 */
    private final MultimodalComposer composer;
    /** 附件读取与转写（T-M5-02 / T-M5-04） */
    private final ChatAttachmentService attachmentService;
    /** 附件文本抽取（支持文本类与 pdf/docx/xlsx/pptx） */
    private final AttachmentTextExtractor attachmentTextExtractor;
    /** @文件 引用上下文注入（T-M1-11）：解析 → 读文件 → 拼上下文 */
    private final FileRefContextInjector fileRefContextInjector;
    /** M4 记忆：注入时拼进系统提示词，对话结束后回写抽取结果 */
    private final com.omnisynth.memory.MemoryService memoryService;
    private final com.omnisynth.memory.MemoryExtractor memoryExtractor;
    /** 提示词模板：智能体 prompt 里的 @模板名 引用（T-M6-03） */
    private final com.omnisynth.prompt.PromptTemplateService promptTemplateService;
    /** @专家 解析与人设注入（T-M6-06） */
    private final com.omnisynth.prompt.ExpertMentionResolver expertMentionResolver;
    private final com.omnisynth.prompt.ExpertService expertService;
    /** 外部智能体转发：链接接入 / API 接入的对话走这里，不经过本地模型路由 */
    private final com.omnisynth.agent.ExternalAgentClient externalAgentClient;

    public ChatService(ChatSessionRepository sessionRepository, ChatMessageRepository messageRepository,
                       ModelRouterService modelRouterService, AgentRepository agentRepository,
                       AuditService auditService, ObjectMapper objectMapper,
                       @Qualifier("chatExecutor") Executor chatExecutor,
                       com.omnisynth.common.TenantScope tenantScope,
                       GovernanceService governanceService,
                       com.omnisynth.governance.SensitiveWordFilter sensitiveWordFilter,
                       com.omnisynth.governance.PromptInjectionDetector promptInjectionDetector,
                       MultimodalComposer composer,
                       ChatAttachmentService attachmentService,
                       AttachmentTextExtractor attachmentTextExtractor,
                       FileRefContextInjector fileRefContextInjector,
                       com.omnisynth.memory.MemoryService memoryService,
                       com.omnisynth.memory.MemoryExtractor memoryExtractor,
                       com.omnisynth.prompt.PromptTemplateService promptTemplateService,
                       com.omnisynth.prompt.ExpertMentionResolver expertMentionResolver,
                       com.omnisynth.prompt.ExpertService expertService,
                       com.omnisynth.agent.ExternalAgentClient externalAgentClient) {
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
        this.composer = composer;
        this.attachmentService = attachmentService;
        this.attachmentTextExtractor = attachmentTextExtractor;
        this.fileRefContextInjector = fileRefContextInjector;
        this.memoryService = memoryService;
        this.memoryExtractor = memoryExtractor;
        this.promptTemplateService = promptTemplateService;
        this.expertMentionResolver = expertMentionResolver;
        this.expertService = expertService;
        this.externalAgentClient = externalAgentClient;
    }

    /**
     * 记忆注入（T-M4-02）：把用户长期记忆拼在当前智能体提示词之后。
     *
     * <p>任何异常都降级为「不注入」——记忆是增益能力，绝不能因为记忆读写异常导致对话不可用。</p>
     */
    private String promptWithMemory(ChatSessionEntity session, String question) {
        String base = expertPrompt(question) + systemPromptOf(session);
        String memory;
        try {
            memory = memoryService.composeContext(question);
        } catch (RuntimeException ignored) {
            return base;
        }
        if (memory == null || memory.isBlank()) {
            return base;
        }
        return base + "\n\n" + memory;
    }

    /**
     * 专家人设注入（T-M6-06）：用户输入里写了 {@code @专家别名} 时，把专家方法论与 SOP 拼在系统提示词最前面。
     *
     * <p>放在最前面是因为人设与方法论的约束优先级高于智能体自身的通用提示词；
     * 解析异常一律降级为不注入，保证对话可用。</p>
     */
    private String expertPrompt(String question) {
        try {
            var resolved = expertMentionResolver.resolve(question);
            if (!resolved.hit()) {
                return "";
            }
            expertService.touch(resolved.expert().getId());
            String prompt = expertService.systemPromptOf(resolved.expert());
            return prompt == null || prompt.isBlank() ? "" : prompt + "\n\n";
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    /** 对话结束后抽取记忆（T-M4-03）：失败只记日志，不影响已经返回给用户的回答 */
    private void captureMemory(ChatSessionEntity session, String question) {
        try {
            memoryExtractor.capture(question, session.getId(), session.getTitle());
        } catch (RuntimeException ignored) {
            // 抽取失败不影响主流程
        }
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
        // 生成参数随会话落地：后续每条消息都按这份参数调用模型
        entity.setTemperature(request.temperature());
        entity.setTopP(request.topP());
        entity.setMaxTokens(request.maxTokens());
        entity.setFrequencyPenalty(request.frequencyPenalty());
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

    /**
     * 非流式回复（T-M5-01 支持多模态）。
     *
     * <p>多模态消息由 {@link MultimodalComposer} 装配成「提问正文 + 图片」：
     * 正文入库到 content，图片清单入库到 partsJson，
     * 因此历史会话回看时能看到用户当时发了哪些图/文件（而不是只剩一堆文字）。</p>
     */
    public ChatDtos.ReplyView send(String sessionId, ChatDtos.SendRequest request) {
        ChatSessionEntity session = require(sessionId);
        MultimodalComposer.Composed composed = composer.compose(request.content(), request.parts());
        // T-M1-11：解析 @文件 引用并注入工作空间文件正文；问题文本去掉 @ 标记后再过安全闸
        FileRefContextInjector.Injected injected =
                fileRefContextInjector.inject(request.workspaceId(), composed.prompt(), null);
        String question = injected.question();
        // 运行时治理：用户输入先过敏感词与数据分级策略，违规抛错中断本次回复
        governanceService.enforceRuntime("对话消息", question);
        // M14 双闸：敏感词前置拦截 + 提示词注入检测（T-M14-01 / T-M14-02）
        enforceInputGuards("对话消息", question, sessionId);
        appendMessage(sessionId, "user", question, 0, 0, writeParts(request.parts()));
        ChatSessionEntity updated = touch(session, question);

        // 外部智能体：直接转发给第三方，不回落到本地模型
        AgentEntity external = externalAgentOf(updated);
        if (external != null) {
            com.omnisynth.agent.ExternalAgentClient.Forwarded forwarded =
                    externalAgentClient.forward(external, question, historyOf(sessionId, 10));
            ChatMessageEntity assistant = appendMessage(sessionId, "assistant", forwarded.content(),
                    0, forwarded.latencyMs());
            captureMemory(updated, question);
            return new ChatDtos.ReplyView(sessionId, toMessageView(assistant),
                    assistant.getTokens(), assistant.getLatencyMs());
        }

        // 视觉能力判定（T-M5-03）：模型不支持看图时，图片不送模型，但会以文字提示用户
        boolean vision = composer.supportsVision(updated.getModelId());
        List<ModelDtos.ChatMessage> messages = composer.withImages(
                List.of(new ModelDtos.ChatMessage("user", injected.augmented())), composed.imageDataUrls(), vision);
        ModelDtos.ChatResult result = modelRouterService.chatMessages(
                updated.getModelId(), promptWithMemory(updated, question), messages, question,
                readList(updated.getKbIdsJson()), 5, generationParamsOf(updated));
        ChatMessageEntity assistant = appendMessage(sessionId, "assistant", result.content(),
                result.usage() == null ? 0 : result.usage().totalTokens(), result.latencyMs());
        assistant.setThinking(result.thinking());
        assistant.setSourcesJson(writeSources(result.contextHits()));
        messageRepository.save(assistant);
        captureMemory(updated, question);
        return new ChatDtos.ReplyView(sessionId, toMessageView(assistant),
                assistant.getTokens(), assistant.getLatencyMs());
    }

    /**
     * 取会话上保存的生成参数：任一项为空都按平台默认处理，存量会话不受影响。
     */
    private GenerationParams generationParamsOf(ChatSessionEntity session) {
        return new GenerationParams(session.getTemperature(), session.getTopP(),
                session.getMaxTokens(), session.getFrequencyPenalty());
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
                session.getModelId(), promptWithMemory(session, question), question,
                readList(session.getKbIdsJson()), 5, generationParamsOf(session));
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
            text = attachmentTextExtractor.extract(name, file.getBytes());
        } catch (Exception e) {
            throw BizException.badRequest("附件解析失败：" + e.getMessage());
        }
        if (text.isBlank()) {
            throw BizException.badRequest("未能从附件中提取到文本内容，请上传文本类或 PDF / Word / Excel / PPT 文件");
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

    /** SSE 流式回复：异步执行模型调用，逐段推送事件（T-M5-01 支持多模态 parts） */
    public SseEmitter stream(ChatDtos.StreamRequest request) {
        // 先装配一次做入参校验：空消息、超限、类型不符在这里同步报错，
        // 而不是推送流开始后才在异步线程里失败（前端体验差异很大）
        MultimodalComposer.Composed composed = composer.compose(request.content(), request.parts());
        // T-M1-11：@文件 引用解析与注入提前到同步阶段，失配与读取失败能立刻反馈
        FileRefContextInjector.Injected injected =
                fileRefContextInjector.inject(request.workspaceId(), composed.prompt(), null);
        // 运行时治理：SSE 对话同样在入口拦用户输入，违规直接返回中文错误，不进入异步执行
        governanceService.enforceRuntime("对话消息", injected.question());
        // M14 双闸：敏感词前置拦截 + 提示词注入检测（T-M14-01 / T-M14-02）
        enforceInputGuards("对话消息", injected.question(), request.sessionId());
        // 异步线程取不到 ThreadLocal 操作人，这里先捕获
        String actor = ActorContext.get();
        SseEmitter emitter = new SseEmitter(540_000L);
        chatExecutor.execute(() -> doStream(actor, request, composed, injected, emitter));
        return emitter;
    }

    private void doStream(String actor, ChatDtos.StreamRequest request,
                          MultimodalComposer.Composed composed, FileRefContextInjector.Injected injected,
                          SseEmitter emitter) {
        StreamSender sender = new StreamSender(emitter);
        try {
            ChatSessionEntity session = resolveStreamSession(actor, request);
            emitter.send(SseEmitter.event().name("start")
                    .data(Map.of("sessionId", session.getId(), "title", session.getTitle()),
                            MediaType.APPLICATION_JSON));

            String question = injected.question();
            ChatMessageEntity userMessage = appendMessage(session.getId(), "user", question, 0, 0,
                    writeParts(request.parts()));
            ChatSessionEntity updated = touch(session, question);

            // 视觉能力判定（T-M5-03）：不支持的模型不收图片，但通过 warning 事件告知前端
            boolean vision = composer.supportsVision(updated.getModelId());
            if (!composed.imageDataUrls().isEmpty() && !vision) {
                sender.emit("warning", Map.of("message",
                        "当前模型不支持图片理解，图片已随消息保存但不会参与本轮推理；"
                                + "如需看图请切换到视觉模型（如 gpt-4o / qwen-vl / glm-4v）"));
            }
            for (String warning : composed.warnings()) {
                sender.emit("warning", Map.of("message", warning));
            }
            // @文件 注入结果透出：失配、截断、二进制跳过都在这里告知用户
            for (String warning : injected.warnings()) {
                sender.emit("warning", Map.of("message", warning));
            }
            if (injected.fileCount() > 0) {
                sender.emit("fileref", Map.of("count", injected.fileCount()));
            }
            List<ModelDtos.ChatMessage> messages = composer.withImages(
                    List.of(new ModelDtos.ChatMessage("user", injected.augmented())),
                    composed.imageDataUrls(), vision);

            // 外部智能体：转发第三方后按片段推送，前端交互与本地模型保持一致
            AgentEntity external = externalAgentOf(updated);
            if (external != null) {
                com.omnisynth.agent.ExternalAgentClient.Forwarded forwarded =
                        forwardExternal(sender, updated, external, question);
                ChatMessageEntity assistant = appendMessage(updated.getId(), "assistant",
                        forwarded.content(), 0, forwarded.latencyMs());
                captureMemory(updated, question);
                Map<String, Object> extDone = new LinkedHashMap<>();
                extDone.put("sessionId", updated.getId());
                extDone.put("messageId", assistant.getId());
                extDone.put("userMessageId", userMessage.getId());
                extDone.put("tokens", 0);
                extDone.put("latencyMs", forwarded.latencyMs());
                extDone.put("model", external.getName());
                extDone.put("fallback", false);
                extDone.put("sources", List.of());
                extDone.put("parts", request.parts() == null ? List.of() : request.parts());
                // 标记来源，前端可展示「外部接入」角标
                extDone.put("external", true);
                extDone.put("accessMode", external.getAccessMode());
                emitter.send(SseEmitter.event().name("done").data(extDone, MediaType.APPLICATION_JSON));
                emitter.complete();
                return;
            }

            // 真实逐 token 流式：上游增量直接转发给前端，不再整包取回后回放
            ModelDtos.ChatResult result = modelRouterService.streamChatMessages(
                    updated.getModelId(), promptWithMemory(updated, question), messages, question,
                    readList(updated.getKbIdsJson()), 5, generationParamsOf(updated),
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
            captureMemory(updated, question);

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
            // 多模态回显（T-M5-01）：把用户本条消息的片段回给前端，便于气泡内展示图片/文件卡片
            done.put("parts", request.parts() == null ? List.of() : request.parts());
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
        return appendMessage(sessionId, role, content, tokens, latencyMs, null);
    }

    /**
     * 落一条消息（T-M5-01：可带多模态片段）。
     *
     * @param partsJson 多模态片段 JSON；为空表示纯文本消息（存量口径不变）
     */
    private ChatMessageEntity appendMessage(String sessionId, String role, String content,
                                            int tokens, long latencyMs, String partsJson) {
        ChatMessageEntity entity = new ChatMessageEntity();
        entity.setId(Ids.next("msg"));
        entity.setSessionId(sessionId);
        entity.setRole(role);
        entity.setContent(content);
        entity.setPartsJson(partsJson);
        entity.setTokens(tokens);
        entity.setLatencyMs(latencyMs);
        entity.setCreatedAt(LocalDateTime.now());
        return messageRepository.save(entity);
    }

    /**
     * 语音转写（T-M5-04）：把一段语音片段转成文本。
     *
     * <p>返回 null 表示服务端 ASR 不可用，调用方应引导前端回退浏览器识别；
     * 这里不做「静默吞掉」处理，保证用户知道发生了什么。</p>
     */
    public String transcribeAudio(ChatDtos.ContentPart part) {
        return attachmentService.transcribe(part);
    }

    /**
     * 序列化多模态片段（T-M5-01）：只保留可回显的字段，去掉模型内部标记。
     *
     * <p>为空返回 null，落库为 null 即代表「纯文本消息」，前端按 content 渲染，
     * 因此存量会话零迁移、老前端零改动。</p>
     */
    private String writeParts(List<ChatDtos.ContentPart> parts) {
        if (parts == null || parts.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(parts);
        } catch (Exception e) {
            log.warn("多模态片段序列化失败，按纯文本落库：{}", e.getMessage());
            return null;
        }
    }

    /** 反序列化多模态片段；损坏的 JSON 视为纯文本消息，不让历史消息读取失败 */
    private List<ChatDtos.ContentPart> readParts(String partsJson) {
        if (partsJson == null || partsJson.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(partsJson,
                    objectMapper.getTypeFactory().constructCollectionType(List.class, ChatDtos.ContentPart.class));
        } catch (Exception e) {
            log.warn("多模态片段反序列化失败，按纯文本渲染：{}", e.getMessage());
            return List.of();
        }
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

    /**
     * 解析智能体系统提示词（T-M6-03）。
     *
     * <p>智能体 prompt 支持「模板引用」：正文写成 {@code @模板名} 时，替换为已发布模板的正文，
     * 其余内联文字原样保留。这样既有存量智能体（纯内联）完全不受影响，又能复用模板库。</p>
     *
     * <p>模板缺失 / 未发布时原样保留 {@code @模板名} 文字，不阻断对话——
     * 提示词是增益能力，不能因为模板被下架就让智能体彻底不能说话。</p>
     */
    private String resolveAgentPrompt(AgentEntity agent) {
        String prompt = agent == null ? null : agent.getPrompt();
        if (prompt == null || prompt.isBlank()) {
            return DEFAULT_SYSTEM_PROMPT;
        }
        if (!prompt.contains("@")) {
            return prompt;
        }
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < prompt.length()) {
            char c = prompt.charAt(i);
            if (c == '@' && i + 1 < prompt.length() && !Character.isWhitespace(prompt.charAt(i + 1))) {
                int start = i + 1;
                int end = start;
                while (end < prompt.length() && !Character.isWhitespace(prompt.charAt(end))) {
                    end++;
                }
                String token = prompt.substring(start, end).trim();
                String rendered = renderTemplateRef(token);
                if (rendered != null) {
                    out.append(rendered);
                    i = end;
                    continue;
                }
            }
            out.append(c);
            i++;
        }
        String resolved = out.toString().trim();
        return resolved.isEmpty() ? DEFAULT_SYSTEM_PROMPT : resolved;
    }

    /** 模板引用渲染：仅「已发布」模板生效，异常一律返回 null 表示按原文保留 */
    private String renderTemplateRef(String token) {
        try {
            var template = promptTemplateService.resolveRef(token);
            if (template == null || !"已发布".equals(template.getStatus())) {
                return null;
            }
            // 智能体侧没有变量值，缺变量的占位符会原样保留，由 promptTemplateService 计数使用量
            return promptTemplateService.render(template.getId(), Map.of(), true).text();
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private String systemPromptOf(ChatSessionEntity session) {
        if (session.getAgentId() == null || session.getAgentId().isBlank()) {
            return DEFAULT_SYSTEM_PROMPT;
        }
        return agentRepository.findById(session.getAgentId())
                .map(this::resolveAgentPrompt)
                .filter(prompt -> prompt != null && !prompt.isBlank())
                .orElse(DEFAULT_SYSTEM_PROMPT);
    }

    /**
     * 取出会话绑定的外部智能体；平台自建（NATIVE）返回 null，走原有模型链路。
     *
     * <p>只有「链接接入」和「配置了地址的 API 接入」才会转发，避免接入方式被切换
     * 但字段缺失时误判成外部调用。</p>
     */
    private AgentEntity externalAgentOf(ChatSessionEntity session) {
        if (session == null || session.getAgentId() == null) {
            return null;
        }
        AgentEntity agent = agentRepository.findById(session.getAgentId()).orElse(null);
        boolean external = com.omnisynth.agent.ExternalAgentClient.isExternal(agent)
                || com.omnisynth.agent.ExternalAgentClient.isApiAgent(agent);
        return external ? agent : null;
    }

    /** 取最近若干轮历史，转成对端可读的 {role, content} 结构（时间正序） */
    private List<Map<String, String>> historyOf(String sessionId, int limit) {
        List<ChatMessageEntity> recent = messageRepository.findBySessionIdOrderByCreatedAtAsc(sessionId);
        List<Map<String, String>> history = new ArrayList<>();
        int from = Math.max(0, recent.size() - limit);
        for (ChatMessageEntity m : recent.subList(from, recent.size())) {
            if (m.getContent() == null || m.getContent().isBlank()) {
                continue;
            }
            history.add(Map.of("role", "user".equalsIgnoreCase(m.getRole()) ? "user" : "assistant",
                    "content", m.getContent()));
        }
        return history;
    }

    /**
     * 流式转发外部智能体：按 24 字符切片推送 delta，前端呈现与本地模型一致。
     *
     * @return 第三方返回结果（正文与耗时），供调用方落库与回显
     */
    private com.omnisynth.agent.ExternalAgentClient.Forwarded forwardExternal(
            StreamSender sender, ChatSessionEntity session, AgentEntity agent, String question) {
        com.omnisynth.agent.ExternalAgentClient.Forwarded forwarded =
                externalAgentClient.forward(agent, question, historyOf(session.getId(), 10));
        sender.emit("external", Map.of("agentName", agent.getName(),
                "accessMode", agent.getAccessMode() == null ? "" : agent.getAccessMode()));
        String content = forwarded.content();
        int step = 24;
        for (int i = 0; i < content.length(); i += step) {
            sender.emit("delta", Map.of("text", content.substring(i, Math.min(content.length(), i + step))));
        }
        return forwarded;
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
                entity.getFeedback(), entity.getFeedbackText(), readSources(entity.getSourcesJson()),
                readParts(entity.getPartsJson()));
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

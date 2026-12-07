package com.omnisynth.model;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.BizException;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.knowledge.KnowledgeDtos;
import com.omnisynth.knowledge.KnowledgeService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 模型路由服务（P2-D）。
 *
 * <p>平台所有大模型调用的统一入口，职责包括：</p>
 * <ol>
 *   <li>模型台账：列表、启停、指标统计；</li>
 *   <li>智能择模：按 modelId / 名称 / 默认模型解析主模型，未启用时进入候选池；</li>
 *   <li>故障转移：主模型失败后依次尝试 fallbackModelId 与其他启用模型；</li>
 *   <li>知识增强：调用前检索知识库并把引用片段拼进系统消息，实现 RAG；</li>
 *   <li>调用治理：记录调用量、平均延迟与审计日志。</li>
 * </ol>
 */
@Service
public class ModelRouterService {

    private static final Logger log = LoggerFactory.getLogger(ModelRouterService.class);

    private final LlmModelRepository modelRepository;
    private final LiteLlmClient llmClient;
    private final KnowledgeService knowledgeService;
    private final AuditService auditService;
    private final OmniProperties properties;
    /** 指标更新锁：避免并发调用把累计值写回旧数据 */
    private final ConcurrentHashMap<String, Object> locks = new ConcurrentHashMap<>();

    public ModelRouterService(LlmModelRepository modelRepository,
                              LiteLlmClient llmClient,
                              KnowledgeService knowledgeService,
                              AuditService auditService,
                              OmniProperties properties) {
        this.modelRepository = modelRepository;
        this.llmClient = llmClient;
        this.knowledgeService = knowledgeService;
        this.auditService = auditService;
        this.properties = properties;
    }

    /* ============================================================
     * 模型台账
     * ============================================================ */

    @Transactional(readOnly = true)
    public List<ModelDtos.ModelView> list() {
        return modelRepository.findAllByOrderByPriorityAsc().stream().map(this::toView).toList();
    }

    /** 启用 / 禁用切换：维护中与已下线不允许直接切换 */
    @Transactional
    public List<ModelDtos.ModelView> toggle(String id) {
        LlmModelEntity model = modelRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("模型不存在：" + id));
        if ("维护中".equals(model.getStatus()) || "已下线".equals(model.getStatus())) {
            throw BizException.badRequest("模型当前状态为「" + model.getStatus() + "」，不可启停");
        }
        model.setStatus("启用".equals(model.getStatus()) ? "禁用" : "启用");
        model.setUpdatedAt(LocalDateTime.now());
        modelRepository.save(model);
        auditService.success("变更模型状态", model.getName(), "模型", model.getStatus());
        return list();
    }

    /** 模型路由总览指标：与前端模型管理页的统计口径一致 */
    @Transactional(readOnly = true)
    public ModelDtos.StatsView stats() {
        List<LlmModelEntity> models = modelRepository.findAll();
        int enabled = (int) models.stream().filter(m -> "启用".equals(m.getStatus())).count();
        long calls = models.stream().mapToLong(LlmModelEntity::getCallsToday).sum();
        List<LlmModelEntity> latencyBase = models.stream()
                .filter(m -> "启用".equals(m.getStatus()) && m.getAvgLatency() > 0).toList();
        double avgLatency = latencyBase.isEmpty() ? 0
                : latencyBase.stream().mapToLong(LlmModelEntity::getAvgLatency).average().orElse(0);
        double cost = models.stream()
                .mapToDouble(m -> m.getCallsToday() * ((m.getPriceIn() * 0.8 + m.getPriceOut() * 0.4) / 1000))
                .sum();
        return new ModelDtos.StatsView(models.size(), enabled, calls,
                Math.round(avgLatency), Math.round(cost * 100) / 100.0);
    }

    /** 连通性检查：供模型管理页「接入测试」使用 */
    public ModelDtos.PingResult ping() {
        boolean ok = llmClient.ping();
        return new ModelDtos.PingResult(ok, llmClient.modeLabel(), llmClient.baseUrl(),
                (int) modelRepository.count(),
                ok ? "LiteLLM 连通正常（" + llmClient.modeLabel() + "）"
                        : "LiteLLM 不可达，请检查地址与密钥配置");
    }

    /* ============================================================
     * 聊天调用与知识增强
     * ============================================================ */

    /**
     * 调试台试跑：支持指定模型、系统提示、知识库与 TopK。
     */
    public ModelDtos.ChatResult test(ModelDtos.ChatRequest request) {
        String prompt = request.prompt() == null || request.prompt().isBlank()
                ? "请用一句话介绍你能做什么" : request.prompt().trim();
        String system = request.systemPrompt() == null || request.systemPrompt().isBlank()
                ? "你是企业智能助手，请用中文简明回答。" : request.systemPrompt();
        int topK = request.topK() == null
                ? properties.getKnowledge().getDefaultTopK() : request.topK();
        return chat(request.model(), system, prompt, request.knowledgeBaseIds(), topK,
                request.temperature(), request.maxTokens());
    }

    /**
     * 统一聊天入口（工作流 model / agent 节点与调试台共用）。
     *
     * @param modelRef     模型 ID / 别名 / 展示名，为空时使用默认模型
     * @param systemPrompt 系统提示
     * @param prompt       用户输入
     * @param kbIds        需要检索的知识库；为空则不做 RAG
     * @param topK         知识片段召回数量
     */
    public ModelDtos.ChatResult chat(String modelRef, String systemPrompt, String prompt,
                                     List<String> kbIds, int topK,
                                     Double temperature, Integer maxTokens) {
        // 1) 知识增强：先检索，再拼消息，保证回答有依据
        List<KnowledgeDtos.HitView> hits = (kbIds == null || kbIds.isEmpty())
                ? List.of()
                : knowledgeService.retrieveForRuntime(kbIds, prompt, topK);
        List<ModelDtos.ChatMessage> messages = buildMessages(systemPrompt, prompt, hits);

        // 2) 择模：主模型 + 备用模型构成候选池
        List<LlmModelEntity> candidates = resolveCandidates(modelRef);
        List<String> attempted = new ArrayList<>();
        List<String> errors = new ArrayList<>();

        // 3) 依次尝试，成功即返回；全部失败则抛出聚合错误
        for (int i = 0; i < candidates.size(); i++) {
            LlmModelEntity model = candidates.get(i);
            attempted.add(model.getName());
            try {
                LiteLlmClient.LlmCompletion completion = llmClient.chat(model, messages, temperature, maxTokens);
                recordOutcome(model, completion.latencyMs(), true);
                auditService.success("调用大模型", model.getName(), "模型",
                        "耗时 " + completion.latencyMs() + "ms · tokens "
                                + (completion.promptTokens() + completion.completionTokens()));
                return new ModelDtos.ChatResult(
                        modelRefOf(model), model.getName(), completion.content(),
                        new ModelDtos.Usage(completion.promptTokens(), completion.completionTokens(),
                                completion.promptTokens() + completion.completionTokens()),
                        completion.latencyMs(), i > 0, attempted, toContextHits(hits));
            } catch (Exception e) {
                errors.add(model.getName() + "：" + e.getMessage());
                recordOutcome(model, 0, false);
                log.warn("模型调用失败，尝试下一个候选：{} {}", model.getName(), e.getMessage());
            }
        }
        auditService.record("调用大模型失败", String.join("/", attempted), "模型", "失败",
                String.join("；", errors));
        throw new BizException(502, "所有候选模型调用失败：" + String.join("；", errors));
    }

    /* ============================================================
     * 候选模型解析
     * ============================================================ */

    /** 解析候选项：主模型（启用）+ 指定备用 + 优先级最高的其他启用模型，最多 3 个 */
    private List<LlmModelEntity> resolveCandidates(String modelRef) {
        LlmModelEntity primary = resolveModel(modelRef);
        List<LlmModelEntity> enabled = modelRepository.findByStatusOrderByPriorityAsc("启用");
        Set<String> seen = new LinkedHashSet<>();
        List<LlmModelEntity> candidates = new ArrayList<>();

        if (primary != null && "启用".equals(primary.getStatus()) && supportsChat(primary)) {
            candidates.add(primary);
            seen.add(primary.getId());
        }
        if (properties.getLlm().isFallbackEnabled()) {
            if (primary != null && primary.getFallbackModelId() != null
                    && !primary.getFallbackModelId().isBlank()) {
                modelRepository.findByModelId(primary.getFallbackModelId())
                        .filter(item -> "启用".equals(item.getStatus())
                                && supportsChat(item) && !seen.contains(item.getId()))
                        .ifPresent(item -> {
                            candidates.add(item);
                            seen.add(item.getId());
                        });
            }
            for (LlmModelEntity item : enabled) {
                if (candidates.size() >= 3) {
                    break;
                }
                if (supportsChat(item) && seen.add(item.getId())) {
                    candidates.add(item);
                }
            }
        }
        if (candidates.isEmpty()) {
            String reason = primary == null ? "未找到配置的模型"
                    : "模型「" + primary.getName() + "」当前状态为「" + primary.getStatus() + "」";
            throw new BizException(500, "没有可用的启用模型：" + reason);
        }
        return candidates;
    }

    /** 依次按 ID、LiteLLM 别名、展示名查找；为空时取默认模型 */
    private LlmModelEntity resolveModel(String modelRef) {
        String ref = modelRef == null || modelRef.isBlank()
                ? properties.getLlm().getDefaultModel() : modelRef.trim();
        Optional<LlmModelEntity> byId = modelRepository.findById(ref);
        if (byId.isPresent()) {
            return byId.get();
        }
        Optional<LlmModelEntity> byAlias = modelRepository.findByModelId(ref);
        if (byAlias.isPresent()) {
            return byAlias.get();
        }
        return modelRepository.findFirstByName(ref).orElse(null);
    }

    /** 是否具备聊天能力：过滤掉 Embedding / Rerank 等非对话模型 */
    private boolean supportsChat(LlmModelEntity model) {
        String capabilities = model.getCapabilities() == null ? "" : model.getCapabilities();
        return capabilities.contains("文本生成") || capabilities.contains("推理")
                || capabilities.contains("代码");
    }

    /* ============================================================
     * 消息拼装
     * ============================================================ */

    /** 系统提示 + 知识引用 + 用户问题；无系统提示时补默认人设 */
    private List<ModelDtos.ChatMessage> buildMessages(String systemPrompt, String prompt,
                                                      List<KnowledgeDtos.HitView> hits) {
        List<ModelDtos.ChatMessage> messages = new ArrayList<>();
        if (systemPrompt != null && !systemPrompt.isBlank()) {
            messages.add(new ModelDtos.ChatMessage("system", systemPrompt.trim()));
        }
        if (!hits.isEmpty()) {
            StringBuilder context = new StringBuilder(
                    "参考资料（来自企业知识库，请优先依据以下内容回答，并在回答末尾标注引用来源）：\n");
            int index = 1;
            for (KnowledgeDtos.HitView hit : hits) {
                context.append("[").append(index++).append("] ")
                        .append(hit.kbName()).append(" · ").append(hit.docName())
                        .append(" · 第").append(hit.chunkNo()).append("段：")
                        .append(hit.text()).append("\n");
            }
            messages.add(new ModelDtos.ChatMessage("system", context.toString()));
        }
        if (messages.isEmpty()) {
            messages.add(new ModelDtos.ChatMessage("system", "你是企业智能助手，请用中文简明回答。"));
        }
        messages.add(new ModelDtos.ChatMessage("user",
                prompt == null || prompt.isBlank() ? "请给出结果" : prompt.trim()));
        return messages;
    }

    /* ============================================================
     * 指标与种子
     * ============================================================ */

    /** 记录调用结果：累计今日调用量，EWMA 更新平均延迟 */
    private void recordOutcome(LlmModelEntity model, long latency, boolean success) {
        synchronized (locks.computeIfAbsent(model.getId(), key -> new Object())) {
            LlmModelEntity current = modelRepository.findById(model.getId()).orElse(model);
            current.setCallsToday(current.getCallsToday() + 1);
            if (success && latency > 0) {
                current.setAvgLatency(current.getAvgLatency() == 0
                        ? latency
                        : Math.round(current.getAvgLatency() * 0.9 + latency * 0.1));
            }
            current.setUpdatedAt(LocalDateTime.now());
            modelRepository.save(current);
        }
    }

    /** 种子模型：直接写入指定统计值，保证与前端演示口径一致 */
    @Transactional
    public void seedModel(String id, String provider, String name, String modelId,
                          String contextWindow, String capabilities, double priceIn, double priceOut,
                          String status, boolean privateDeploy, String compliance,
                          long callsToday, long avgLatency, int priority, String fallbackModelId) {
        LlmModelEntity model = new LlmModelEntity();
        model.setId(id);
        model.setProvider(provider);
        model.setName(name);
        model.setModelId(modelId);
        model.setContextWindow(contextWindow);
        model.setCapabilities(capabilities);
        model.setPriceIn(priceIn);
        model.setPriceOut(priceOut);
        model.setStatus(status);
        model.setPrivateDeploy(privateDeploy);
        model.setCompliance(compliance);
        model.setCallsToday(callsToday);
        model.setAvgLatency(avgLatency);
        model.setPriority(priority);
        model.setFallbackModelId(fallbackModelId);
        model.setTenantId("t-1");
        model.setCreatedAt(LocalDateTime.now());
        model.setUpdatedAt(LocalDateTime.now());
        modelRepository.save(model);
    }

    private ModelDtos.ModelView toView(LlmModelEntity model) {
        List<String> capabilities = (model.getCapabilities() == null || model.getCapabilities().isBlank())
                ? List.of()
                : Arrays.stream(model.getCapabilities().split(","))
                .map(String::trim).filter(text -> !text.isBlank()).toList();
        return new ModelDtos.ModelView(
                model.getId(), model.getProvider(), model.getName(), modelRefOf(model),
                model.getContextWindow(), capabilities, model.getPriceIn(), model.getPriceOut(),
                model.getStatus(), model.isPrivateDeploy(), model.getCompliance(),
                model.getCallsToday(), model.getAvgLatency(), model.getPriority(),
                model.getFallbackModelId());
    }

    private List<ModelDtos.ContextHit> toContextHits(List<KnowledgeDtos.HitView> hits) {
        return hits.stream().map(hit -> new ModelDtos.ContextHit(
                hit.kbId(), hit.kbName(), hit.docName(), hit.chunkNo(),
                hit.similarity(), hit.text())).toList();
    }

    private String modelRefOf(LlmModelEntity model) {
        return model.getModelId() == null || model.getModelId().isBlank()
                ? model.getName() : model.getModelId();
    }
}

package com.omnisynth.model;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.common.TenantQuotaService;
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
    private final ApiKeyCipher apiKeyCipher;
    private final com.omnisynth.common.TenantScope tenantScope;
    private final TenantQuotaService tenantQuotaService;
    /** 指标更新锁：避免并发调用把累计值写回旧数据 */
    private final ConcurrentHashMap<String, Object> locks = new ConcurrentHashMap<>();

    public ModelRouterService(LlmModelRepository modelRepository,
                              LiteLlmClient llmClient,
                              KnowledgeService knowledgeService,
                              AuditService auditService,
                              OmniProperties properties,
                              ApiKeyCipher apiKeyCipher,
                              com.omnisynth.common.TenantScope tenantScope,
                              TenantQuotaService tenantQuotaService) {
        this.modelRepository = modelRepository;
        this.llmClient = llmClient;
        this.knowledgeService = knowledgeService;
        this.auditService = auditService;
        this.properties = properties;
        this.apiKeyCipher = apiKeyCipher;
        this.tenantScope = tenantScope;
        this.tenantQuotaService = tenantQuotaService;
    }

    /* ============================================================
     * 模型台账
     * ============================================================ */

    @Transactional(readOnly = true)
    public List<ModelDtos.ModelView> list() {
        return modelRepository.findAllByOrderByPriorityAsc().stream()
                .filter(m -> tenantScope.canAccess(m.getTenantId()))
                .map(this::toView).toList();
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

    /**
     * 接入自定义模型。
     *
     * <p>要求「请求地址 + 模型 ID + API 密钥」三要素齐全；密钥加密后落库，
     * 响应仅回传掩码。模型默认启用，优先级排在平台已有模型之后，避免自动接管默认路由。</p>
     */
    @Transactional
    public ModelDtos.ModelView create(ModelDtos.ModelCreateRequest request) {
        if (request == null) {
            throw BizException.badRequest("接入参数不能为空");
        }
        String modelId = trim(request.modelId());
        String baseUrl = normalizeBaseUrl(request.baseUrl());
        String apiKey = trim(request.apiKey());
        if (modelId.isBlank()) {
            throw BizException.badRequest("请填写模型 ID");
        }
        if (baseUrl.isBlank()) {
            throw BizException.badRequest("请填写自定义请求地址");
        }
        if (apiKey.isBlank()) {
            throw BizException.badRequest("请填写 API 密钥");
        }
        if (modelRepository.findByModelId(modelId).isPresent()) {
            throw BizException.badRequest("模型 ID「" + modelId + "」已存在");
        }
        String name = trim(request.name());
        if (name.isBlank()) {
            name = modelId;
        }
        if (name.length() > 64) {
            throw BizException.badRequest("模型展示名称不能超过 64 个字符");
        }

        LlmModelEntity model = new LlmModelEntity();
        model.setId(Ids.next("m"));
        model.setProvider(trim(request.provider()).isBlank() ? "自定义" : request.provider().trim());
        model.setName(name);
        model.setModelId(modelId);
        model.setApiFormat(trim(request.apiFormat()).isBlank() ? "OpenAI" : request.apiFormat().trim());
        model.setBaseUrl(baseUrl);
        model.setApiKeyCipher(apiKeyCipher.encrypt(apiKey));
        model.setModelSeries(trim(request.modelSeries()));
        model.setContextWindowIn(trim(request.contextWindowIn()));
        model.setContextWindowOut(trim(request.contextWindowOut()));
        model.setContextWindow(displayContext(model.getContextWindowIn(), model.getContextWindowOut()));
        List<String> capabilities = request.capabilities() == null || request.capabilities().isEmpty()
                ? List.of("文本生成") : request.capabilities();
        model.setCapabilities(String.join(",", capabilities));
        model.setPriceIn(request.priceIn() == null ? 0 : Math.max(0, request.priceIn()));
        model.setPriceOut(request.priceOut() == null ? 0 : Math.max(0, request.priceOut()));
        model.setStatus("启用");
        model.setPrivateDeploy(Boolean.TRUE.equals(request.privateDeploy()));
        model.setCompliance(trim(request.compliance()).isBlank() ? "需评估" : request.compliance().trim());
        model.setPriority(request.priority() == null ? nextPriority() : request.priority());
        model.setFallbackModelId(trim(request.fallbackModelId()).isBlank()
                ? null : request.fallbackModelId().trim());
        model.setTokenQuota(request.tokenQuota() == null ? 0 : Math.max(0, request.tokenQuota()));
        model.setTenantId(tenantScope.currentTenantId());
        model.setCreatedAt(LocalDateTime.now());
        model.setUpdatedAt(LocalDateTime.now());
        modelRepository.save(model);
        auditService.success("接入自定义模型", model.getName(), "模型", baseUrl);
        return toView(model);
    }

    /**
     * 修改已接入模型的配置。
     *
     * <p>字段级增量更新：请求中为 null / 空白的字段保持原配置不变；
     * API 密钥留空表示沿用原密钥，重新填写则覆盖加密存储；
     * 修改模型 ID 时校验全局唯一（排除自身）。每次修改写审计留痕。</p>
     */
    @Transactional
    public ModelDtos.ModelView update(String id, ModelDtos.ModelUpdateRequest request) {
        if (request == null) {
            throw BizException.badRequest("修改参数不能为空");
        }
        LlmModelEntity model = modelRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("模型不存在：" + id));

        // 模型 ID：非空才更新，且不得与其他模型重复
        String modelId = trim(request.modelId());
        if (!modelId.isBlank() && !modelId.equals(model.getModelId())
                && modelRepository.findByModelId(modelId).isPresent()) {
            throw BizException.badRequest("模型 ID「" + modelId + "」已存在");
        }
        if (!modelId.isBlank()) {
            model.setModelId(modelId);
        }
        // 请求地址：非空才更新（统一去尾部斜杠）
        String baseUrl = normalizeBaseUrl(request.baseUrl());
        if (!baseUrl.isBlank()) {
            model.setBaseUrl(baseUrl);
        }
        // API 密钥：留空沿用原密钥，填写则重新加密落库
        String apiKey = trim(request.apiKey());
        if (!apiKey.isBlank()) {
            model.setApiKeyCipher(apiKeyCipher.encrypt(apiKey));
        }
        // 展示名称：非空才更新，超长直接拒绝（与接入口径一致）
        String name = trim(request.name());
        if (!name.isBlank()) {
            if (name.length() > 64) {
                throw BizException.badRequest("模型展示名称不能超过 64 个字符");
            }
            model.setName(name);
        }
        // 其余配置：非空才更新
        String apiFormat = trim(request.apiFormat());
        if (!apiFormat.isBlank()) {
            model.setApiFormat(apiFormat);
        }
        String provider = trim(request.provider());
        if (!provider.isBlank()) {
            model.setProvider(provider);
        }
        String modelSeries = trim(request.modelSeries());
        if (!modelSeries.isBlank()) {
            model.setModelSeries(modelSeries);
        }
        String ctxIn = trim(request.contextWindowIn());
        if (!ctxIn.isBlank()) {
            model.setContextWindowIn(ctxIn);
        }
        String ctxOut = trim(request.contextWindowOut());
        if (!ctxOut.isBlank()) {
            model.setContextWindowOut(ctxOut);
        }
        if (request.capabilities() != null && !request.capabilities().isEmpty()) {
            model.setCapabilities(String.join(",", request.capabilities()));
        }
        if (request.priceIn() != null) {
            model.setPriceIn(Math.max(0, request.priceIn()));
        }
        if (request.priceOut() != null) {
            model.setPriceOut(Math.max(0, request.priceOut()));
        }
        if (request.privateDeploy() != null) {
            model.setPrivateDeploy(request.privateDeploy());
        }
        String compliance = trim(request.compliance());
        if (!compliance.isBlank()) {
            model.setCompliance(compliance);
        }
        if (request.priority() != null) {
            model.setPriority(request.priority());
        }
        if (request.fallbackModelId() != null) {
            model.setFallbackModelId(trim(request.fallbackModelId()).isBlank()
                    ? null : request.fallbackModelId().trim());
        }
        if (request.tokenQuota() != null) {
            model.setTokenQuota(Math.max(0, request.tokenQuota()));
        }
        // 上下文展示串随入/出窗口联动重算
        model.setContextWindow(displayContext(model.getContextWindowIn(), model.getContextWindowOut()));
        model.setUpdatedAt(LocalDateTime.now());
        modelRepository.save(model);
        auditService.success("修改模型配置", model.getName(), "模型",
                model.getProvider() + " · " + model.getModelId());
        return toView(model);
    }

    /** 删除模型：平台内置与自定义模型均可移除，删除后不再参与路由 */
    @Transactional
    public List<ModelDtos.ModelView> delete(String id) {
        LlmModelEntity model = modelRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("模型不存在：" + id));
        modelRepository.delete(model);
        auditService.success("删除模型", model.getName(), "模型",
                model.getProvider() + " · " + model.getModelId());
        return list();
    }

    /** 批量删除模型：逐个审计，返回最新清单 */
    @Transactional
    public List<ModelDtos.ModelView> deleteBatch(List<String> ids) {
        if (ids == null || ids.isEmpty()) {
            throw BizException.badRequest("请选择要删除的模型");
        }
        List<LlmModelEntity> targets = modelRepository.findAllById(ids);
        if (targets.isEmpty()) {
            throw BizException.notFound("所选模型不存在或已被删除");
        }
        for (LlmModelEntity model : targets) {
            modelRepository.delete(model);
            auditService.success("删除模型", model.getName(), "模型",
                    model.getProvider() + " · " + model.getModelId());
        }
        return list();
    }

    /** 接入前连通性测试：不落库，直接使用表单中的地址与密钥发起最小请求 */
    public ModelDtos.ConnectionResult testConnection(ModelDtos.ModelConnectionRequest request) {
        if (request == null) {
            throw BizException.badRequest("测试参数不能为空");
        }
        String baseUrl = normalizeBaseUrl(request.baseUrl());
        String apiKey = trim(request.apiKey());
        String modelId = trim(request.modelId());
        if (baseUrl.isBlank() || apiKey.isBlank() || modelId.isBlank()) {
            throw BizException.badRequest("请先完整填写地址、模型 ID 与 API 密钥");
        }
        return llmClient.probe(baseUrl, apiKey, modelId);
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
        return chatMessages(modelRef, systemPrompt, null, prompt, kbIds, topK, temperature, maxTokens);
    }

    /** 单轮聊天入口（可指定完整生成参数） */
    public ModelDtos.ChatResult chat(String modelRef, String systemPrompt, String prompt,
                                     List<String> kbIds, int topK, GenerationParams params) {
        return chatMessages(modelRef, systemPrompt, null, prompt, kbIds, topK, params);
    }

    /**
     * 多模态聊天入口（T-M5-01 / T-M5-03）。
     *
     * <p>{@code userMessages} 允许调用方自带用户消息（可含图片内容数组），
     * 传 null 时按「提示词 + 知识引用」自动拼装。</p>
     *
     * @param userMessages 自带用户消息；为 null 时用 {@code prompt} 拼装
     */
    public ModelDtos.ChatResult chatMessages(String modelRef, String systemPrompt,
                                             List<ModelDtos.ChatMessage> userMessages, String prompt,
                                             List<String> kbIds, int topK,
                                             Double temperature, Integer maxTokens) {
        return chatMessages(modelRef, systemPrompt, userMessages, prompt, kbIds, topK,
                GenerationParams.of(temperature, maxTokens));
    }

    /**
     * 多模态聊天入口（可指定完整生成参数）。
     *
     * <p>{@code userMessages} 允许调用方自带用户消息（可含图片内容数组），
     * 传 null 时按「提示词 + 知识引用」自动拼装。</p>
     *
     * @param params 温度、Top P、最大 Token、频率惩罚；未指定的项走平台默认
     */
    public ModelDtos.ChatResult chatMessages(String modelRef, String systemPrompt,
                                             List<ModelDtos.ChatMessage> userMessages, String prompt,
                                             List<String> kbIds, int topK,
                                             GenerationParams params) {
        // 计量与配额：先过租户配额再真正调用；计数在前，后续调用失败不回滚（一次调用即一次计量）
        tenantQuotaService.consume();

        // 1) 知识增强：先检索，再拼消息，保证回答有依据
        String searchText = prompt == null ? "" : prompt;
        List<KnowledgeDtos.HitView> hits = (kbIds == null || kbIds.isEmpty())
                ? List.of()
                : knowledgeService.retrieveForRuntime(kbIds, searchText, topK);
        List<ModelDtos.ChatMessage> messages = userMessages != null && !userMessages.isEmpty()
                ? mergeMessages(systemPrompt, hits, userMessages)
                : buildMessages(systemPrompt, prompt, hits);

        // 2) 择模：主模型 + 备用模型构成候选池
        List<LlmModelEntity> candidates = resolveCandidates(modelRef);
        List<String> attempted = new ArrayList<>();
        List<String> errors = new ArrayList<>();

        // 3) 依次尝试，成功即返回；全部失败则抛出聚合错误
        for (int i = 0; i < candidates.size(); i++) {
            LlmModelEntity model = candidates.get(i);
            attempted.add(model.getName());
            try {
                LiteLlmClient.LlmCompletion completion = llmClient.chat(model, messages, params);
                recordOutcome(model, completion.latencyMs(), true,
                        completion.promptTokens(), completion.completionTokens());
                auditService.success("调用大模型", model.getName(), "模型",
                        "耗时 " + completion.latencyMs() + "ms · tokens "
                                + (completion.promptTokens() + completion.completionTokens()));
                return new ModelDtos.ChatResult(
                        modelRefOf(model), model.getName(), completion.content(), completion.thinking(),
                        new ModelDtos.Usage(completion.promptTokens(), completion.completionTokens(),
                                completion.promptTokens() + completion.completionTokens()),
                        completion.latencyMs(), i > 0, attempted, toContextHits(hits));
            } catch (Exception e) {
                errors.add(model.getName() + "：" + e.getMessage());
                recordOutcome(model, 0, false, 0, 0);
                log.warn("模型调用失败，尝试下一个候选：{} {}", model.getName(), e.getMessage());
            }
        }
        auditService.record("调用大模型失败", String.join("/", attempted), "模型", "失败",
                String.join("；", errors));
        throw new BizException(502, "所有候选模型调用失败：" + String.join("；", errors));
    }

    /**
     * 流式聊天入口：与 {@link #chat} 同源的配额、检索、择模与降级逻辑，
     * 区别在于正文与思维链按增量回调，调用方直接转发给 SSE。
     *
     * <p>降级说明：仅在「还没向客户端推送任何内容」时才切换备用模型，
     * 避免已经输出的半截回答被重复拼接；已推流后失败按原样抛出。</p>
     */
    public ModelDtos.ChatResult streamChat(String modelRef, String systemPrompt, String prompt,
                                           List<String> kbIds, int topK,
                                           Double temperature, Integer maxTokens,
                                           LiteLlmClient.StreamHandler handler) {
        return streamChatMessages(modelRef, systemPrompt, null, prompt, kbIds, topK,
                temperature, maxTokens, handler);
    }

    /** 流式聊天入口（可指定完整生成参数） */
    public ModelDtos.ChatResult streamChat(String modelRef, String systemPrompt, String prompt,
                                           List<String> kbIds, int topK, GenerationParams params,
                                           LiteLlmClient.StreamHandler handler) {
        return streamChatMessages(modelRef, systemPrompt, null, prompt, kbIds, topK, params, handler);
    }

    /**
     * 多模态流式聊天入口（T-M5-01 / T-M5-03）：与 {@link #streamChat} 同源，
     * 但允许调用方自带用户消息（含图片内容数组）。
     */
    public ModelDtos.ChatResult streamChatMessages(String modelRef, String systemPrompt,
                                                   List<ModelDtos.ChatMessage> userMessages, String prompt,
                                                   List<String> kbIds, int topK,
                                                   Double temperature, Integer maxTokens,
                                                   LiteLlmClient.StreamHandler handler) {
        return streamChatMessages(modelRef, systemPrompt, userMessages, prompt, kbIds, topK,
                GenerationParams.of(temperature, maxTokens), handler);
    }

    /** 多模态流式聊天入口（可指定完整生成参数） */
    public ModelDtos.ChatResult streamChatMessages(String modelRef, String systemPrompt,
                                                   List<ModelDtos.ChatMessage> userMessages, String prompt,
                                                   List<String> kbIds, int topK,
                                                   GenerationParams params,
                                                   LiteLlmClient.StreamHandler handler) {
        tenantQuotaService.consume();

        String searchText = prompt == null ? "" : prompt;
        List<KnowledgeDtos.HitView> hits = (kbIds == null || kbIds.isEmpty())
                ? List.of()
                : knowledgeService.retrieveForRuntime(kbIds, searchText, topK);
        List<ModelDtos.ChatMessage> messages = userMessages != null && !userMessages.isEmpty()
                ? mergeMessages(systemPrompt, hits, userMessages)
                : buildMessages(systemPrompt, prompt, hits);

        List<LlmModelEntity> candidates = resolveCandidates(modelRef);
        List<String> attempted = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        boolean[] emitted = new boolean[1];

        for (int i = 0; i < candidates.size(); i++) {
            LlmModelEntity model = candidates.get(i);
            attempted.add(model.getName());
            boolean[] firstPiece = new boolean[]{true};
            try {
                LiteLlmClient.LlmCompletion completion = llmClient.stream(model, messages,
                        params, new LiteLlmClient.StreamHandler() {
                            @Override
                            public void onThinking(String piece) {
                                emitted[0] = true;
                                handler.onThinking(piece);
                            }

                            @Override
                            public void onContent(String piece) {
                                emitted[0] = true;
                                firstPiece[0] = false;
                                handler.onContent(piece);
                            }
                        });
                recordOutcome(model, completion.latencyMs(), true,
                        completion.promptTokens(), completion.completionTokens());
                auditService.success("调用大模型（流式）", model.getName(), "模型",
                        "耗时 " + completion.latencyMs() + "ms · tokens "
                                + (completion.promptTokens() + completion.completionTokens()));
                return new ModelDtos.ChatResult(
                        modelRefOf(model), model.getName(), completion.content(), completion.thinking(),
                        new ModelDtos.Usage(completion.promptTokens(), completion.completionTokens(),
                                completion.promptTokens() + completion.completionTokens()),
                        completion.latencyMs(), i > 0, attempted, toContextHits(hits));
            } catch (Exception e) {
                errors.add(model.getName() + "：" + e.getMessage());
                recordOutcome(model, 0, false, 0, 0);
                log.warn("模型流式调用失败：{} {}", model.getName(), e.getMessage());
                // 已向客户端推过内容时不再切换模型，避免回答错乱
                if (emitted[0]) {
                    throw e instanceof BizException biz ? biz
                            : new BizException(502, "流式调用中断：" + e.getMessage());
                }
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

        if (primary != null && "启用".equals(primary.getStatus())
                && supportsChat(primary) && withinQuota(primary)) {
            candidates.add(primary);
            seen.add(primary.getId());
        }
        if (properties.getLlm().isFallbackEnabled()) {
            if (primary != null && primary.getFallbackModelId() != null
                    && !primary.getFallbackModelId().isBlank()) {
                modelRepository.findByModelId(primary.getFallbackModelId())
                        .filter(item -> "启用".equals(item.getStatus())
                                && supportsChat(item) && withinQuota(item)
                                && !seen.contains(item.getId()))
                        .ifPresent(item -> {
                            candidates.add(item);
                            seen.add(item.getId());
                        });
            }
            for (LlmModelEntity item : enabled) {
                if (candidates.size() >= 3) {
                    break;
                }
                if (supportsChat(item) && withinQuota(item) && seen.add(item.getId())) {
                    candidates.add(item);
                }
            }
        }
        // 降级只允许落到真实可调用的模型：未配置接入地址/密钥的模型会走演示模式，
        // 一旦被当作备用，用户拿到的就是「演示文案」而不是真实回答，比直接报错更难发现
        candidates.removeIf(item -> !isCallable(item));
        if (candidates.isEmpty()) {
            String reason = primary == null ? "未找到配置的模型"
                    : !withinQuota(primary) ? "模型「" + primary.getName() + "」Token 配额已用尽"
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

    /**
     * 是否为可直接调用的真实模型。
     *
     * <p>模型自带接入地址与密钥才算真实可用；否则调用会落到演示分支。
     * 路由与降级都要按此过滤，避免把演示结果当成回答返回给用户。</p>
     */
    private boolean isCallable(LlmModelEntity model) {
        return model.getBaseUrl() != null && !model.getBaseUrl().isBlank()
                && model.getApiKeyCipher() != null && !model.getApiKeyCipher().isBlank();
    }

    /** 配额判断：0 表示不限；已用尽则不再参与路由 */
    private boolean withinQuota(LlmModelEntity model) {
        return model.getTokenQuota() <= 0 || model.getTokensUsed() < model.getTokenQuota();
    }

    /* ============================================================
     * Token 计量与成本报表
     * ============================================================ */

    @Transactional(readOnly = true)
    public List<ModelDtos.ModelUsageView> usage() {
        return modelRepository.findAllByOrderByPriorityAsc().stream().map(this::toUsageView).toList();
    }

    @Transactional(readOnly = true)
    public ModelDtos.CostReportView costReport() {
        List<ModelDtos.ModelUsageView> models = usage();
        long tokens = models.stream().mapToLong(ModelDtos.ModelUsageView::tokensUsed).sum();
        long calls = models.stream().mapToLong(ModelDtos.ModelUsageView::callsToday).sum();
        double cost = models.stream().mapToDouble(ModelDtos.ModelUsageView::cost).sum();
        return new ModelDtos.CostReportView(models, tokens, calls,
                Math.round(cost * 100) / 100.0, "CNY");
    }

    /** 设置模型 Token 配额：0 表示不限制 */
    @Transactional
    public ModelDtos.ModelUsageView updateQuota(String id, long tokenQuota) {
        if (tokenQuota < 0) {
            throw BizException.badRequest("Token 配额不能为负数");
        }
        LlmModelEntity model = modelRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("模型不存在：" + id));
        model.setTokenQuota(tokenQuota);
        model.setUpdatedAt(LocalDateTime.now());
        modelRepository.save(model);
        auditService.success("调整模型配额", model.getName(), "模型", String.valueOf(tokenQuota));
        return toUsageView(model);
    }

    private ModelDtos.ModelUsageView toUsageView(LlmModelEntity model) {
        double cost = model.getTokensIn() / 1000.0 * model.getPriceIn()
                + model.getTokensOut() / 1000.0 * model.getPriceOut();
        double percent = model.getTokenQuota() <= 0 ? 0
                : Math.round(model.getTokensUsed() * 1000.0 / model.getTokenQuota()) / 10.0;
        return new ModelDtos.ModelUsageView(model.getId(), model.getName(), model.getProvider(),
                modelRefOf(model), model.getCallsToday(), model.getTokensIn(), model.getTokensOut(),
                model.getTokensUsed(), model.getTokenQuota(), percent,
                Math.round(cost * 100) / 100.0);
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

    /**
     * 合并「系统提示 + 知识引用」与调用方自带的用户消息（T-M5-01）。
     *
     * <p>多模态消息可能带图片内容数组，不能走 buildMessages 的字符串拼装，
     * 因此这里只负责把 system 段前置、用户消息原样保留在最后。</p>
     */
    private List<ModelDtos.ChatMessage> mergeMessages(String systemPrompt,
                                                      List<KnowledgeDtos.HitView> hits,
                                                      List<ModelDtos.ChatMessage> userMessages) {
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
        messages.addAll(userMessages);
        return messages;
    }

    /* ============================================================
     * 指标与种子
     * ============================================================ */

    /** 记录调用结果：累计调用量、Token 用量，EWMA 更新平均延迟 */
    private void recordOutcome(LlmModelEntity model, long latency, boolean success,
                               int promptTokens, int completionTokens) {
        synchronized (locks.computeIfAbsent(model.getId(), key -> new Object())) {
            LlmModelEntity current = modelRepository.findById(model.getId()).orElse(model);
            current.setCallsToday(current.getCallsToday() + 1);
            if (success) {
                current.setTokensIn(current.getTokensIn() + Math.max(0, promptTokens));
                current.setTokensOut(current.getTokensOut() + Math.max(0, completionTokens));
                current.setTokensUsed(current.getTokensUsed()
                        + Math.max(0, promptTokens) + Math.max(0, completionTokens));
            }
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
        model.setTenantId(tenantScope.currentTenantId());
        model.setCreatedAt(LocalDateTime.now());
        model.setUpdatedAt(LocalDateTime.now());
        modelRepository.save(model);
    }

    private ModelDtos.ModelView toView(LlmModelEntity model) {
        List<String> capabilities = (model.getCapabilities() == null || model.getCapabilities().isBlank())
                ? List.of()
                : Arrays.stream(model.getCapabilities().split(","))
                .map(String::trim).filter(text -> !text.isBlank()).toList();
        boolean hasKey = model.getApiKeyCipher() != null && !model.getApiKeyCipher().isBlank();
        return new ModelDtos.ModelView(
                model.getId(), model.getProvider(), model.getName(), modelRefOf(model),
                model.getApiFormat() == null ? "OpenAI" : model.getApiFormat(),
                model.getBaseUrl(), model.getModelSeries(),
                model.getContextWindow(), model.getContextWindowIn(), model.getContextWindowOut(),
                capabilities, model.getPriceIn(), model.getPriceOut(),
                model.getStatus(), model.isPrivateDeploy(), model.getCompliance(),
                model.getCallsToday(), model.getAvgLatency(), model.getPriority(),
                model.getFallbackModelId(), hasKey, hasKey ? apiKeyCipher.mask(model.getApiKeyCipher()) : "",
                model.getTokenQuota(), model.getTokensUsed(), model.getTokensIn(), model.getTokensOut());
    }

    private String trim(String value) {
        return value == null ? "" : value.trim();
    }

    /** 请求地址统一去掉尾部斜杠，前缀必须是 http(s) */
    private String normalizeBaseUrl(String baseUrl) {
        String normalized = trim(baseUrl);
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        if (normalized.isBlank()) {
            return "";
        }
        if (!normalized.startsWith("http://") && !normalized.startsWith("https://")) {
            throw BizException.badRequest("请求地址必须以 http:// 或 https:// 开头");
        }
        return normalized;
    }

    /** 上下文窗口展示：输入/输出都有值时合并展示 */
    private String displayContext(String input, String output) {
        if (input.isBlank()) {
            return output;
        }
        return output.isBlank() ? input : input + "/" + output;
    }

    /** 自定义模型默认排在已有模型之后，避免自动成为默认路由 */
    private int nextPriority() {
        return modelRepository.findAll().stream().mapToInt(LlmModelEntity::getPriority)
                .max().orElse(10) + 10;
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

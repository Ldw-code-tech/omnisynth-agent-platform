package com.omnisynth.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.BizException;
import com.omnisynth.model.LiteLlmClient;
import com.omnisynth.model.ModelDtos;
import com.omnisynth.model.ModelRouterService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.stream.Collectors;

/**
 * 智能体对话创建服务。
 *
 * <p>把多轮对话交给平台已接入的模型做意图理解，模型按约定返回自然语言回复与
 * {@link AgentDtos.DialogueDraft}；前端确认后仍走标准创建接口落库，
 * 因此对话创建与表单创建共用同一套校验与生命周期。</p>
 */
@Service
public class AgentDialogueService {

    private static final Logger log = LoggerFactory.getLogger(AgentDialogueService.class);

    private static final Set<String> FORMS = Set.of(
            "监测预警型", "流程执行型", "内容生成型", "检索问答型", "审核校验型", "交互服务型");
    private static final Set<String> PRIORITIES = Set.of("P0", "P1", "P2");
    private static final int MAX_MESSAGES = 20;
    private static final int MAX_CONTENT = 4000;

    private final ModelRouterService modelRouterService;
    private final AgentRepository agentRepository;
    private final ObjectMapper objectMapper;
    /** 与对话流式接口共用线程池，避免占用 Tomcat 请求线程 */
    private final Executor chatExecutor;

    public AgentDialogueService(ModelRouterService modelRouterService,
                                AgentRepository agentRepository,
                                ObjectMapper objectMapper,
                                @Qualifier("chatExecutor") Executor chatExecutor) {
        this.modelRouterService = modelRouterService;
        this.agentRepository = agentRepository;
        this.objectMapper = objectMapper;
        this.chatExecutor = chatExecutor;
    }

    /** 对话理解：调用选定模型，返回回复文本与结构化草稿 */
    public AgentDtos.DialogueResult chat(AgentDtos.DialogueRequest request) {
        List<AgentDtos.DialogueMessage> history = normalize(request);
        String system = buildSystemPrompt();
        String prompt = toPrompt(history, request.attachments());

        ModelDtos.ChatResult result = modelRouterService.chat(
                request.modelId(), system, prompt, List.of(), 0, 0.2, 1500);
        return parse(result, request.modelId());
    }

    /**
     * 对话理解（流式）：思维链按增量推送，结束时补一帧 done 给出解析后的答复与草稿。
     *
     * <p>模型被要求「只输出 JSON」，逐 token 推给前端会出现未闭合的 JSON 片段，
     * 因此正文不逐字推送，而由 done 帧一次性给出解析后的可读答复；</p>
     */
    public SseEmitter stream(AgentDtos.DialogueRequest request) {
        List<AgentDtos.DialogueMessage> history = normalize(request);
        String system = buildSystemPrompt();
        String prompt = toPrompt(history, request.attachments());
        SseEmitter emitter = new SseEmitter(540_000L);
        chatExecutor.execute(() -> doStream(request.modelId(), system, prompt, emitter));
        return emitter;
    }

    private void doStream(String modelId, String system, String prompt, SseEmitter emitter) {
        StringBuilder thinking = new StringBuilder();
        boolean[] closed = new boolean[1];
        try {
            emitter.send(SseEmitter.event().name("start")
                    .data(Map.of("modelId", modelId == null ? "" : modelId), MediaType.APPLICATION_JSON));
            ModelDtos.ChatResult result = modelRouterService.streamChat(
                    modelId, system, prompt, List.of(), 0, 0.2, 1500,
                    new LiteLlmClient.StreamHandler() {
                        @Override
                        public void onThinking(String piece) {
                            thinking.append(piece);
                            emit(emitter, closed, "thinking", Map.of("text", piece));
                        }

                        @Override
                        public void onContent(String piece) {
                            // JSON 片段不适合直接展示，正文由 done 帧统一给出解析结果
                        }
                    });
            AgentDtos.DialogueResult parsed = parse(result, modelId);
            Map<String, Object> done = new LinkedHashMap<>();
            done.put("reply", parsed.reply());
            done.put("ready", parsed.ready());
            done.put("draft", parsed.draft());
            done.put("modelId", parsed.modelId());
            done.put("thinking", result.thinking() == null ? thinking.toString() : result.thinking());
            done.put("tokens", result.usage() == null ? 0 : result.usage().totalTokens());
            done.put("latencyMs", result.latencyMs());
            emitter.send(SseEmitter.event().name("done").data(done, MediaType.APPLICATION_JSON));
            emitter.complete();
        } catch (Exception e) {
            log.warn("对话创建流式失败：{}", e.getMessage());
            emit(emitter, closed, "error",
                    Map.of("message", e.getMessage() == null ? "回复失败" : e.getMessage()));
            // 已通过 error 帧告知前端，直接正常结束：completeWithError 会在响应已提交后
            // 再触发一次全局异常处理，日志里刷 AccessDenied / 无法写 JSON 的噪音
            emitter.complete();
        }
    }

    /** 单帧推送：客户端断开后静默丢弃后续分片，避免刷大量 IOException 日志 */
    private void emit(SseEmitter emitter, boolean[] closed, String event, Map<String, Object> data) {
        if (closed[0]) {
            return;
        }
        try {
            emitter.send(SseEmitter.event().name(event).data(data, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException e) {
            closed[0] = true;
        }
    }

    /** 入参校验与裁剪：空消息直接拒绝，超长对话只保留最近若干轮 */
    private List<AgentDtos.DialogueMessage> normalize(AgentDtos.DialogueRequest request) {
        if (request == null || request.messages() == null || request.messages().isEmpty()) {
            throw BizException.badRequest("对话内容不能为空");
        }
        List<AgentDtos.DialogueMessage> history = request.messages().stream()
                .filter(m -> m != null && m.content() != null && !m.content().isBlank())
                .toList();
        if (history.isEmpty()) {
            throw BizException.badRequest("对话内容不能为空");
        }
        return history.size() > MAX_MESSAGES
                ? history.subList(history.size() - MAX_MESSAGES, history.size())
                : history;
    }

    /** 多轮对话拼成单条提示词，保持与原有非流式入口完全一致的上下文口径 */
    private String toPrompt(List<AgentDtos.DialogueMessage> history,
                            List<AgentDtos.DialogueAttachment> attachments) {
        String transcript = history.stream()
                .map(m -> ("assistant".equalsIgnoreCase(m.role()) ? "助手：" : "用户：") + cut(m.content()))
                .collect(Collectors.joining("\n"));
        StringBuilder prompt = new StringBuilder("以下是当前对话：\n").append(transcript).append('\n');
        // 附件正文（前端抽取的文本）直接作为参考材料，避免模型对用户提到的附件无从下手
        if (attachments != null && !attachments.isEmpty()) {
            prompt.append("\n用户本轮附带的材料：\n");
            for (AgentDtos.DialogueAttachment item : attachments) {
                if (item == null || item.text() == null || item.text().isBlank()) {
                    continue;
                }
                prompt.append("【").append(cut(item.name(), 80)).append("】\n")
                        .append(cut(item.text(), MAX_CONTENT)).append('\n');
            }
        }
        return prompt.append("\n请基于以上对话继续，并严格按约定只输出 JSON。").toString();
    }

    /** 系统提示：约束模型先追问、信息足够时输出可落库的草稿 */
    private String buildSystemPrompt() {
        String domains = agentRepository.findAll().stream()
                .map(AgentEntity::getDomain)
                .filter(d -> d != null && !d.isBlank())
                .distinct()
                .limit(12)
                .collect(Collectors.joining("、"));
        if (domains.isBlank()) {
            domains = "会议全流程智能保障、人事、行政与合规辅助";
        }
        return """
                你是「万象智合」平台的智能体配置专家。用户只提供智能体名称和一句话简介，
                你要一次直接写出可直接投入使用的系统提示词，不要反问、不要要求补充信息。
                写作要求：
                1. 提示词用「你是……」开头，明确角色、服务对象、要达成的目标；
                2. 写清工作步骤与判断规则，覆盖常见边界情况；需要人工确认的环节要写明；
                3. 写明输出格式与语气要求，语言具体、可执行，不要出现变量占位符、示例对话等开发术语；
                4. 长度 300-600 字，用自然段落或编号列出，不要使用 Markdown 标题符号；
                5. 只输出一个 JSON 对象，不要输出代码块或任何多余文字，格式：
                {"reply":"一句话说明你如何理解这个智能体","ready":true,"draft":{"name":"不超过 20 字的名称","domain":"业务域","group":"场景组","form":"监测预警型|流程执行型|内容生成型|检索问答型|审核校验型|交互服务型","priority":"P0|P1|P2","description":"一句话说明解决什么问题","prompt":"完整的系统提示词","capabilities":["能力1","能力2"],"tools":["需要的工具或系统"],"hitl":true}}
                6. form 只能取给定枚举值，priority 只能取 P0/P1/P2；domain 优先使用平台已有业务域：%s。
                7. reply 用中文，简洁直白，避免专业术语，不要重复整个 JSON。
                """.formatted(domains);
    }

    /** 解析模型输出：剥离代码块，提取首个 JSON 对象 */
    private AgentDtos.DialogueResult parse(ModelDtos.ChatResult result, String modelId) {
        String content = result.content() == null ? "" : result.content().trim();
        JsonNode node = readJson(content);
        if (node == null) {
            String reply = content.isBlank() ? "模型未返回内容，请补充需求后重试。" : content;
            return new AgentDtos.DialogueResult(reply, false, null, modelId);
        }
        AgentDtos.DialogueDraft draft = node.path("draft").isObject() ? toDraft(node.path("draft")) : null;
        boolean ready = node.path("ready").asBoolean(draft != null) && draft != null;
        String reply = text(node.path("reply"), ready ? "已生成智能体草稿，请确认后创建。" : "请继续补充需求。");
        return new AgentDtos.DialogueResult(reply, ready, draft, modelId);
    }

    /** 从回复中提取 JSON；容忍 ```json 围栏与前后解释文字 */
    private JsonNode readJson(String content) {
        int start = content.indexOf('{');
        int end = content.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            return objectMapper.readTree(content.substring(start, end + 1));
        } catch (Exception e) {
            log.warn("对话创建：模型返回内容不是合法 JSON，按纯文本处理");
            return null;
        }
    }

    /** 字段归一：枚举兜底、长度裁剪，避免模型输出直接污染落库数据 */
    private AgentDtos.DialogueDraft toDraft(JsonNode node) {
        String name = cut(text(node.path("name"), "对话创建智能体"), 120);
        String domain = cut(text(node.path("domain"), "其他"), 80);
        String group = cut(text(node.path("group"), "默认"), 80);
        String form = text(node.path("form"), "内容生成型");
        if (!FORMS.contains(form)) {
            form = "内容生成型";
        }
        String priority = text(node.path("priority"), "P1").toUpperCase(Locale.ROOT);
        if (!PRIORITIES.contains(priority)) {
            priority = "P1";
        }
        String description = cut(text(node.path("description"), ""), 500);
        String prompt = text(node.path("prompt"), "");
        // 对话草稿未显式选择分类时，按业务域/场景组/名称推断，与表单创建使用同一口径
        String agentType = AgentCategory.resolve(
                text(node.path("agentType"), ""), domain, group, name);
        return new AgentDtos.DialogueDraft(
                name, domain, group, form, agentType, priority, description, prompt,
                strings(node.path("capabilities"), 6),
                strings(node.path("tools"), 8),
                node.path("hitl").asBoolean(false));
    }

    private List<String> strings(JsonNode node, int limit) {
        if (!node.isArray()) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        for (JsonNode item : node) {
            String value = item.asText("").trim();
            if (!value.isBlank()) {
                values.add(value);
            }
            if (values.size() >= limit) {
                break;
            }
        }
        return values;
    }

    private String text(JsonNode node, String fallback) {
        return node.isMissingNode() || node.isNull() ? fallback : node.asText(fallback).trim();
    }

    private String cut(String value) {
        return cut(value, MAX_CONTENT);
    }

    private String cut(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}

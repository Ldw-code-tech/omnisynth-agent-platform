package com.omnisynth.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.BizException;
import com.omnisynth.model.ModelDtos;
import com.omnisynth.model.ModelRouterService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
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

    public AgentDialogueService(ModelRouterService modelRouterService,
                                AgentRepository agentRepository,
                                ObjectMapper objectMapper) {
        this.modelRouterService = modelRouterService;
        this.agentRepository = agentRepository;
        this.objectMapper = objectMapper;
    }

    /** 对话理解：调用选定模型，返回回复文本与结构化草稿 */
    public AgentDtos.DialogueResult chat(AgentDtos.DialogueRequest request) {
        if (request == null || request.messages() == null || request.messages().isEmpty()) {
            throw BizException.badRequest("对话内容不能为空");
        }
        List<AgentDtos.DialogueMessage> history = request.messages().stream()
                .filter(m -> m != null && m.content() != null && !m.content().isBlank())
                .toList();
        if (history.isEmpty()) {
            throw BizException.badRequest("对话内容不能为空");
        }
        if (history.size() > MAX_MESSAGES) {
            history = history.subList(history.size() - MAX_MESSAGES, history.size());
        }

        String system = buildSystemPrompt();
        String transcript = history.stream()
                .map(m -> ("assistant".equalsIgnoreCase(m.role()) ? "助手：" : "用户：") + cut(m.content()))
                .collect(Collectors.joining("\n"));
        String prompt = "以下是当前对话：\n" + transcript + "\n\n请基于以上对话继续，并严格按约定只输出 JSON。";

        ModelDtos.ChatResult result = modelRouterService.chat(
                request.modelId(), system, prompt, List.of(), 0, 0.2, 1500);
        return parse(result, request.modelId());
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
                你是「万象智合」平台的智能体需求分析师，帮助业务人员通过对话创建智能体。
                你的任务：
                1. 理解用户要解决的业务问题，必要时提出 1-3 个关键追问（使用对象、触发方式、输入输出、是否需要人工确认）。
                2. 信息足够时，给出完整的智能体配置；信息不足时 readiness 为 false，draft 为 null。
                3. 只输出一个 JSON 对象，不要输出 Markdown 代码块或任何多余文字，格式：
                {"reply":"给用户的简洁中文回复","ready":true,"draft":{"name":"不超过 20 字的名称","domain":"业务域","group":"场景组","form":"监测预警型|流程执行型|内容生成型|检索问答型|审核校验型|交互服务型","priority":"P0|P1|P2","description":"一句话说明解决什么问题","prompt":"可执行的系统提示词","capabilities":["能力1","能力2"],"tools":["需要的工具或系统"],"hitl":true}}
                4. form 只能取给定枚举值，priority 只能取 P0/P1/P2；domain 优先使用平台已有业务域：%s。
                5. reply 用中文，简洁专业，不要重复整个 JSON。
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

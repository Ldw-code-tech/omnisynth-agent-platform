package com.omnisynth.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.BizException;
import com.omnisynth.knowledge.KnowledgeDtos;
import com.omnisynth.knowledge.KnowledgeService;
import com.omnisynth.model.ModelDtos;
import com.omnisynth.model.ModelRouterService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 原子能力真实执行服务（T-M3-04，补齐一期 G5）。
 *
 * <p>一期原子库的「调用测试」只在前端造演示响应，技能体系一旦依赖它，
 * 就会把模拟结果当真实能力对外交付。这里按原子分类接真实链路：</p>
 *
 * <ul>
 *   <li>{@code 知识问答}：走知识库检索 + 模型生成，返回答案与引用来源；</li>
 *   <li>{@code 内容生成}：走模型路由生成正文；</li>
 *   <li>{@code 审核检测}：走模型路由做风险判定，要求返回结构化 JSON；</li>
 *   <li>{@code 数据分析}：走模型路由对给定数据做汇总解读。</li>
 * </ul>
 *
 * <p>不伪造任何结果：模型未配置或调用失败时直接抛错，由调用方呈现失败原因。</p>
 */
@Service
public class AtomRuntime {

    private static final Logger log = LoggerFactory.getLogger(AtomRuntime.class);

    /** 原子分类常量，避免各处硬编码中文字符串 */
    private static final String CATEGORY_QA = "知识问答";
    private static final String CATEGORY_GEN = "内容生成";
    private static final String CATEGORY_REVIEW = "审核检测";
    private static final String CATEGORY_ANALYSIS = "数据分析";

    private final AtomRepository atomRepository;
    private final ModelRouterService modelRouterService;
    private final KnowledgeService knowledgeService;
    private final ObjectMapper objectMapper;

    public AtomRuntime(AtomRepository atomRepository, ModelRouterService modelRouterService,
                       KnowledgeService knowledgeService, ObjectMapper objectMapper) {
        this.atomRepository = atomRepository;
        this.modelRouterService = modelRouterService;
        this.knowledgeService = knowledgeService;
        this.objectMapper = objectMapper;
    }

    /**
     * 执行原子能力。
     *
     * @param atomId 原子 ID
     * @param input  入参（Map 结构，取自技能或工作流节点的输入契约）
     * @return 执行结果：输出体、耗时、使用模型与引用来源
     */
    public ExecutionResult execute(String atomId, Map<String, Object> input) {
        AtomEntity atom = atomRepository.findById(atomId)
                .orElseThrow(() -> BizException.notFound("原子能力不存在：" + atomId));
        if ("维护中".equals(atom.getStatus())) {
            throw BizException.conflict("原子能力维护中，暂不可调用：" + atom.getName());
        }
        Map<String, Object> args = input == null ? Map.of() : input;
        long start = System.currentTimeMillis();

        Map<String, Object> output;
        String modelRef = null;
        List<KnowledgeDtos.HitView> hits = List.of();

        switch (atom.getCategory() == null ? "" : atom.getCategory()) {
            case CATEGORY_QA -> {
                String question = requireText(args, "question", "问题不能为空");
                List<String> kbIds = stringList(args.get("kbIds"));
                int topK = intOf(args.get("topK"), 5);
                hits = knowledgeService.retrieveForRuntime(kbIds, question, topK);
                ModelDtos.ChatResult result = modelRouterService.chat(
                        stringOf(args.get("modelRef")), qaSystemPrompt(), question, kbIds, topK,
                        doubleOf(args.get("temperature"), 0.2), intOf(args.get("maxTokens"), 8192));
                modelRef = result.modelId();
                output = new LinkedHashMap<>();
                output.put("answer", result.content());
                output.put("citations", citations(hits));
                output.put("usage", usage(result));
            }
            case CATEGORY_GEN -> {
                String prompt = requireText(args, "prompt", "提示词不能为空");
                ModelDtos.ChatResult result = modelRouterService.chat(
                        stringOf(args.get("modelRef")), genSystemPrompt(args), prompt, null, 0,
                        doubleOf(args.get("temperature"), 0.6), intOf(args.get("maxTokens"), 8192));
                modelRef = result.modelId();
                output = new LinkedHashMap<>();
                output.put("content", result.content());
                output.put("usage", usage(result));
            }
            case CATEGORY_REVIEW -> {
                String content = requireText(args, "content", "待审核内容不能为空");
                ModelDtos.ChatResult result = modelRouterService.chat(
                        stringOf(args.get("modelRef")), reviewSystemPrompt(), content, null, 0,
                        0.0, intOf(args.get("maxTokens"), 8192));
                modelRef = result.modelId();
                output = new LinkedHashMap<>();
                output.put("verdict", parseVerdict(result.content()));
                output.put("raw", result.content());
                output.put("usage", usage(result));
            }
            case CATEGORY_ANALYSIS -> {
                String question = requireText(args, "question", "分析问题不能为空");
                Object dataset = args.get("dataset");
                String prompt = "数据：" + toJson(dataset == null ? Map.of() : dataset)
                        + "\n分析要求：" + question;
                ModelDtos.ChatResult result = modelRouterService.chat(
                        stringOf(args.get("modelRef")), analysisSystemPrompt(), prompt, null, 0,
                        doubleOf(args.get("temperature"), 0.3), intOf(args.get("maxTokens"), 8192));
                modelRef = result.modelId();
                output = new LinkedHashMap<>();
                output.put("summary", result.content());
                output.put("usage", usage(result));
            }
            default -> throw BizException.badRequest("暂不支持的原子分类：" + atom.getCategory());
        }

        long cost = System.currentTimeMillis() - start;
        log.info("原子执行完成 atom={} category={} cost={}ms", atom.getId(), atom.getCategory(), cost);
        return new ExecutionResult(atom.getId(), atom.getName(), atom.getCategory(), output, cost,
                modelRef, hits.size());
    }

    /* ============================ 提示词 ============================ */

    private String qaSystemPrompt() {
        return "你是企业知识助手。只依据提供的参考资料回答，资料不足时明确说明「资料中未找到」，"
                + "不要臆造事实。回答使用简体中文，必要时分点陈述。";
    }

    private String genSystemPrompt(Map<String, Object> args) {
        String style = stringOf(args.get("style"));
        String base = "你是企业内容撰写助手，输出简体中文成稿，不加任何解释性前缀。";
        return style == null || style.isBlank() ? base : base + "写作风格要求：" + style;
    }

    private String reviewSystemPrompt() {
        return "你是内容合规审核员。判断给定内容是否存在违规、绝对化用语、敏感信息或事实风险，"
                + "只输出 JSON：{\"pass\":true/false,\"riskLevel\":\"低|中|高\",\"labels\":[],\"suggestion\":\"\"}";
    }

    private String analysisSystemPrompt() {
        return "你是数据分析助手。基于给定数据给出结论、异常点与可执行建议，结论必须能追溯到数据，"
                + "不得编造未提供的数字。使用简体中文。";
    }

    /* ============================ 入参与结果处理 ============================ */

    private String requireText(Map<String, Object> args, String key, String message) {
        String value = stringOf(args.get(key));
        if (value == null || value.isBlank()) {
            throw BizException.badRequest(message);
        }
        return value;
    }

    /** 审核结果抽取：模型未按 JSON 返回时降级成「原文 + 未知结论」，不伪造通过 */
    private Map<String, Object> parseVerdict(String content) {
        Map<String, Object> verdict = new LinkedHashMap<>();
        try {
            int start = content.indexOf('{');
            int end = content.lastIndexOf('}');
            if (start >= 0 && end > start) {
                verdict.putAll(objectMapper.readValue(content.substring(start, end + 1),
                        new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {
                        }));
                return verdict;
            }
        } catch (Exception e) {
            log.warn("审核结果非标准 JSON，降级返回原文：{}", e.getMessage());
        }
        verdict.put("pass", null);
        verdict.put("riskLevel", "未知");
        verdict.put("suggestion", "模型未返回结构化结论，请人工复核");
        return verdict;
    }

    private List<Map<String, Object>> citations(List<KnowledgeDtos.HitView> hits) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (KnowledgeDtos.HitView hit : hits) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("docName", hit.docName());
            item.put("chunkNo", hit.chunkNo());
            item.put("similarity", hit.similarity());
            item.put("text", hit.text());
            list.add(item);
        }
        return list;
    }

    private Map<String, Object> usage(ModelDtos.ChatResult result) {
        Map<String, Object> map = new LinkedHashMap<>();
        if (result.usage() != null) {
            map.put("promptTokens", result.usage().promptTokens());
            map.put("completionTokens", result.usage().completionTokens());
            map.put("totalTokens", result.usage().totalTokens());
        }
        map.put("latencyMs", result.latencyMs());
        return map;
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw BizException.badRequest("入参序列化失败：" + e.getMessage());
        }
    }

    private String stringOf(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private int intOf(Object value, int fallback) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return value == null ? fallback : Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private Double doubleOf(Object value, double fallback) {
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        try {
            return value == null ? fallback : Double.parseDouble(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private List<String> stringList(Object value) {
        if (value instanceof List<?> list) {
            return list.stream().filter(item -> item != null && !String.valueOf(item).isBlank())
                    .map(String::valueOf).toList();
        }
        if (value == null) {
            return List.of();
        }
        String text = String.valueOf(value);
        return text.isBlank() ? List.of() : List.of(text);
    }

    /**
     * 原子执行结果。
     *
     * @param output    业务输出体，字段随原子分类不同
     * @param costMs    真实耗时，替代一期的模拟耗时
     * @param modelRef  实际使用的模型，未调用模型时为 null
     * @param hitCount  知识检索命中片段数，非知识问答为 0
     */
    public record ExecutionResult(
            String atomId,
            String atomName,
            String category,
            Map<String, Object> output,
            long costMs,
            String modelRef,
            int hitCount
    ) {
    }
}

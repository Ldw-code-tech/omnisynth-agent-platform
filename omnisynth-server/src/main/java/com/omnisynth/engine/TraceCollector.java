package com.omnisynth.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Step 级 trace 采集器（T-M10-02）。
 *
 * <p><b>职责边界</b>：只负责「把一次调用的可观测信息整理成节点列 + traceMeta JSON」，
 * 不负责落库、不负责计时。落库由 {@code TaskExecutionState} / {@code ExecutionService}
 * 在写节点时统一调用 {@link #applyTo}，因此不存在第二套写入口，天然满足
 * 「覆盖率 100%、不双写」的验收口径。</p>
 *
 * <p><b>为什么不做全局拦截</b>：模型/工具/技能三类调用的入参出参与调用上下文只在
 * 执行线程里可得（executionId、nodeId、租户、智能体），用 Spring AOP 拦截只能拿到
 * 方法签名，拿不到「这次调用属于哪个任务的哪一步」。所以采集点放在执行器里显式调用，
 * 由执行器把上下文传进来。</p>
 */
@Component
public class TraceCollector {

    private static final Logger log = LoggerFactory.getLogger(TraceCollector.class);

    /** 调用类型：模型 */
    public static final String TYPE_MODEL = "model";
    /** 调用类型：工具 */
    public static final String TYPE_TOOL = "tool";
    /** 调用类型：技能 */
    public static final String TYPE_SKILL = "skill";
    /** 调用类型：知识检索 */
    public static final String TYPE_KNOWLEDGE = "knowledge";
    /** 调用类型：交付 */
    public static final String TYPE_DELIVER = "deliver";
    /** 调用类型：控制 / 触发 / 输出等无外部调用的节点 */
    public static final String TYPE_CONTROL = "control";

    /** traceMeta 里输入摘要的最大长度，避免长 prompt 把节点行撑爆 */
    private static final int INPUT_SUMMARY_LIMIT = 2000;
    /** traceMeta 里输出摘要的最大长度 */
    private static final int OUTPUT_SUMMARY_LIMIT = 2000;

    private final ObjectMapper objectMapper;
    private final OtelExporter otelExporter;

    public TraceCollector(ObjectMapper objectMapper, OtelExporter otelExporter) {
        this.objectMapper = objectMapper;
        this.otelExporter = otelExporter;
    }

    /**
     * 一次调用的 trace 记录。
     *
     * @param type             调用类型，取 {@code TYPE_*} 常量
     * @param target           模型名 / 工具名 / 技能别名
     * @param promptTokens     输入 tokens，非模型调用传 0
     * @param completionTokens 输出 tokens，非模型调用传 0
     * @param input            入参（任意对象，内部转 JSON 摘要）
     * @param output           出参（任意对象，内部转 JSON 摘要）
     * @param error            失败原因，成功为 null
     * @param traceId          调用链 ID，可为 null
     * @param latencyMs        调用耗时（毫秒），用于「这一步为什么慢」的定位
     */
    public record TraceCall(String type, String target, long promptTokens, long completionTokens,
                            Object input, Object output, String error, String traceId, long latencyMs) {

        public static TraceCall model(String modelName, long promptTokens, long completionTokens,
                                      Object input, Object output, String error, String traceId) {
            return new TraceCall(TYPE_MODEL, modelName, promptTokens, completionTokens,
                    input, output, error, traceId, 0);
        }

        public static TraceCall tool(String toolName, Object input, Object output, String error,
                                     String traceId, long latencyMs) {
            return new TraceCall(TYPE_TOOL, toolName, 0, 0, input, output, error, traceId, latencyMs);
        }

        public static TraceCall skill(String alias, Object input, Object output, String error, String traceId) {
            return new TraceCall(TYPE_SKILL, alias, 0, 0, input, output, error, traceId, 0);
        }

        public static TraceCall knowledge(String knowledgeIds, Object input, Object output,
                                          String error, String traceId) {
            return new TraceCall(TYPE_KNOWLEDGE, knowledgeIds, 0, 0, input, output, error, traceId, 0);
        }

        public static TraceCall deliver(String fileName, Object input, Object output, String error) {
            return new TraceCall(TYPE_DELIVER, fileName, 0, 0, input, output, error, null, 0);
        }
    }

    /**
     * 把一次调用记录写入节点实体（不落库）。
     *
     * @param node   目标节点，为 null 时直接忽略（非执行上下文中的调用不采集）
     * @param call   调用记录，为 null 时忽略
     * @param tenantId 归因租户，可为 null
     * @param userId   归因用户，可为 null
     * @param agentId  归因智能体，可为 null
     */
    public void applyTo(ExecutionNodeEntity node, TraceCall call,
                        String tenantId, String userId, String agentId) {
        if (node == null || call == null) {
            return;
        }
        node.setTraceType(call.type());
        node.setTraceTarget(truncate(call.target(), 120));
        node.setPromptTokens(Math.max(0, call.promptTokens()));
        node.setCompletionTokens(Math.max(0, call.completionTokens()));
        if (tenantId != null) {
            node.setTraceTenantId(tenantId);
        }
        if (userId != null) {
            node.setTraceUserId(userId);
        }
        if (agentId != null) {
            node.setTraceAgentId(agentId);
        }
        node.setTraceMetaJson(toMetaJson(call));
        // T-M10-06：外部 APM 上报是旁路能力，未配置端点时 export 内部直接返回
        try {
            otelExporter.export(node);
        } catch (RuntimeException e) {
            log.debug("OTel 导出失败，已忽略：{}", e.getMessage());
        }
    }

    /** 当前是否真的向上游 APM 上报，供执行详情页如实展示观测状态 */
    public boolean exporting() {
        return otelExporter != null && otelExporter.exporting();
    }

    /**
     * 组装 traceMeta JSON。
     *
     * <p>结构化可聚合的信息（类型、目标、token）已落在独立列上，
     * 这里只放展示用内容：输入输出摘要、失败原因、traceId。
     * 序列化失败不抛异常 —— trace 是旁路观测，不能因其失败影响主执行链路。</p>
     */
    public String toMetaJson(TraceCall call) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("type", call.type());
        meta.put("target", call.target());
        if (call.traceId() != null && !call.traceId().isBlank()) {
            meta.put("traceId", call.traceId());
        }
        if (call.latencyMs() > 0) {
            meta.put("latencyMs", call.latencyMs());
        }
        String input = summarize(call.input(), INPUT_SUMMARY_LIMIT);
        if (input != null) {
            meta.put("input", input);
        }
        String output = summarize(call.output(), OUTPUT_SUMMARY_LIMIT);
        if (output != null) {
            meta.put("output", output);
        }
        if (call.error() != null && !call.error().isBlank()) {
            meta.put("error", truncate(call.error(), 500));
        }
        try {
            return objectMapper.writeValueAsString(meta);
        } catch (Exception e) {
            log.warn("traceMeta 序列化失败，type={} target={}，原因：{}",
                    call.type(), call.target(), e.getMessage());
            return null;
        }
    }

    /** 把入参出参转成字符串摘要，超出上限截断 */
    private String summarize(Object value, int limit) {
        if (value == null) {
            return null;
        }
        String text;
        try {
            text = value instanceof CharSequence seq ? seq.toString()
                    : objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            // 入参里有无法序列化的内容时退化为字符串描述，保证 trace 一定能写出
            log.debug("trace 入参序列化失败，退化为字符串：{}", e.getMessage());
            text = String.valueOf(value);
        }
        if (text == null || text.isBlank()) {
            return null;
        }
        return truncate(text, limit);
    }

    private String truncate(String text, int limit) {
        if (text == null) {
            return null;
        }
        return text.length() <= limit ? text : text.substring(0, limit) + "…(已截断)";
    }
}

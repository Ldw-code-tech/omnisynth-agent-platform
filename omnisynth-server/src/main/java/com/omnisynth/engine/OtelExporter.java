package com.omnisynth.engine;

import com.omnisynth.config.OmniProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * OTel 导出的字段映射（T-M10-06，P2）。
 *
 * <p>本期不引入 OTel SDK（避免为一个可选能力引入一整套采集链路依赖），
 * 只把节点 trace 映射为符合
 * <a href="https://opentelemetry.io/docs/specs/semconv/gen-ai/">GenAI 语义约定</a>
 * 的结构化字段：字段名与类型严格对齐规范，接入 collector 时可直接消费。</p>
 *
 * <p>开关 {@code omnisynth.observe.otel-enabled} 默认关闭：未接入 collector 时
 * 不产生任何额外开销，仅在真正需要导出时打开。</p>
 */
@Component
public class OtelExporter {

    private static final Logger log = LoggerFactory.getLogger(OtelExporter.class);

    /** 语义约定中的 span 名称前缀 */
    public static final String SPAN_PREFIX = "gen_ai.";
    /** operation.name 取值：对话补全 */
    public static final String OP_CHAT = "chat";
    /** operation.name 取值：工具执行 */
    public static final String OP_EXECUTE_TOOL = "execute_tool";

    private final boolean enabled;

    public OtelExporter(OmniProperties properties) {
        this.enabled = properties.getObserve().isOtelEnabled();
    }
    public boolean enabled() {
        return enabled;
    }

    /**
     * 把一条节点 trace 映射为 OTel 属性集合。
     *
     * <p>字段口径：</p>
     * <ul>
     *   <li>{@code gen_ai.operation.name}：模型调用为 chat，工具调用为 execute_tool；</li>
     *   <li>{@code gen_ai.request.model} / {@code gen_ai.usage.input_tokens} /
     *       {@code gen_ai.usage.output_tokens}：仅在模型调用时写入；</li>
     *   <li>{@code gen_ai.tool.name}：仅在工具调用时写入。</li>
     * </ul>
     *
     * @return 关闭开关或非可导出类型时返回空 Map（调用方按「无属性」处理）
     */
    public Map<String, Object> attributes(ExecutionNodeEntity node) {
        if (!enabled || node == null || node.getTraceType() == null) {
            return Map.of();
        }
        Map<String, Object> attrs = new LinkedHashMap<>();
        attrs.put("gen_ai.system", "omnisynth");
        attrs.put("gen_ai.operation.name",
                TraceCollector.TYPE_TOOL.equals(node.getTraceType()) ? OP_EXECUTE_TOOL : OP_CHAT);
        if (TraceCollector.TYPE_MODEL.equals(node.getTraceType())) {
            attrs.put("gen_ai.request.model", node.getTraceTarget());
            attrs.put("gen_ai.usage.input_tokens", node.getPromptTokens());
            attrs.put("gen_ai.usage.output_tokens", node.getCompletionTokens());
        }
        if (TraceCollector.TYPE_TOOL.equals(node.getTraceType())) {
            attrs.put("gen_ai.tool.name", node.getTraceTarget());
        }
        attrs.put("omnisynth.execution.id", node.getExecutionId());
        attrs.put("omnisynth.node.id", node.getNodeId());
        if (node.getTraceUserId() != null) {
            attrs.put("enduser.id", node.getTraceUserId());
        }
        if (node.getTraceTenantId() != null) {
            attrs.put("omnisynth.tenant.id", node.getTraceTenantId());
        }
        return attrs;
    }

    /**
     * 导出一条 span；未开启或未接入 collector 时只 debug 记一笔，不发起网络调用。
     */
    public void export(ExecutionNodeEntity node) {
        if (!enabled) {
            return;
        }
        Map<String, Object> attrs = attributes(node);
        if (attrs.isEmpty()) {
            return;
        }
        log.debug("otel-span name={}{} attributes={}", SPAN_PREFIX, attrs.get("gen_ai.operation.name"), attrs);
    }
}

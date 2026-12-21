package com.omnisynth.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Step 级 trace 采集回归（T-M10-02）。
 *
 * <p>覆盖三类行为：模型调用写 token、工具调用写耗时与失败原因、
 * 超长输入输出被截断且不抛异常（旁路观测不能打断主链路）。</p>
 */
class TraceCollectorTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final TraceCollector collector = new TraceCollector(objectMapper, exporter());

    /** 未开启 OTel（默认态），用于验证采集在无 APM 时照常工作 */
    private static OtelExporter exporter() {
        com.omnisynth.config.OmniProperties properties = new com.omnisynth.config.OmniProperties();
        properties.getObserve().setOtelEnabled(false);
        return OtelExporter.detached(properties, "", "omnisynth-server", 1000, 16);
    }

    private ExecutionNodeEntity node() {
        ExecutionNodeEntity node = new ExecutionNodeEntity();
        node.setExecutionId("exec-1");
        node.setNodeId("s1");
        return node;
    }

    /**
     * 回归：M10 之前执行的历史节点 tokens 列为 NULL。
     * 实体字段必须是包装类型且允许为空，否则 Hibernate 用基本类型读 NULL 会抛异常，
     * 导致任务列表接口整体 500（线上已发生过）。
     */
    @Test
    void legacyNodeWithoutTokensIsReadable() {
        ExecutionNodeEntity node = node();
        node.setPromptTokens(null);
        node.setCompletionTokens(null);

        assertNull(node.getPromptTokens());
        assertNull(node.getCompletionTokens());
        // 展示侧按 0 降级，不抛 NPE
        long prompt = node.getPromptTokens() != null ? node.getPromptTokens() : 0L;
        long completion = node.getCompletionTokens() != null ? node.getCompletionTokens() : 0L;
        assertEquals(0L, prompt);
        assertEquals(0L, completion);
    }

    @Test
    void modelCallWritesTokensAndAttribution() {
        ExecutionNodeEntity node = node();
        TraceCollector.TraceCall call = TraceCollector.TraceCall.model(
                "gpt-4o-mini", 120, 45, "提示词", "模型输出", null, "trace-1");

        collector.applyTo(node, call, "t-1", "u-1", "agent-1");

        assertEquals(TraceCollector.TYPE_MODEL, node.getTraceType());
        assertEquals("gpt-4o-mini", node.getTraceTarget());
        assertEquals(120L, node.getPromptTokens());
        assertEquals(45L, node.getCompletionTokens());
        assertEquals("t-1", node.getTraceTenantId());
        assertEquals("u-1", node.getTraceUserId());
        assertEquals("agent-1", node.getTraceAgentId());
        assertTrue(node.getTraceMetaJson().contains("trace-1"));
    }

    @Test
    void toolCallKeepsLatencyAndError() throws Exception {
        ExecutionNodeEntity node = node();
        TraceCollector.TraceCall call = TraceCollector.TraceCall.tool(
                "crm.queryCustomer", "110", null, "上游超时", "trace-2", 1530);

        collector.applyTo(node, call, null, null, null);

        JsonNode meta = objectMapper.readTree(node.getTraceMetaJson());
        assertEquals(TraceCollector.TYPE_TOOL, meta.get("type").asText());
        assertEquals(1530, meta.get("latencyMs").asLong());
        assertEquals("上游超时", meta.get("error").asText());
        assertEquals("trace-2", meta.get("traceId").asText());
        assertEquals(0L, node.getPromptTokens());
    }

    @Test
    void longIoIsTruncatedNotDropped() {
        ExecutionNodeEntity node = node();
        String big = "x".repeat(5000);
        collector.applyTo(node, TraceCollector.TraceCall.knowledge("kb-1", big, big, null, null),
                "t-1", "u-1", null);

        String meta = node.getTraceMetaJson();
        assertTrue(meta.length() < big.length() * 2, "超长输入输出必须被截断");
        assertTrue(meta.contains("已截断"));
    }

    @Test
    void nullArgumentsAreIgnored() {
        ExecutionNodeEntity node = node();
        collector.applyTo(null, TraceCollector.TraceCall.model("m", 1, 1, null, null, null, null),
                "t-1", "u-1", null);
        collector.applyTo(node, null, "t-1", "u-1", null);

        assertNull(node.getTraceType());
    }

    @Test
    void serializeFailureDoesNotThrow() {
        // 触发序列化失败：入参含有无法序列化成 JSON 的值（NaN 用对象包装后由 Jackson 抛错）
        Object bad = new Object() {
            @SuppressWarnings("unused")
            public Object getBroken() {
                throw new IllegalStateException("boom");
            }
        };
        String meta = collector.toMetaJson(TraceCollector.TraceCall.tool(
                "tool-x", bad, null, null, null, 0));
        // 关键是不抛异常：trace 属于旁路观测，序列化失败也不能影响主链路
        if (meta != null) {
            assertTrue(meta.startsWith("{"));
        }
    }
}

package com.omnisynth.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.config.OmniProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * OTel 真实上报回归（T-M10-06）。
 *
 * <p>三类覆盖：</p>
 * <ul>
 *   <li>协议正确性：int64 用字符串、时间戳为纳秒、属性带类型包装；</li>
 *   <li>降级口径：未开开关或未配端点时绝不发网络请求，状态如实标注原因；</li>
 *   <li>真实发送：起一个本地 HTTP 服务充当 collector，校验路径与报文能落地。</li>
 * </ul>
 */
class OtelExporterTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private OmniProperties properties(boolean enabled) {
        OmniProperties properties = new OmniProperties();
        properties.getObserve().setOtelEnabled(enabled);
        return properties;
    }

    private ExecutionNodeEntity node() {
        ExecutionNodeEntity node = new ExecutionNodeEntity();
        node.setId("ab12cd34ef567890");
        node.setExecutionId("exec-9");
        node.setNodeId("s1");
        node.setTraceType(TraceCollector.TYPE_MODEL);
        node.setTraceTarget("gpt-4o-mini");
        node.setPromptTokens(120L);
        node.setCompletionTokens(45L);
        node.setTraceTenantId("t-1");
        node.setTraceUserId("u-1");
        node.setStartedAt(LocalDateTime.now().minusSeconds(2));
        node.setFinishedAt(LocalDateTime.now());
        return node;
    }

    @Test
    void encoderEmitsProtocolCompliantPayload() throws Exception {
        Map<String, Object> attrs = new LinkedHashMap<>();
        attrs.put("gen_ai.operation.name", "chat");
        attrs.put("gen_ai.usage.input_tokens", 120L);

        String payload = OtelSpanEncoder.encode("omnisynth-server", "gen_ai.chat", attrs,
                LocalDateTime.now().minusSeconds(1), LocalDateTime.now(), "ab12cd34ef567890");

        JsonNode span = objectMapper.readTree(payload)
                .path("resourceSpans").get(0)
                .path("scopeSpans").get(0)
                .path("spans").get(0);
        assertEquals("gen_ai.chat", span.path("name").asText());
        assertTrue(span.path("traceId").asText().length() == 32, "traceId 必须是 32 位十六进制");
        assertEquals("ab12cd34ef567890", span.path("spanId").asText());
        // int64 必须序列化为字符串，否则 collector 解析失败
        assertTrue(span.path("startTimeUnixNano").isTextual());
        assertTrue(span.path("endTimeUnixNano").isTextual());
        assertTrue(Long.parseLong(span.path("endTimeUnixNano").asText()) > 1_000_000_000_000_000_000L);
        JsonNode tokenAttr = span.path("attributes").get(1);
        assertEquals("gen_ai.usage.input_tokens", tokenAttr.path("key").asText());
        assertEquals("120", tokenAttr.path("value").path("intValue").asText());
        assertEquals("omnisynth-server", objectMapper.readTree(payload)
                .path("resourceSpans").get(0).path("resource").path("attributes").get(0)
                .path("value").path("stringValue").asText());
    }

    @Test
    void disabledExporterDoesNotSendAndReportsReason() {
        OtelExporter exporter = OtelExporter.detached(properties(false), "http://127.0.0.1:4318", "svc", 500, 16);

        exporter.export(node());

        Map<String, Object> status = exporter.status();
        assertEquals(false, status.get("exporting"));
        assertEquals(0, ((Number) status.get("exported")).intValue());
        assertTrue(String.valueOf(status.get("reason")).contains("未开启"));
        assertTrue(exporter.attributes(node()).isEmpty(), "关闭时不产出任何属性");
    }

    @Test
    void enabledWithoutEndpointDegradesHonestly() {
        OtelExporter exporter = OtelExporter.detached(properties(true), "  ", "svc", 500, 16);

        assertFalse(exporter.exporting());
        assertTrue(String.valueOf(exporter.status().get("reason")).contains("未配置采集端点"));
        exporter.export(node());
        assertEquals(0, ((Number) exporter.status().get("queued")).intValue());
    }

    @Test
    void endpointRootIsNormalizedToTracesPath() {
        OtelExporter root = OtelExporter.detached(properties(true), "http://collector:4318", "svc", 500, 16);
        OtelExporter full = OtelExporter.detached(properties(true), "http://collector:4318/v1/traces", "svc", 500, 16);
        // 注意：detached 不启动后台线程，此处只校验端点拼接结果
        assertTrue(String.valueOf(root.status().get("endpoint")).endsWith("/v1/traces"));
        assertEquals("http://collector:4318/v1/traces", full.status().get("endpoint"));
    }

    @Test
    void attributesFollowGenAiConventions() {
        OtelExporter exporter = OtelExporter.detached(properties(true), "http://127.0.0.1:1", "svc", 500, 16);

        Map<String, Object> model = exporter.attributes(node());
        assertEquals("chat", model.get("gen_ai.operation.name"));
        assertEquals("gpt-4o-mini", model.get("gen_ai.request.model"));
        assertEquals(120L, model.get("gen_ai.usage.input_tokens"));
        assertEquals(45L, model.get("gen_ai.usage.output_tokens"));
        assertEquals("u-1", model.get("enduser.id"));

        ExecutionNodeEntity tool = node();
        tool.setTraceType(TraceCollector.TYPE_TOOL);
        tool.setTraceTarget("crm.queryCustomer");
        Map<String, Object> toolAttrs = exporter.attributes(tool);
        assertEquals("execute_tool", toolAttrs.get("gen_ai.operation.name"));
        assertEquals("crm.queryCustomer", toolAttrs.get("gen_ai.tool.name"));
        assertFalse(toolAttrs.containsKey("gen_ai.request.model"), "工具调用不应带模型属性");
    }

    @Test
    void sendsToCollectorOverHttp() throws Exception {
        CopyOnWriteArrayList<String> received = new CopyOnWriteArrayList<>();
        CopyOnWriteArrayList<String> paths = new CopyOnWriteArrayList<>();
        CountDownLatch latch = new CountDownLatch(1);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/traces", exchange -> {
            paths.add(exchange.getRequestURI().getPath());
            received.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] empty = "{}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, empty.length);
            exchange.getResponseBody().write(empty);
            exchange.close();
            latch.countDown();
        });
        server.start();
        String endpoint = "http://127.0.0.1:" + server.getAddress().getPort();

        OtelExporter exporter = new OtelExporter(properties(true), endpoint, "omnisynth-server", 2000, 32);
        try {
            assertTrue(exporter.exporting());
            exporter.export(node());
            assertTrue(latch.await(5, TimeUnit.SECONDS), "应真实发出 OTLP 请求");
            assertEquals("/v1/traces", paths.get(0));
            assertTrue(received.get(0).contains("gen_ai.request.model"));
            long deadline = System.currentTimeMillis() + 3000;
            while (!((Number) exporter.status().get("exported")).equals(1)
                    && System.currentTimeMillis() < deadline) {
                Thread.sleep(20);
            }
            assertEquals(1, ((Number) exporter.status().get("exported")).intValue());
            assertEquals(0, ((Number) exporter.status().get("failed")).intValue());
        } finally {
            exporter.shutdown();
        }
    }

    @Test
    void unreachableCollectorOnlyCountsFailure() throws Exception {
        // 端口 1 必然连接失败：上报失败只能计数，不能抛给业务线程
        OtelExporter exporter = new OtelExporter(properties(true), "http://127.0.0.1:1", "svc", 300, 16);
        try {
            exporter.export(node());
            long deadline = System.currentTimeMillis() + 5000;
            while (((Number) exporter.status().get("failed")).intValue() == 0
                    && System.currentTimeMillis() < deadline) {
                Thread.sleep(50);
            }
            assertEquals(1, ((Number) exporter.status().get("failed")).intValue());
            assertNotNull(exporter.status().get("endpoint"));
        } finally {
            exporter.shutdown();
        }
    }

    @Test
    void queueDropsInsteadOfBlockingWhenFull() {
        // 端点不可达且队列极小：调用方必须立即返回，由 dropped 计数体现丢弃
        OtelExporter exporter = new OtelExporter(properties(true), "http://127.0.0.1:1", "svc", 200, 16);
        try {
            long before = System.currentTimeMillis();
            for (int i = 0; i < 200; i++) {
                exporter.export(node());
            }
            long cost = System.currentTimeMillis() - before;
            assertTrue(cost < 2000, "上报不得阻塞业务线程，实际耗时 " + cost + "ms");
            assertTrue(((Number) exporter.status().get("queued")).intValue() <= 16);
        } finally {
            exporter.shutdown();
        }
    }
}

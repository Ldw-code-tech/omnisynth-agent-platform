package com.omnisynth.tuning;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.omnisynth.config.OmniProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 训练平台客户端单测（T-M13-04）。
 *
 * <p>用 JDK 自带 HttpServer 起真实回环端点，验证提交契约、状态归一化与失败降级，
 * 不引入额外的 mock HTTP 依赖。</p>
 */
class FinetunePlatformClientTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private HttpServer server;
    private String baseUrl;
    private OmniProperties properties;

    /** 记录最后一次请求体，供断言提交契约 */
    private final Map<String, String> captured = new ConcurrentHashMap<>();

    private void startServer(int submitStatus, String submitBody, int statusStatus, String statusBody) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/finetune/jobs", exchange -> {
            captured.put("submitPath", exchange.getRequestURI().getPath());
            captured.put("submitAuth", String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            captured.put("submitBody", new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] payload = submitBody.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(submitStatus, payload.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        });
        server.createContext("/v1/finetune/jobs/", exchange -> {
            captured.put("statusPath", exchange.getRequestURI().getPath());
            byte[] payload = statusBody.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(statusStatus, payload.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @BeforeEach
    void setUp() {
        properties = new OmniProperties();
        // OmniProperties.Tuning 的默认值可能带占位内容，测试显式从「未配置」起步
        properties.getTuning().setProvider("");
        properties.getTuning().setEndpoint("");
        properties.getTuning().setApiKey("");
        properties.getTuning().setTimeoutMs(2000);
        properties.getTuning().setSubmitPath("/v1/finetune/jobs");
        properties.getTuning().setStatusPath("/v1/finetune/jobs/{jobId}");
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
        captured.clear();
    }

    private FinetunePlatformClient client() {
        return new FinetunePlatformClient(properties, objectMapper);
    }

    @Test
    void configuredRequiresProviderEndpointAndApiKey() throws Exception {
        // 需要一个真实 HTTP 地址作为 endpoint 占位，故先起回环服务
        startServer(200, "{}", 200, "{}");
        // 先把三要素清空，避免受占位默认值影响
        properties.getTuning().setProvider("");
        properties.getTuning().setEndpoint("");
        properties.getTuning().setApiKey("");

        assertFalse(client().configured());
        assertTrue(client().missingReason().contains("endpoint"));

        properties.getTuning().setEndpoint(baseUrl);
        assertFalse(client().configured());
        assertTrue(client().missingReason().contains("api-key"));

        properties.getTuning().setApiKey("sk-test");
        assertFalse(client().configured());
        assertTrue(client().missingReason().contains("provider"));

        properties.getTuning().setProvider("lingjun");
        assertTrue(client().configured());
    }

    @Test
    void submitSendsMinimalContractAndParsesJobId() throws Exception {
        startServer(200, "{\"jobId\":\"plat-9527\"}", 200, "{}");
        properties.getTuning().setProvider("lingjun");
        properties.getTuning().setEndpoint(baseUrl);
        properties.getTuning().setApiKey("sk-test");

        FinetunePlatformClient.SubmitResult result = client().submit(
                "纠错 SFT", "qwen2.5-7b", 120, "{\"epoch\":3}");

        assertTrue(result.ok());
        assertEquals("plat-9527", result.providerJobId());
        assertNull(result.error());
        assertEquals("/v1/finetune/jobs", captured.get("submitPath"));
        assertEquals("Bearer sk-test", captured.get("submitAuth"));
        JsonNode body = objectMapper.readTree(captured.get("submitBody"));
        assertEquals("纠错 SFT", body.path("name").asText());
        assertEquals("qwen2.5-7b", body.path("model").asText());
        assertEquals("sft", body.path("task").asText());
        assertEquals(120, body.path("samples").asInt());
        assertEquals(3, body.path("params").path("epoch").asInt());
    }

    @Test
    void submitFallsBackToOtherJobIdKeys() throws Exception {
        startServer(200, "{\"data\":{\"id\":\"x\"},\"taskId\":\"plat-88\"}", 200, "{}");
        properties.getTuning().setProvider("lingjun");
        properties.getTuning().setEndpoint(baseUrl);
        properties.getTuning().setApiKey("sk-test");

        assertEquals("plat-88", client().submit("j", "m", 1, null).providerJobId());
    }

    @Test
    void submitReportsHttpErrorWithoutFakeJobId() throws Exception {
        startServer(502, "gateway down", 200, "{}");
        properties.getTuning().setProvider("lingjun");
        properties.getTuning().setEndpoint(baseUrl);
        properties.getTuning().setApiKey("sk-test");

        FinetunePlatformClient.SubmitResult result = client().submit("j", "m", 1, null);

        assertFalse(result.ok());
        assertNull(result.providerJobId());
        assertTrue(result.error().contains("502"));
    }

    @Test
    void submitReportsMissingJobIdInResponse() throws Exception {
        startServer(200, "{\"ok\":true}", 200, "{}");
        properties.getTuning().setProvider("lingjun");
        properties.getTuning().setEndpoint(baseUrl);
        properties.getTuning().setApiKey("sk-test");

        FinetunePlatformClient.SubmitResult result = client().submit("j", "m", 1, null);

        assertFalse(result.ok());
        assertTrue(result.error().contains("未返回任务号"));
    }

    @Test
    void submitWithoutConfigurationNeverCallsEndpoint() {
        FinetunePlatformClient.SubmitResult result = client().submit("j", "m", 1, null);

        assertFalse(result.ok());
        assertTrue(result.error().contains("endpoint"));
        assertTrue(captured.isEmpty());
    }

    @Test
    void submitHandlesUnreachableEndpoint() {
        properties.getTuning().setProvider("lingjun");
        // 指向一个几乎不可能有服务的端口
        properties.getTuning().setEndpoint("http://127.0.0.1:1");
        properties.getTuning().setApiKey("sk-test");

        FinetunePlatformClient.SubmitResult result = client().submit("j", "m", 1, null);

        assertFalse(result.ok());
        assertNotNull(result.error());
        assertTrue(result.error().startsWith("提交训练任务失败"));
    }

    @Test
    void queryStageReplacesJobIdPlaceholder() throws Exception {
        startServer(200, "{}", 200, "{\"status\":\"succeeded\"}");
        properties.getTuning().setProvider("lingjun");
        properties.getTuning().setEndpoint(baseUrl);
        properties.getTuning().setApiKey("sk-test");

        assertEquals("已完成", client().queryStage("plat-1"));
        assertEquals("/v1/finetune/jobs/plat-1", captured.get("statusPath"));
    }

    @Test
    void queryStageReturnsNullOnHttpError() throws Exception {
        startServer(200, "{}", 500, "boom");
        properties.getTuning().setProvider("lingjun");
        properties.getTuning().setEndpoint(baseUrl);
        properties.getTuning().setApiKey("sk-test");

        assertNull(client().queryStage("plat-1"));
    }

    @Test
    void normalizeStageMapsCommonPlatformWords() {
        assertEquals("已完成", FinetunePlatformClient.normalizeStage("SUCCEEDED"));
        assertEquals("已完成", FinetunePlatformClient.normalizeStage("completed"));
        assertEquals("失败", FinetunePlatformClient.normalizeStage("cancelled"));
        assertEquals("训练中", FinetunePlatformClient.normalizeStage("running"));
        assertEquals("训练中", FinetunePlatformClient.normalizeStage("pending"));
        // 未识别的词不能误判为成功
        assertEquals("训练中", FinetunePlatformClient.normalizeStage("weird-state"));
        assertNull(FinetunePlatformClient.normalizeStage(null));
    }
}

package com.omnisynth.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.BizException;
import com.omnisynth.common.TenantQuotaService;
import com.omnisynth.common.TenantScope;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.governance.GovernanceService;
import com.omnisynth.secret.SecretProviderRouter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MCP 传输层单测（T-M16-12 / T-M16-13）。
 *
 * <p>stdio 用临时脚本充当本机 MCP 服务端，验证：闸门开关、命令白名单、JSON-RPC 往返、
 * 超时与输出上限。SSE 只覆盖「未开启真实调用时回落 mock」这类不依赖网络的分支。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class McpGatewayServiceTransportTest {

    @Mock
    private McpServiceRepository serviceRepository;
    @Mock
    private McpToolRepository toolRepository;
    @Mock
    private AuditService auditService;
    @Mock
    private SecretProviderRouter secretProviderRouter;
    @Mock
    private McpSchemaValidator schemaValidator;
    @Mock
    private com.omnisynth.wecom.WeComClient weComClient;
    @Mock
    private TenantScope tenantScope;
    @Mock
    private GovernanceService governanceService;
    @Mock
    private TenantQuotaService tenantQuotaService;
    @Mock
    private ToolParamValidator toolParamValidator;

    private OmniProperties properties;
    private ObjectMapper objectMapper;
    private McpGatewayService gateway;

    @BeforeEach
    void setUp() {
        properties = new OmniProperties();
        properties.getMcp().setAllowRealCalls(true);
        objectMapper = new ObjectMapper();
        gateway = new McpGatewayService(serviceRepository, toolRepository, auditService, properties,
                objectMapper, secretProviderRouter, schemaValidator, weComClient, tenantScope,
                governanceService, tenantQuotaService, toolParamValidator);
    }

    private McpServiceEntity stdioService(String endpoint) {
        McpServiceEntity entity = new McpServiceEntity();
        entity.setId("mcp-1");
        entity.setName("本地脚本");
        entity.setCode("local-script");
        entity.setTransport("stdio");
        entity.setAuth("API Key");
        entity.setEndpoint(endpoint);
        entity.setSecretRef("env:OMNI_MCP_LOCAL");
        return entity;
    }

    private BizException assertBizFailure(org.junit.jupiter.api.function.Executable executable) {
        Exception raw = assertThrows(Exception.class, executable);
        Throwable cause = raw instanceof java.lang.reflect.InvocationTargetException ? raw.getCause() : raw;
        assertTrue(cause instanceof BizException, "预期 BizException，实际：" + cause);
        return (BizException) cause;
    }

    private Method stdioMethod() throws Exception {
        Method method = McpGatewayService.class.getDeclaredMethod("realStdioCall", McpServiceEntity.class,
                String.class, Map.class, String.class);
        method.setAccessible(true);
        return method;
    }

    /** Windows 下写一个 .cmd，Unix 下写一个 sh，脚本把 stdin 的 id 原样回显 */
    private Path writeEchoScript(Path dir, String extra) throws Exception {
        boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
        if (windows) {
            Path script = dir.resolve("echo-server.cmd");
            Files.writeString(script, """
                    @echo off
                    setlocal enabledelayedexpansion
                    set /p LINE=
                    echo %s
                    echo !LINE!
                    """.formatted(extra));
            return script;
        }
        Path script = dir.resolve("echo-server.sh");
        Files.writeString(script, """
                #!/bin/sh
                read LINE
                %s
                echo "$LINE"
                """.formatted(extra));
        script.toFile().setExecutable(true);
        return script;
    }

    @Test
    void stdioDisabledByDefault() throws Exception {
        Method method = stdioMethod();
        BizException e = assertBizFailure(() -> method.invoke(gateway,
                stdioService("stdio:///bin/echo"), "invoke", Map.of(), "trace-1"));

        assertEquals(501, e.getCode());
        assertTrue(e.getMessage().contains("allow-stdio"));
    }

    @Test
    void stdioRequiresAllowList(@TempDir Path dir) throws Exception {
        properties.getMcp().setAllowStdio(true);
        Path script = writeEchoScript(dir, "");
        Method method = stdioMethod();

        BizException e = assertBizFailure(() -> method.invoke(gateway,
                stdioService("stdio://" + script), "invoke", Map.of(), "trace-1"));

        assertEquals(403, e.getCode());
        assertTrue(e.getMessage().contains("白名单为空"));
    }

    @Test
    void stdioRejectsCommandOutsideAllowList(@TempDir Path dir) throws Exception {
        properties.getMcp().setAllowStdio(true);
        Path script = writeEchoScript(dir, "");
        properties.getMcp().setStdioAllowCommands("/opt/other/server");
        Method method = stdioMethod();

        BizException e = assertBizFailure(() -> method.invoke(gateway,
                stdioService("stdio://" + script), "invoke", Map.of(), "trace-1"));

        assertEquals(403, e.getCode());
        assertTrue(e.getMessage().contains("不在白名单"));
    }

    @Test
    void stdioRejectsMalformedEndpoint() throws Exception {
        properties.getMcp().setAllowStdio(true);
        properties.getMcp().setStdioAllowCommands("anything");
        Method method = stdioMethod();

        BizException e = assertBizFailure(() -> method.invoke(gateway,
                stdioService("http://example.com/mcp"), "invoke", Map.of(), "trace-1"));

        assertEquals(400, e.getCode());
        assertTrue(e.getMessage().contains("stdio://"));
    }

    @Test
    void stdioCallReturnsJsonRpcResult(@TempDir Path dir) throws Exception {
        properties.getMcp().setAllowStdio(true);
        Path script = writeEchoScript(dir, "");
        properties.getMcp().setStdioAllowCommands(script.toString());
        // 脚本把 stdin 的信封原样打回：id 必须匹配，因此能走通「发请求→读响应」
        McpServiceEntity service = stdioService("stdio://" + script + "?arg=--stdio");

        Object result = stdioMethod().invoke(gateway, service, "invoke", Map.of("city", "北京"), "trace-echo");

        assertTrue(result instanceof Map);
        @SuppressWarnings("unchecked")
        Map<String, Object> envelope = (Map<String, Object>) result;
        // 脚本回显的是原始请求信封（含 method/params），传输层能正确识别并解包
        assertEquals("2.0", envelope.get("jsonrpc"));
        assertEquals("trace-echo", envelope.get("id"));
        assertEquals("tools/call", envelope.get("method"));
    }

    @Test
    void stdioTimeoutIsReported(@TempDir Path dir) throws Exception {
        properties.getMcp().setAllowStdio(true);
        properties.getMcp().setStdioTimeoutMs(1000);
        boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
        Path script;
        if (windows) {
            script = dir.resolve("hang.cmd");
            // ping 本机做等待，避免依赖 sleep
            Files.writeString(script, "@echo off\r\nping -n 30 127.0.0.1 > nul\r\n");
        } else {
            script = dir.resolve("hang.sh");
            Files.writeString(script, "#!/bin/sh\nsleep 30\n");
            script.toFile().setExecutable(true);
        }
        properties.getMcp().setStdioAllowCommands(script.toString());
        Method method = stdioMethod();

        BizException e = assertBizFailure(() -> method.invoke(gateway,
                stdioService("stdio://" + script), "invoke", Map.of(), "trace-slow"));

        assertTrue(e.getCode() == 504 || e.getCode() == 502);
    }

    @Test
    void parseStdioEndpointSplitsProgramAndArgs() throws Exception {
        Method method = McpGatewayService.class.getDeclaredMethod("parseStdioEndpoint", String.class);
        method.setAccessible(true);

        Object command = method.invoke(gateway, "stdio:///usr/local/bin/mcp?arg=--stdio&arg=--verbose");
        Method asCommandLine = command.getClass().getDeclaredMethod("asCommandLine");
        asCommandLine.setAccessible(true);

        assertEquals(List.of("/usr/local/bin/mcp", "--stdio", "--verbose"), asCommandLine.invoke(command));
    }

    @Test
    void findJsonRpcResponseSkipsLogLines() throws Exception {
        Method method = McpGatewayService.class.getDeclaredMethod("findJsonRpcResponse", String.class, String.class);
        method.setAccessible(true);
        String output = """
                2026-01-01 INFO server started
                {"jsonrpc":"2.0","id":"other","result":{"ok":false}}
                {"jsonrpc":"2.0","id":"trace-9","result":{"ok":true}}
                """;

        Object node = method.invoke(gateway, output, "trace-9");

        assertEquals("{\"ok\":true}", ((com.fasterxml.jackson.databind.JsonNode) node).get("result").toString());
    }

    @Test
    void sseFallsBackToMockWhenRealCallsDisabled() throws Exception {
        properties.getMcp().setAllowRealCalls(false);
        Method method = McpGatewayService.class.getDeclaredMethod("realSseCall", McpServiceEntity.class,
                String.class, Map.class, String.class);
        method.setAccessible(true);
        McpServiceEntity service = stdioService("https://mcp.example.com/sse");
        service.setTransport("SSE");
        service.setCode("weather");

        Object result = method.invoke(gateway, service, "getWeather", Map.of("city", "上海"), "trace-sse");

        assertTrue(result instanceof Map);
        @SuppressWarnings("unchecked")
        Map<String, Object> payload = (Map<String, Object>) result;
        assertEquals("mock", payload.get("mode"));
        assertEquals("trace-sse", payload.get("id"));
    }
}

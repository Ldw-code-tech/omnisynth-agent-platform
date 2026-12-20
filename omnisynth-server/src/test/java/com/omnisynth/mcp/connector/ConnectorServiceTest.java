package com.omnisynth.mcp.connector;

import com.omnisynth.approval.ApprovalService;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.BizException;
import com.omnisynth.common.TenantScope;
import com.omnisynth.mcp.McpDtos;
import com.omnisynth.mcp.McpGatewayService;
import com.omnisynth.mcp.McpToolEntity;
import com.omnisynth.mcp.McpToolRepository;
import com.omnisynth.secret.LocalSecretProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 连接器服务单元测试（M8）。
 *
 * <p>覆盖：API Key 授权与工具自动注册、OAuth2 降级与回调、启停开关、
 * 安全扫描拦截高风险上架、凭证只回传掩码。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ConnectorServiceTest {

    @Mock
    private ConnectorRepository connectorRepository;
    @Mock
    private ConnectorAuthRepository authRepository;
    @Mock
    private McpGatewayService gatewayService;
    @Mock
    private McpToolRepository toolRepository;
    @Mock
    private TenantScope tenantScope;
    @Mock
    private AuditService auditService;
    @Mock
    private ApprovalService approvalService;

    private ConnectorService service;
    private ConnectorEntity connector;

    @BeforeEach
    void setUp() {
        com.omnisynth.config.OmniProperties props = new com.omnisynth.config.OmniProperties();
        props.getAuth().setJwtSecret("connector-test-secret-2026");
        service = new ConnectorService(connectorRepository, authRepository, gatewayService, toolRepository,
                new LocalSecretProvider(new com.omnisynth.model.ApiKeyCipher(props)), tenantScope, auditService,
                approvalService, new ConnectorScanService());

        connector = new ConnectorEntity();
        connector.setId("cnc-1");
        connector.setTenantId("t-1");
        connector.setCode("wecom");
        connector.setName("企业微信");
        connector.setCategory("办公");
        connector.setAuthType("oauth2");
        connector.setToolTemplate("send_message|发送应用消息|POST\nlist_todo|查询待办|GET");
        connector.setStatus("调试中");

        when(tenantScope.currentTenantId()).thenReturn("t-1");
        when(tenantScope.canAccess(anyString())).thenReturn(true);
        when(connectorRepository.findById("cnc-1")).thenReturn(Optional.of(connector));
        when(connectorRepository.save(any(ConnectorEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(authRepository.save(any(ConnectorAuthEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(authRepository.findByTenantIdAndConnectorIdAndOwnerAndScopeType(anyString(), anyString(), anyString(), anyString()))
                .thenReturn(Optional.empty());
        when(toolRepository.findByServiceIdOrderByNameAsc(anyString())).thenReturn(new ArrayList<>());
        when(gatewayService.register(any(McpDtos.RegisterRequest.class))).thenReturn(serviceView("mcp-1"));
        when(gatewayService.detail(anyString())).thenThrow(new RuntimeException("not found"));
    }

    @Test
    void authorizeApiKeyEncryptsSecretAndRegistersTools() {
        ConnectorDtos.AuthResult result = service.authorizeApiKey("cnc-1",
                new ConnectorDtos.ApiKeyRequest("sk-abcdef123456", "企业微信 · 研发部", null, null));

        assertEquals(ConnectorAuthEntity.STATUS_OK, result.status());
        assertEquals(2, result.registeredTools());
        assertTrue(result.tools().contains("send_message"));
        // 明文只在入参中出现一次，返回值只能是掩码
        assertEquals("••••3456", result.mask());
        assertFalse(result.mask().contains("sk-abcdef"));

        ArgumentCaptor<ConnectorAuthEntity> captor = ArgumentCaptor.forClass(ConnectorAuthEntity.class);
        verify(authRepository, org.mockito.Mockito.atLeastOnce()).save(captor.capture());
        ConnectorAuthEntity saved = captor.getValue();
        assertNotNull(saved.getSecretRef());
        assertTrue(saved.getSecretRef().startsWith("aes:"));
        assertFalse(saved.getSecretRef().contains("sk-abcdef123456"));
        assertEquals("mcp-1", connector.getServiceId());
    }

    @Test
    void authorizeApiKeyRejectsTooShortKey() {
        BizException e = assertThrows(BizException.class, () -> service.authorizeApiKey("cnc-1",
                new ConnectorDtos.ApiKeyRequest("short", null, null, null)));
        assertEquals(400, e.getCode());
    }

    @Test
    void authorizeDegradesToApiKeyWhenIdpMissing() {
        ConnectorDtos.AuthorizeResult result = service.authorize("cnc-1",
                new ConnectorDtos.AuthorizeRequest("user", null, "https://portal/cb"));

        assertTrue(result.degraded());
        assertEquals("apikey", result.mode());
        assertEquals("", result.authorizeUrl());
        assertTrue(result.message().contains("降级"));
    }

    @Test
    void authorizeBuildsOauthUrlWithState() {
        connector.setAuthorizeUrl("https://open.weixin.qq.com/connect/oauth2/authorize");
        connector.setDefaultScopes("snsapi_base");

        ConnectorDtos.AuthorizeResult result = service.authorize("cnc-1",
                new ConnectorDtos.AuthorizeRequest("user", null, null));

        assertFalse(result.degraded());
        assertEquals("oauth2", result.mode());
        assertTrue(result.authorizeUrl().contains("response_type=code"));
        assertTrue(result.authorizeUrl().contains("state=" + result.state()));
    }

    @Test
    void callbackRejectsUnknownState() {
        when(authRepository.findByOauthState("bad")).thenReturn(Optional.empty());
        BizException e = assertThrows(BizException.class,
                () -> service.callback(new ConnectorDtos.CallbackRequest("bad", "code", null, null)));
        assertEquals(400, e.getCode());
    }

    @Test
    void callbackWithoutTokenUrlDoesNotStoreFakeToken() {
        ConnectorAuthEntity auth = new ConnectorAuthEntity();
        auth.setId("cna-1");
        auth.setTenantId("t-1");
        auth.setConnectorId("cnc-1");
        auth.setOwner("liudong");
        auth.setOauthState("st-1");
        auth.setStatus(ConnectorAuthEntity.STATUS_PENDING);
        when(authRepository.findByOauthState("st-1")).thenReturn(Optional.of(auth));

        ConnectorDtos.AuthResult result = service.callback(
                new ConnectorDtos.CallbackRequest("st-1", "code-1", null, null));

        assertEquals(ConnectorAuthEntity.STATUS_OK, result.status());
        assertNull(auth.getTokenRef());
        assertEquals(2, result.registeredTools());
    }

    @Test
    void toggleRequiresAuthorization() {
        BizException e = assertThrows(BizException.class, () -> service.toggle("cnc-1",
                new ConnectorDtos.ToggleRequest(false, "user", null)));
        assertEquals(404, e.getCode());
    }

    @Test
    void toggleDisablesRegisteredTools() {
        ConnectorAuthEntity auth = new ConnectorAuthEntity();
        auth.setId("cna-1");
        auth.setStatus(ConnectorAuthEntity.STATUS_OK);
        auth.setEnabled(true);
        when(authRepository.findByTenantIdAndConnectorIdAndOwnerAndScopeType(anyString(), anyString(), anyString(), eq("user")))
                .thenReturn(Optional.of(auth));
        connector.setServiceId("mcp-1");
        McpToolEntity tool = new McpToolEntity();
        tool.setName("send_message");
        tool.setEnabled(true);
        when(toolRepository.findByServiceIdOrderByNameAsc("mcp-1")).thenReturn(List.of(tool));

        service.toggle("cnc-1", new ConnectorDtos.ToggleRequest(false, "user", null));

        assertFalse(auth.isEnabled());
        assertFalse(tool.isEnabled());
    }

    @Test
    void submitBlocksHighRiskConnector() {
        connector.setAuthType("apikey");
        connector.setAuthorizeUrl("http://insecure.example.com/authorize");

        BizException e = assertThrows(BizException.class, () -> service.submit("cnc-1"));
        assertEquals(409, e.getCode());
        verify(approvalService, never()).createRequest(anyString(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void submitCreatesConnectorApprovalWhenScanPasses() {
        connector.setAuthorizeUrl("https://open.weixin.qq.com/connect/oauth2/authorize");
        connector.setTokenUrl("https://api.example.com/token");
        ConnectorDtos.ScanResult result = service.submit("cnc-1");

        assertEquals(ConnectorScanService.PASS, result.result());
        verify(approvalService).createRequest(eq("CONNECTOR"), eq("cnc-1"), eq("企业微信"), anyString(), anyString());
    }

    @Test
    void listAggregatesAuthStatusPerUser() {
        ConnectorAuthEntity auth = new ConnectorAuthEntity();
        auth.setStatus(ConnectorAuthEntity.STATUS_OK);
        auth.setEnabled(true);
        auth.setAccountLabel("企业微信 · 研发部");
        auth.setUpdatedAt(LocalDateTime.now());
        when(connectorRepository.findByTenantIdOrderByCategoryAscNameAsc("t-1")).thenReturn(List.of(connector));
        when(authRepository.findByTenantIdAndConnectorIdAndOwnerAndScopeType(anyString(), anyString(), anyString(), eq("user")))
                .thenReturn(Optional.of(auth));

        List<ConnectorDtos.ConnectorView> views = service.list(null, "企业");

        assertEquals(1, views.size());
        assertEquals(ConnectorAuthEntity.STATUS_OK, views.get(0).authStatus());
        assertNotNull(views.get(0).authorizedAt());
    }

    @Test
    void statsCountsBuiltinAndHighRisk() {
        connector.setBuiltin(true);
        connector.setScanResult("高风险");
        when(connectorRepository.findByTenantIdOrderByCategoryAscNameAsc("t-1")).thenReturn(List.of(connector));
        when(authRepository.findByTenantIdAndOwnerOrderByUpdatedAtDesc(anyString(), anyString()))
                .thenReturn(List.of());

        ConnectorDtos.StatsView stats = service.stats();

        assertEquals(1, stats.total());
        assertEquals(1, stats.builtin());
        assertEquals(1, stats.highRisk());
        assertEquals(0, stats.online());
    }

    private McpDtos.ServiceView serviceView(String id) {
        return new McpDtos.ServiceView(id, "企业微信 连接器", "wecom", "腾讯", "Streamable HTTP",
                "OAuth2", "mock://wecom", "调试中", "liudong", "", 0, 0, 0, 0, "", "", "", 0);
    }
}

package com.omnisynth.developer;

import com.omnisynth.chat.ChatDtos;
import com.omnisynth.chat.ChatService;
import com.omnisynth.chat.ChatSessionEntity;
import com.omnisynth.chat.ChatSessionRepository;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.config.OmniProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 发布渠道回归（T-M11-01 ~ T-M11-03）。
 *
 * <p>覆盖三块纯逻辑：</p>
 * <ul>
 *   <li>渠道配置：形态 / 主题色 / 域名白名单的规范化与非法取值拒绝；</li>
 *   <li>域名校验：精确匹配、子域放行、后缀伪装拒绝、无来源头拒绝；</li>
 *   <li>嵌入代码与计量：iframe / SDK 片段生成、对外地址优先级、调用量转发到应用账单。</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ChannelServiceTest {

    @Mock
    private PublishChannelRepository channelRepository;
    @Mock
    private DevAppRepository appRepository;
    @Mock
    private AppKeyRepository keyRepository;
    @Mock
    private DevUsageRepository usageRepository;
    @Mock
    private DeveloperService developerService;

    private ChannelService channelService;

    @BeforeEach
    void setUp() {
        ActorContext.set("tester");
        channelService = new ChannelService(channelRepository, appRepository, keyRepository,
                usageRepository, developerService, new OmniProperties());
    }

    @AfterEach
    void tearDown() {
        ActorContext.clear();
    }

    /* ============================ 辅助 ============================ */

    private DevAppEntity app() {
        DevAppEntity entity = new DevAppEntity();
        entity.setId("app-1");
        entity.setName("官网助手");
        entity.setOwner("tester");
        entity.setStatus("已上线");
        entity.setEnvironment("生产");
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        return entity;
    }

    private PublishChannelEntity channel(String status) {
        PublishChannelEntity entity = new PublishChannelEntity();
        entity.setId("chn-1");
        entity.setAppId("app-1");
        entity.setName("官网渠道");
        entity.setMode("embed");
        entity.setAgentId("agent-1");
        entity.setAllowedDomains("");
        entity.setThemeColor("#165DFF");
        entity.setStatus(status);
        entity.setOwner("tester");
        entity.setTenantId("t-1");
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        return entity;
    }

    private void stubAppAndSave() {
        when(appRepository.findById("app-1")).thenReturn(Optional.of(app()));
        when(channelRepository.save(any(PublishChannelEntity.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    /* ============================ 配置管理 ============================ */

    @Test
    void createNormalizesFieldsAndDefaults() {
        stubAppAndSave();
        ChannelDtos.ChannelView view = channelService.create(new ChannelDtos.ChannelRequest(
                "app-1", " 官网渠道 ", "WIDGET", "agent-1",
                List.of("https://WWW.Example.com/path", "api.example.com", "www.example.com"),
                "", " 在线助手 ", ""), "https://omni.example.com");

        assertEquals("官网渠道", view.name());
        assertEquals("widget", view.mode());
        assertEquals("#165DFF", view.themeColor());
        // 去协议、去路径、小写、去重保序
        assertEquals(List.of("www.example.com", "api.example.com"), view.allowedDomains());
        assertEquals("启用", view.status());
        assertEquals("官网助手", view.appName());
    }

    @Test
    void createRejectsUnsupportedMode() {
        stubAppAndSave();
        BizException ex = assertThrows(BizException.class, () -> channelService.create(
                new ChannelDtos.ChannelRequest("app-1", "渠道", "iframe", null, null, null, null, null),
                "https://omni.example.com"));
        assertEquals(400, ex.getCode());
    }

    @Test
    void createRejectsInvalidThemeColor() {
        stubAppAndSave();
        BizException ex = assertThrows(BizException.class, () -> channelService.create(
                new ChannelDtos.ChannelRequest("app-1", "渠道", "embed", null, null, "blue", null, null),
                "https://omni.example.com"));
        assertEquals(400, ex.getCode());
    }

    @Test
    void createRejectsInvalidDomain() {
        stubAppAndSave();
        BizException ex = assertThrows(BizException.class, () -> channelService.create(
                new ChannelDtos.ChannelRequest("app-1", "渠道", "embed", null,
                        List.of("https://bad domain.com"), null, null, null),
                "https://omni.example.com"));
        assertEquals(400, ex.getCode());
    }

    @Test
    void createRejectsForeignApp() {
        when(appRepository.findById("app-9")).thenReturn(Optional.empty());
        BizException ex = assertThrows(BizException.class, () -> channelService.create(
                new ChannelDtos.ChannelRequest("app-9", "渠道", "embed", null, null, null, null, null),
                "https://omni.example.com"));
        assertEquals(404, ex.getCode());
    }

    @Test
    void updateChangesOnlyProvidedFieldsAndStatus() {
        PublishChannelEntity entity = channel("启用");
        stubAppAndSave();
        when(channelRepository.findById("chn-1")).thenReturn(Optional.of(entity));

        ChannelDtos.ChannelView view = channelService.update("chn-1", new ChannelDtos.ChannelUpdateRequest(
                null, null, null, null, "#00B42A", null, null, "停用"), "https://omni.example.com");

        assertEquals("官网渠道", view.name());
        assertEquals("#00B42A", view.themeColor());
        assertEquals("停用", view.status());
        assertEquals("agent-1", view.agentId());
    }

    @Test
    void updateRejectsUnknownStatus() {
        PublishChannelEntity entity = channel("启用");
        when(channelRepository.findById("chn-1")).thenReturn(Optional.of(entity));
        BizException ex = assertThrows(BizException.class, () -> channelService.update("chn-1",
                new ChannelDtos.ChannelUpdateRequest(null, null, null, null, null, null, null, "下线"),
                "https://omni.example.com"));
        assertEquals(400, ex.getCode());
    }

    @Test
    void updateRejectsForeignChannel() {
        PublishChannelEntity entity = channel("启用");
        entity.setOwner("someone-else");
        when(channelRepository.findById("chn-1")).thenReturn(Optional.of(entity));
        when(developerService.isAdminUser()).thenReturn(false);
        ActorContext.set("tester");

        BizException ex = assertThrows(BizException.class, () -> channelService.update("chn-1",
                new ChannelDtos.ChannelUpdateRequest("改名", null, null, null, null, null, null, null),
                "https://omni.example.com"));
        assertEquals(403, ex.getCode());
    }

    /* ============================ 公开配置 ============================ */

    @Test
    void configHidesDisabledChannel() {
        when(channelRepository.findById("chn-1")).thenReturn(Optional.of(channel("停用")));
        BizException ex = assertThrows(BizException.class, () -> channelService.config("chn-1"));
        assertEquals(404, ex.getCode());
    }

    @Test
    void configReportsAppKeyRequirement() {
        PublishChannelEntity entity = channel("启用");
        entity.setAllowedDomains("www.example.com");
        when(channelRepository.findById("chn-1")).thenReturn(Optional.of(entity));

        AppKeyEntity enabled = new AppKeyEntity();
        enabled.setStatus("启用");
        when(keyRepository.findByAppIdOrderByCreatedAtDesc("app-1")).thenReturn(List.of(enabled));

        ChannelDtos.EmbedConfig config = channelService.config("chn-1");
        assertTrue(config.appKeyRequired());
        assertEquals(List.of("www.example.com"), config.allowedDomains());
        assertEquals("agent-1", config.agentId());
    }

    /* ============================ 域名校验 ============================ */

    @Test
    void originAllowedPassesWhenWhitelistEmpty() {
        assertTrue(channelService.originAllowed(List.of(), "https://any.example.com"));
        assertTrue(channelService.originAllowed(null, null));
    }

    @Test
    void originAllowedMatchesExactAndSubdomain() {
        List<String> allowed = List.of("example.com");
        assertTrue(channelService.originAllowed(allowed, "https://example.com"));
        assertTrue(channelService.originAllowed(allowed, "https://a.b.example.com/page"));
        assertTrue(channelService.originAllowed(allowed, "http://EXAMPLE.com:8080"));
    }

    @Test
    void originAllowedRejectsLookAlikeAndMissingOrigin() {
        List<String> allowed = List.of("example.com");
        assertFalse(channelService.originAllowed(allowed, "https://example.com.evil.com"));
        assertFalse(channelService.originAllowed(allowed, "https://notexample.com"));
        assertFalse(channelService.originAllowed(allowed, null));
        assertFalse(channelService.originAllowed(allowed, "  "));
    }

    @Test
    void hostOfStripsSchemePathUserInfoAndPort() {
        assertEquals("example.com", channelService.hostOf("https://user:pwd@example.com:8443/a/b?c=1"));
        assertNull(channelService.hostOf(null));
    }

    /* ============================ 代码生成 ============================ */

    @Test
    void embedHtmlUsesConfiguredBaseUrlAndEscapesTitle() {
        PublishChannelEntity entity = channel("启用");
        entity.setTitle("在线 <脚本> \"助手\"");
        String html = channelService.embedHtml(entity, "https://omni.example.com");

        assertTrue(html.contains("https://omni.example.com/embed/chn-1"));
        assertTrue(html.contains("sandbox=\"allow-scripts allow-same-origin allow-forms\""));
        assertTrue(html.contains("&lt;脚本&gt;"));
        assertFalse(html.contains("\"助手\""));
    }

    @Test
    void sdkScriptCarriesChannelAndColor() {
        PublishChannelEntity entity = channel("启用");
        String script = channelService.sdkScript(entity, "https://omni.example.com");

        assertTrue(script.contains("https://omni.example.com/sdk/omnisynth-embed.js"));
        assertTrue(script.contains("data-channel=\"chn-1\""));
        assertTrue(script.contains("data-color=\"#165DFF\""));
        assertTrue(script.contains("defer"));
    }

    @Test
    void resolveBaseUrlPrefersConfiguredPublicBaseUrl() {
        OmniProperties properties = new OmniProperties();
        properties.getChannel().setPublicBaseUrl("https://public.example.com/");
        ChannelService service = new ChannelService(channelRepository, appRepository, keyRepository,
                usageRepository, developerService, properties);

        assertEquals("https://public.example.com", service.resolveBaseUrl("http://internal:8080"));
        assertEquals("http://internal:8080", channelService.resolveBaseUrl("http://internal:8080/"));
        assertEquals("http://localhost:8080", channelService.resolveBaseUrl(" "));
    }

    /* ============================ 计量 ============================ */

    @Test
    void recordCallIncrementsChannelAndForwardsUsage() {
        PublishChannelEntity entity = channel("启用");
        when(channelRepository.findById("chn-1")).thenReturn(Optional.of(entity));
        when(channelRepository.save(any(PublishChannelEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        channelService.recordCall("chn-1", 128);

        assertEquals(1, entity.getCalls());
        verify(developerService).recordChannelUsage("app-1", "channel:chn-1", 128);
    }

    @Test
    void recordCallKeepsChannelWhenUsageFails() {
        PublishChannelEntity entity = channel("启用");
        when(channelRepository.findById("chn-1")).thenReturn(Optional.of(entity));
        when(channelRepository.save(any(PublishChannelEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        org.mockito.Mockito.doThrow(new IllegalStateException("db down"))
                .when(developerService).recordChannelUsage(anyString(), anyString(), anyLong());

        channelService.recordCall("chn-1", 10);

        assertEquals(1, entity.getCalls());
    }

    @Test
    void recordCallIgnoresUnknownChannel() {
        when(channelRepository.findById("chn-x")).thenReturn(Optional.empty());
        channelService.recordCall("chn-x", 10);
        verify(developerService, never()).recordChannelUsage(anyString(), anyString(), anyLong());
    }

    /* ============================ 列表范围 ============================ */

    @Test
    void listUsesOwnerScopeByDefault() {
        when(channelRepository.findByOwnerOrderByUpdatedAtDesc("tester")).thenReturn(List.of(channel("启用")));
        when(appRepository.findById("app-1")).thenReturn(Optional.of(app()));

        List<ChannelDtos.ChannelView> rows = channelService.list(null, "https://omni.example.com");

        assertEquals(1, rows.size());
        verify(channelRepository, never()).findAllByOrderByUpdatedAtDesc();
    }

    @Test
    void listAllRequiresAdmin() {
        when(developerService.isAdminUser()).thenReturn(false);
        when(channelRepository.findByOwnerOrderByUpdatedAtDesc("tester")).thenReturn(List.of());

        channelService.list("all", "https://omni.example.com");
        verify(channelRepository, never()).findAllByOrderByUpdatedAtDesc();

        when(developerService.isAdminUser()).thenReturn(true);
        when(channelRepository.findAllByOrderByUpdatedAtDesc()).thenReturn(List.of());
        channelService.list("all", "https://omni.example.com");
        verify(channelRepository).findAllByOrderByUpdatedAtDesc();
    }
}

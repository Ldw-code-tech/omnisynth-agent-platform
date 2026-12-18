package com.omnisynth.developer;

import com.omnisynth.chat.ChatDtos;
import com.omnisynth.chat.ChatService;
import com.omnisynth.chat.ChatSessionEntity;
import com.omnisynth.chat.ChatSessionRepository;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 嵌入会话回归（T-M11-03）。
 *
 * <p>重点验证三件事：外部站点只能用「渠道所属应用」的 AppKey 发起会话、
 * 域名白名单与智能体绑定的拦截，以及代跑对话后操作人上下文被正确还原。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ChannelSessionServiceTest {

    @Mock
    private ChannelService channelService;
    @Mock
    private DeveloperService developerService;
    @Mock
    private PublishChannelRepository channelRepository;
    @Mock
    private ChatService chatService;
    @Mock
    private ChatSessionRepository sessionRepository;

    private ChannelSessionService sessionService;

    @BeforeEach
    void setUp() {
        ActorContext.set("visitor-context");
        sessionService = new ChannelSessionService(channelService, developerService,
                channelRepository, chatService, sessionRepository);
    }

    @AfterEach
    void tearDown() {
        ActorContext.clear();
    }

    private PublishChannelEntity channel(String status, String agentId) {
        PublishChannelEntity entity = new PublishChannelEntity();
        entity.setId("chn-1");
        entity.setAppId("app-1");
        entity.setName("官网渠道");
        entity.setStatus(status);
        entity.setAgentId(agentId);
        entity.setAllowedDomains("");
        entity.setTenantId("t-9");
        entity.setOwner("owner-1");
        return entity;
    }

    private DevAppEntity app(String id, String owner) {
        DevAppEntity entity = new DevAppEntity();
        entity.setId(id);
        entity.setName("应用 " + id);
        entity.setOwner(owner);
        return entity;
    }

    private void stubHappyPath(PublishChannelEntity channel) {
        when(channelRepository.findById("chn-1")).thenReturn(Optional.of(channel));
        when(channelService.originAllowed(any(), any())).thenReturn(true);
        when(developerService.verify("key-1"))
                .thenReturn(new DeveloperDtos.VerifiedApp(app("app-1", "owner-1"), new AppKeyEntity()));
        when(chatService.create(any(ChatDtos.SessionRequest.class)))
                .thenReturn(new ChatDtos.SessionView("sess-1", "agent-1", "助手", "渠道会话", "", "进行中", List.of()));
        ChatSessionEntity sessionEntity = new ChatSessionEntity();
        sessionEntity.setId("sess-1");
        sessionEntity.setTenantId("t-1");
        when(sessionRepository.findById("sess-1")).thenReturn(Optional.of(sessionEntity));
        when(sessionRepository.save(any(ChatSessionEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(chatService.send(eq("sess-1"), any(ChatDtos.SendRequest.class)))
                .thenReturn(new ChatDtos.ReplyView("sess-1",
                        new ChatDtos.MessageView("msg-1", "assistant", "支持私有化部署", "",
                                null, 42, 10L, null, null, List.of(), List.of()),
                        42, 10L));
    }

    @Test
    void askReturnsAnswerAndRestoresActor() {
        PublishChannelEntity channel = channel("启用", "agent-1");
        stubHappyPath(channel);

        ChannelDtos.ChannelSessionReply reply = sessionService.ask("chn-1",
                new ChannelDtos.ChannelSessionRequest("key-1", " 支持私有化部署吗？ "),
                "https://www.example.com");

        assertEquals("支持私有化部署", reply.answer());
        assertEquals(42, reply.tokens());
        assertEquals("agent-1", reply.agentId());
        verify(channelService).recordCall("chn-1", 42);
        verify(chatService).close("sess-1");
        // 访客上下文必须还原，避免代跑身份泄漏给后续请求
        assertEquals("visitor-context", ActorContext.get());
    }

    @Test
    void askAlignsSessionTenantWithChannel() {
        PublishChannelEntity channel = channel("启用", "agent-1");
        stubHappyPath(channel);

        sessionService.ask("chn-1", new ChannelDtos.ChannelSessionRequest("key-1", "你好"), null);

        ChatSessionEntity saved = (ChatSessionEntity) sessionRepository.findById("sess-1").orElseThrow();
        assertEquals("t-9", saved.getTenantId());
    }

    @Test
    void askRejectsDisabledChannel() {
        when(channelRepository.findById("chn-1")).thenReturn(Optional.of(channel("停用", "agent-1")));
        BizException ex = assertThrows(BizException.class, () -> sessionService.ask("chn-1",
                new ChannelDtos.ChannelSessionRequest("key-1", "你好"), null));
        assertEquals(404, ex.getCode());
    }

    @Test
    void askRejectsOriginOutsideWhitelist() {
        PublishChannelEntity channel = channel("启用", "agent-1");
        channel.setAllowedDomains("www.example.com");
        when(channelRepository.findById("chn-1")).thenReturn(Optional.of(channel));
        when(channelService.originAllowed(List.of("www.example.com"), "https://evil.com")).thenReturn(false);

        BizException ex = assertThrows(BizException.class, () -> sessionService.ask("chn-1",
                new ChannelDtos.ChannelSessionRequest("key-1", "你好"), "https://evil.com"));
        assertEquals(403, ex.getCode());
        verify(chatService, never()).create(any());
    }

    @Test
    void askRejectsEmptyQuestion() {
        when(channelRepository.findById("chn-1")).thenReturn(Optional.of(channel("启用", "agent-1")));
        when(channelService.originAllowed(any(), any())).thenReturn(true);

        BizException ex = assertThrows(BizException.class, () -> sessionService.ask("chn-1",
                new ChannelDtos.ChannelSessionRequest("key-1", "   "), null));
        assertEquals(400, ex.getCode());
    }

    @Test
    void askRejectsAppKeyOfAnotherApp() {
        when(channelRepository.findById("chn-1")).thenReturn(Optional.of(channel("启用", "agent-1")));
        when(channelService.originAllowed(any(), any())).thenReturn(true);
        when(developerService.verify("key-1"))
                .thenReturn(new DeveloperDtos.VerifiedApp(app("app-2", "owner-2"), new AppKeyEntity()));

        BizException ex = assertThrows(BizException.class, () -> sessionService.ask("chn-1",
                new ChannelDtos.ChannelSessionRequest("key-1", "你好"), null));
        assertEquals(403, ex.getCode());
        verify(chatService, never()).create(any());
    }

    @Test
    void askRejectsChannelWithoutAgent() {
        when(channelRepository.findById("chn-1")).thenReturn(Optional.of(channel("启用", null)));
        when(channelService.originAllowed(any(), any())).thenReturn(true);
        when(developerService.verify("key-1"))
                .thenReturn(new DeveloperDtos.VerifiedApp(app("app-1", "owner-1"), new AppKeyEntity()));

        BizException ex = assertThrows(BizException.class, () -> sessionService.ask("chn-1",
                new ChannelDtos.ChannelSessionRequest("key-1", "你好"), null));
        assertEquals(400, ex.getCode());
    }

    @Test
    void askClearsActorWhenNoPrevious() {
        PublishChannelEntity channel = channel("启用", "agent-1");
        stubHappyPath(channel);
        ActorContext.clear();

        sessionService.ask("chn-1", new ChannelDtos.ChannelSessionRequest("key-1", "你好"), null);

        // 调用前无操作人时，结束后回落到默认操作人，不能残留渠道所属应用的所有者
        org.junit.jupiter.api.Assertions.assertNotEquals("owner-1", ActorContext.get());
        verify(channelService).recordCall("chn-1", 42);
        verify(channelService, never()).recordCall(eq("chn-1"), eq(0L));
    }
}

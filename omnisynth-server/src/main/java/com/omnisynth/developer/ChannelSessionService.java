package com.omnisynth.developer;

import com.omnisynth.chat.ChatDtos;
import com.omnisynth.chat.ChatService;
import com.omnisynth.chat.ChatSessionEntity;
import com.omnisynth.chat.ChatSessionRepository;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

/**
 * 嵌入会话服务（T-M11-03）：外部站点通过 AppKey 换取一条助手回复。
 *
 * <p><b>为什么用 AppKey 而不是平台会话</b>：嵌入页面的访客没有平台账号，
 * 因此这里以渠道所属应用的创建者身份代跑对话，会话租户写渠道的租户，
 * 访客既能对话又不会在平台里多出一个陌生操作人。</p>
 *
 * <p>每次调用都会经 {@link ChannelService#recordCall} 计量到
 * {@code os_dev_usage}（keyId = channel:渠道 ID），渠道用量与应用账单口径一致。</p>
 */
@Service
public class ChannelSessionService {

    private final ChannelService channelService;
    private final DeveloperService developerService;
    private final PublishChannelRepository channelRepository;
    private final ChatService chatService;
    private final ChatSessionRepository sessionRepository;

    public ChannelSessionService(ChannelService channelService, DeveloperService developerService,
                                 PublishChannelRepository channelRepository, ChatService chatService,
                                 ChatSessionRepository sessionRepository) {
        this.channelService = channelService;
        this.developerService = developerService;
        this.channelRepository = channelRepository;
        this.chatService = chatService;
        this.sessionRepository = sessionRepository;
    }

    /**
     * 处理一次嵌入对话。
     *
     * @param channelId 渠道 ID
     * @param request   AppKey 与访客问题
     * @param origin    浏览器来源，用于域名白名单校验
     */
    public ChannelDtos.ChannelSessionReply ask(String channelId, ChannelDtos.ChannelSessionRequest request,
                                               String origin) {
        PublishChannelEntity channel = channelRepository.findById(channelId)
                .filter(row -> "启用".equals(row.getStatus()))
                .orElseThrow(() -> BizException.notFound("渠道不存在或已停用：" + channelId));
        if (!channelService.originAllowed(splitDomains(channel.getAllowedDomains()), origin)) {
            throw new BizException(403, "当前域名不在渠道白名单内：" + origin);
        }
        String question = request.question() == null ? "" : request.question().trim();
        if (question.isEmpty()) {
            throw BizException.badRequest("问题不能为空");
        }
        // AppKey 必须属于渠道所属应用，避免用一个应用的密钥调用另一个应用的渠道
        DeveloperDtos.VerifiedApp verified = developerService.verify(request.appKey());
        if (!channel.getAppId().equals(verified.app().getId())) {
            throw new BizException(403, "AppKey 与渠道所属应用不匹配");
        }
        String agentId = channel.getAgentId();
        if (agentId == null || agentId.isBlank()) {
            throw BizException.badRequest("渠道未绑定智能体，无法发起对话");
        }

        String previousActor = ActorContext.get();
        long started = System.currentTimeMillis();
        try {
            ActorContext.set(verified.app().getOwner());
            ChatDtos.SessionView session = chatService.create(new ChatDtos.SessionRequest(
                    agentId, null, "渠道会话 · " + channel.getName(), null, null));
            // 会话租户对齐渠道，避免访客对话落到操作人默认租户
            sessionRepository.findById(session.id()).ifPresent(entity -> {
                entity.setTenantId(channel.getTenantId());
                entity.setUpdatedAt(LocalDateTime.now());
                sessionRepository.save(entity);
            });
            ChatDtos.ReplyView reply = chatService.send(session.id(),
                    new ChatDtos.SendRequest(question, null, null));
            chatService.close(session.id());
            channelService.recordCall(channelId, reply.tokens());
            return new ChannelDtos.ChannelSessionReply(channelId, agentId,
                    reply.message() == null ? "" : reply.message().content(),
                    reply.tokens(), System.currentTimeMillis() - started);
        } finally {
            if (previousActor == null) {
                ActorContext.clear();
            } else {
                ActorContext.set(previousActor);
            }
        }
    }

    private List<String> splitDomains(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split(",")).map(String::trim).filter(item -> !item.isEmpty()).toList();
    }
}

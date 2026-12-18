package com.omnisynth.developer;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 发布渠道 DTO（T-M11-01 ~ T-M11-03）。
 */
public final class ChannelDtos {

    private ChannelDtos() {
    }

    /**
     * 渠道视图。
     *
     * @param allowedDomains 已拆成数组的域名白名单，空数组表示不限制
     * @param embedCode      可直接粘贴到页面的 iframe 片段（后端按当前站点地址拼装）
     * @param sdkCode        可直接粘贴到页面的 JS SDK 片段
     */
    public record ChannelView(String id, String appId, String appName, String name, String mode,
                              String agentId, List<String> allowedDomains, String themeColor,
                              String title, String greeting, String status, long calls,
                              String embedHtml, String sdkScript, String createdAt, String updatedAt) {
    }

    public record ChannelRequest(
            @NotBlank @Size(max = 64) String appId,
            @NotBlank @Size(max = 120) String name,
            @Size(max = 16) String mode,
            @Size(max = 64) String agentId,
            List<String> allowedDomains,
            @Size(max = 20) String themeColor,
            @Size(max = 120) String title,
            @Size(max = 500) String greeting
    ) {
    }

    /** 渠道更新：所有字段可空，空值表示不修改 */
    public record ChannelUpdateRequest(
            @Size(max = 120) String name,
            @Size(max = 16) String mode,
            @Size(max = 64) String agentId,
            List<String> allowedDomains,
            @Size(max = 20) String themeColor,
            @Size(max = 120) String title,
            @Size(max = 500) String greeting,
            @Size(max = 10) String status
    ) {
    }

    /**
     * 嵌入配置（公开接口返回，供 iframe 外壳与 SDK 运行时读取）。
     *
     * @param appKeyRequired 是否需要 AppKey 才能发起对话
     */
    public record EmbedConfig(String channelId, String name, String mode, String agentId,
                              String themeColor, String title, String greeting,
                              boolean appKeyRequired, List<String> allowedDomains) {
    }

    /**
     * 嵌入会话初始化请求：由 SDK 用 AppKey 调用，换取一段可用的对话。
     *
     * @param appKey 渠道所属应用的 AppKey（{@code osk_xxx.secret} 形式）
     */
    public record ChannelSessionRequest(@NotBlank String appKey,
                                        @Size(max = 4000) String question) {
    }

    /** 嵌入会话应答：直接回一条助手回复，不返回平台内部会话标识 */
    public record ChannelSessionReply(String channelId, String agentId, String answer,
                                      int tokens, long latencyMs) {
    }
}

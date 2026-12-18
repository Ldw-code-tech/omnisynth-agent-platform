package com.omnisynth.developer;

import com.omnisynth.common.ApiResult;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 渠道嵌入公开接口（T-M11-02 / T-M11-03）。
 *
 * <p>这两个接口供外部站点的 iframe 外壳与 JS SDK 调用，**不要求登录**，
 * 鉴权由渠道状态 + AppKey + 域名白名单三要素负责；路径前缀 {@code /api/v1/public/channel}
 * 已在 {@code WebConfig} 中排除登录拦截。</p>
 */
@RestController
@RequestMapping("/api/v1/public/channel")
public class ChannelPublicController {

    private final ChannelService channelService;
    private final ChannelSessionService channelSessionService;

    public ChannelPublicController(ChannelService channelService, ChannelSessionService channelSessionService) {
        this.channelService = channelService;
        this.channelSessionService = channelSessionService;
    }

    /** 读取渠道公开配置：SDK 用它初始化外观与智能体 */
    @GetMapping("/{id}/config")
    public ApiResult<ChannelDtos.EmbedConfig> config(@PathVariable String id) {
        return ApiResult.ok(channelService.config(id));
    }

    /** 发起一次嵌入对话：需在 body 中带上渠道所属应用的 AppKey */
    @PostMapping("/{id}/ask")
    public ApiResult<ChannelDtos.ChannelSessionReply> ask(@PathVariable String id,
                                                          @Valid @RequestBody ChannelDtos.ChannelSessionRequest body,
                                                          HttpServletRequest request) {
        return ApiResult.ok(channelSessionService.ask(id, body, originOf(request)));
    }

    /** 来源校验优先 Origin，退化取 Referer */
    private String originOf(HttpServletRequest request) {
        String origin = request.getHeader("Origin");
        if (origin == null || origin.isBlank()) {
            origin = request.getHeader("Referer");
        }
        return origin;
    }
}

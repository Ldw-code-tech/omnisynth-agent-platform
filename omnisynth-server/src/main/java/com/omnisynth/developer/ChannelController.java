package com.omnisynth.developer;

import com.omnisynth.common.ApiResult;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 发布渠道接口（T-M11）：渠道配置管理。
 *
 * <p>嵌入侧的两个公开接口（读取配置、发起对话）单独放在 {@link ChannelPublicController}，
 * 因为它们不走登录鉴权。</p>
 */
@RestController
@RequestMapping("/api/v1/developer/channels")
public class ChannelController {

    private final ChannelService channelService;

    public ChannelController(ChannelService channelService) {
        this.channelService = channelService;
    }

    @GetMapping
    public ApiResult<List<ChannelDtos.ChannelView>> list(@RequestParam(required = false) String scope,
                                                         HttpServletRequest request) {
        return ApiResult.ok(channelService.list(scope, baseUrl(request)));
    }

    @PostMapping
    public ApiResult<ChannelDtos.ChannelView> create(@Valid @RequestBody ChannelDtos.ChannelRequest body,
                                                     HttpServletRequest request) {
        return ApiResult.ok(channelService.create(body, baseUrl(request)));
    }

    /** 渠道更新：局部更新，空值不修改；返回最新嵌入代码 */
    @PutMapping("/{id}")
    public ApiResult<ChannelDtos.ChannelView> update(@PathVariable String id,
                                                     @Valid @RequestBody ChannelDtos.ChannelUpdateRequest body,
                                                     HttpServletRequest request) {
        return ApiResult.ok(channelService.update(id, body, baseUrl(request)));
    }

    @DeleteMapping("/{id}")
    public ApiResult<Void> delete(@PathVariable String id) {
        channelService.delete(id);
        return ApiResult.ok();
    }

    /** 当前请求站点地址，用于在未配置对外域名时拼装嵌入代码 */
    private String baseUrl(HttpServletRequest request) {
        String scheme = request.getScheme();
        String host = request.getHeader("Host");
        if (host == null || host.isBlank()) {
            host = request.getServerName() + ":" + request.getServerPort();
        }
        return scheme + "://" + host;
    }
}

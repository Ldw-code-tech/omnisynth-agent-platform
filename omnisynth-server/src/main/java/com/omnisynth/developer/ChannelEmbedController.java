package com.omnisynth.developer;

import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * 渠道嵌入外壳页（T-M11-02）。
 *
 * <p>iframe 的 src 指向 {@code /embed/{channelId}}，这里把统一的外壳页返回出去，
 * 渠道 ID 由页面脚本从 pathname 里取，因此不需要模板引擎做服务端渲染。</p>
 *
 * <p><b>为什么不带 X-Frame-Options / CSP frame-ancestors 'none'</b>：
 * 这个页面的存在意义就是被第三方站点嵌套，任何禁止框架嵌入的响应头都会让嵌入失效；
 * XSS 风险由页面内不使用 eval、不渲染富文本、只做 textContent 赋值来控制。</p>
 */
@RestController
public class ChannelEmbedController {

    private static final ClassPathResource SHELL =
            new ClassPathResource("static/embed/channel.html");

    @GetMapping(value = "/embed/{channelId}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<ClassPathResource> shell(@PathVariable String channelId) {
        return ResponseEntity.ok()
                .contentType(MediaType.TEXT_HTML)
                .cacheControl(CacheControl.noCache())
                .header("X-Content-Type-Options", "nosniff")
                .body(SHELL);
    }
}

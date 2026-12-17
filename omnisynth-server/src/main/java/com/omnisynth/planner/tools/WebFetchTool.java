package com.omnisynth.planner.tools;

import com.omnisynth.audit.AuditService;
import com.omnisynth.sandbox.SandboxNetworkPolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 内置工具：网页抓取（T-M2-05）。
 *
 * <p>链路：URL 解析 → 网络策略校验（复用 M1 的私网拦截 / 端口黑名单 / 主机白名单）
 * → HTTP 拉取 → HTML 转纯文本 → 截断返回。</p>
 *
 * <h3>为什么必须走网络策略</h3>
 * <p>抓取是最容易被利用来「打内网」的能力（SSRF）。M1 已经在
 * {@link SandboxNetworkPolicy#checkConnection} 里落地了「私网/回环地址拦截 +
 * 端口黑名单 + 主机白名单」三重规则，本工具直接复用，保证同一套口径，
 * 不在 M2 里另写一份。</p>
 */
@Component
public class WebFetchTool implements BuiltinTool {

    private static final Logger log = LoggerFactory.getLogger(WebFetchTool.class);
    /** 抓取正文保留上限 */
    private static final int MAX_TEXT_CHARS = 15_000;
    /** 单次抓取整体超时（含响应等待） */
    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    /** 连接建立超时：被墙/不可达的站点会一直挂起，尽快失败交给降级，避免整步白等 60 秒以上 */
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(8);
    /** 默认按 443 端口校验 https，80 校验 http */
    private static final Pattern SCRIPT_STYLE = Pattern.compile("(?is)<(script|style)[^>]*>.*?</\\1>");
    private static final Pattern TAG = Pattern.compile("(?s)<[^>]+>");
    private static final Pattern BLANK_LINES = Pattern.compile("\\n{3,}");

    private final SandboxNetworkPolicy networkPolicy;
    private final AuditService auditService;

    public WebFetchTool(SandboxNetworkPolicy networkPolicy, AuditService auditService) {
        this.networkPolicy = networkPolicy;
        this.auditService = auditService;
    }

    @Override
    public String name() {
        return "web_fetch";
    }

    @Override
    public String label() {
        return "网页抓取";
    }

    @Override
    public ToolResult invoke(ToolContext ctx, Map<String, Object> args) throws ToolException {
        String url = FileTools.str(args, "url");
        if (url.isBlank()) {
            throw ToolException.fatal("web_fetch 缺少参数 url");
        }
        URI uri;
        try {
            uri = URI.create(url);
        } catch (Exception e) {
            throw ToolException.fatal("非法的 URL：" + url);
        }
        if (uri.getScheme() == null || !(uri.getScheme().equalsIgnoreCase("http")
                || uri.getScheme().equalsIgnoreCase("https"))) {
            throw ToolException.fatal("只支持 http / https 抓取：" + url);
        }
        String host = uri.getHost();
        int port = uri.getPort() > 0 ? uri.getPort()
                : ("https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80);
        // 网络策略前置校验：命中即抛 403（审计由策略内部写入）
        networkPolicy.checkConnection(ctx.sandboxId(), host, port);

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(TIMEOUT)
                .header("User-Agent", "OmniSynth-TaskAgent/1.0")
                .GET()
                .build();
        HttpResponse<String> response;
        try {
            response = client.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (Exception e) {
            // 网络类失败可重试
            auditService.record("任务网页抓取", ctx.taskId(), "任务", "失败",
                    "步骤 " + ctx.stepId() + " 抓取 " + url + " 失败：" + e.getMessage());
            throw ToolException.retryable("抓取失败：" + e.getMessage());
        }
        int status = response.statusCode();
        if (status >= 400) {
            throw ToolException.fatal("抓取返回 HTTP " + status + "：" + url);
        }
        String text = toPlainText(response.body());
        boolean truncated = text.length() > MAX_TEXT_CHARS;
        String body = truncated ? text.substring(0, MAX_TEXT_CHARS) : text;
        String summary = "已抓取 " + url + "（HTTP " + status + "，正文 " + text.length() + " 字符"
                + (truncated ? "，已截断" : "") + "）\n" + body;
        return ToolResult.of(summary, List.of(),
                Map.of("url", url, "status", status, "chars", text.length(), "truncated", truncated));
    }

    /** HTML → 纯文本：去脚本样式、去标签、压缩空行 */
    private String toPlainText(String html) {
        if (html == null || html.isBlank()) {
            return "";
        }
        String text = SCRIPT_STYLE.matcher(html).replaceAll(" ");
        text = TAG.matcher(text).replaceAll("\n");
        text = text.replace("&nbsp;", " ").replace("&amp;", "&")
                .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"");
        text = BLANK_LINES.matcher(text).replaceAll("\n\n");
        return text.strip();
    }
}

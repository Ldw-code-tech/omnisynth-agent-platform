package com.omnisynth.knowledge.source;

import com.omnisynth.common.BizException;
import com.omnisynth.knowledge.KnowledgeDtos;
import com.omnisynth.knowledge.parse.HtmlParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * 网页抓取接入（T-M17-06）。
 *
 * <p>把在线网页拉取为可入库正文。安全约束：</p>
 * <ul>
 *   <li>仅允许 http / https，拒绝 file、ftp 等协议；</li>
 *   <li>解析目标 IP，拒绝回环、内网、链路本地地址，防止 SSRF 打到内部服务；</li>
 *   <li>限制响应体大小与超时，避免被大文件或慢响应拖垮线程。</li>
 * </ul>
 */
@Component
public class UrlFetcher {

    private static final Logger log = LoggerFactory.getLogger(UrlFetcher.class);
    /** 响应体上限 5MB：正文网页极少超过该体积 */
    private static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final int DEFAULT_MAX_CHARS = 200_000;

    private final HttpClient httpClient;
    private final HtmlParser htmlParser;

    public UrlFetcher(HtmlParser htmlParser) {
        this.htmlParser = htmlParser;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /**
     * 抓取并解析网页。
     *
     * @param url      网页地址
     * @param title    自定义标题，为空取网页 title
     * @param maxChars 正文字符上限，为空取默认 20 万
     */
    public KnowledgeDtos.ParsedContent fetch(String url, String title, Integer maxChars) {
        URI uri = validate(url);
        try {
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(15))
                    .header("User-Agent", "OmniSynth-KnowledgeBot/2.0")
                    .header("Accept", "text/html,application/xhtml+xml,*/*;q=0.8")
                    .GET()
                    .build();
            HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new BizException(422, "网页抓取失败，HTTP " + response.statusCode());
            }
            byte[] body = response.body();
            if (body == null || body.length == 0) {
                throw new BizException(422, "网页内容为空");
            }
            if (body.length > MAX_BYTES) {
                body = java.util.Arrays.copyOf(body, MAX_BYTES);
            }
            String html = new String(body, charsetOf(response));
            KnowledgeDtos.ParsedContent parsed = htmlParser.parseHtml(html, title);
            int limit = maxChars == null || maxChars <= 0 ? DEFAULT_MAX_CHARS : maxChars;
            if (parsed.text().length() > limit) {
                // 超长网页截断，避免单篇文档把切片表写入量顶满
                String cut = parsed.text().substring(0, limit);
                return new KnowledgeDtos.ParsedContent(cut, parsed.pages(),
                        java.util.List.of(), parsed.tables(),
                        java.util.List.of("网页正文超过 " + limit + " 字，已截断"),
                        parsed.title());
            }
            return parsed;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.warn("网页抓取异常 {}：{}", url, e.getMessage());
            throw new BizException(422, "网页抓取失败：" + e.getMessage());
        }
    }

    /** 协议与地址校验：拒绝非 http(s) 与内网地址，规避 SSRF */
    private URI validate(String url) {
        if (url == null || url.isBlank()) {
            throw BizException.badRequest("网页地址不能为空");
        }
        String trimmed = url.trim();
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            throw BizException.badRequest("仅支持 http / https 网页地址");
        }
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (Exception e) {
            throw BizException.badRequest("网页地址格式不正确");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw BizException.badRequest("网页地址缺少域名");
        }
        try {
            for (InetAddress address : InetAddress.getAllByName(host)) {
                if (address.isLoopbackAddress() || address.isSiteLocalAddress()
                        || address.isLinkLocalAddress() || address.isAnyLocalAddress()) {
                    throw BizException.badRequest("出于安全限制，不允许抓取内网地址");
                }
            }
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw BizException.badRequest("域名解析失败：" + host);
        }
        return uri;
    }

    /** 编码：优先响应头 charset，其次按 HTML meta 猜，最后 UTF-8 */
    private java.nio.charset.Charset charsetOf(HttpResponse<byte[]> response) {
        String contentType = response.headers().firstValue("content-type").orElse("");
        if (contentType.toLowerCase().contains("charset=gb")) {
            return java.nio.charset.Charset.forName("GBK");
        }
        String head = new String(response.body(), 0, Math.min(2048, response.body().length),
                StandardCharsets.ISO_8859_1).toLowerCase();
        if (head.contains("charset=gb")) {
            return java.nio.charset.Charset.forName("GBK");
        }
        return StandardCharsets.UTF_8;
    }
}

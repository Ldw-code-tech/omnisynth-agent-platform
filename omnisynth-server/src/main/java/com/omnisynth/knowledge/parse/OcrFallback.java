package com.omnisynth.knowledge.parse;

import com.omnisynth.config.OmniProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * OCR 解析兜底（T-M17-04）。
 *
 * <p>扫描版 PDF / 图片类文档没有文本层，纯解析器无法取出正文。
 * 本类按以下顺序尝试：</p>
 * <ol>
 *   <li>配置了 OCR 服务地址（Tesseract HTTP 封装或任意兼容服务）→ 走远程识别；</li>
 *   <li>未配置或识别失败 → 返回 null，由上层给出「建议人工补录」的降级提示。</li>
 * </ol>
 *
 * <p>服务约定：POST {@code {imageBase64, lang}}，返回 {@code {"text": "..."}}；
 * 该契约与常见开源 OCR 网关一致，接入时无需改造业务代码。</p>
 */
@Component
public class OcrFallback {

    private static final Logger log = LoggerFactory.getLogger(OcrFallback.class);

    private final OmniProperties properties;
    private final HttpClient httpClient;
    private final com.fasterxml.jackson.databind.ObjectMapper objectMapper;

    /** OCR 服务地址，为空表示未接入，走降级提示 */
    @Value("${omnisynth.knowledge.ocr-url:}")
    private String ocrUrl;
    /** 识别语言，中文简繁 + 英文 */
    @Value("${omnisynth.knowledge.ocr-lang:chi_sim+eng}")
    private String ocrLang;

    public OcrFallback(OmniProperties properties,
                       com.fasterxml.jackson.databind.ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    /** OCR 是否已接入：未接入时上层直接给人工补录提示，不做无谓等待 */
    public boolean available() {
        return ocrUrl != null && !ocrUrl.isBlank();
    }

    /**
     * 识别图片 / 扫描件文本。
     *
     * @param content 原始字节（PDF 或图片）
     * @return 识别文本；未接入或失败返回 null
     */
    public String recognize(byte[] content) {
        if (!available() || content == null || content.length == 0) {
            return null;
        }
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("imageBase64", Base64.getEncoder().encodeToString(content));
            body.put("lang", ocrLang);
            HttpRequest request = HttpRequest.newBuilder(URI.create(ocrUrl))
                    .timeout(Duration.ofMillis(Math.max(3000, properties.getLlm().getTimeoutMs())))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(
                            objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("OCR 服务返回 HTTP {}", response.statusCode());
                return null;
            }
            var node = objectMapper.readTree(response.body());
            String text = node.path("text").asText("");
            return text.isBlank() ? null : text.trim();
        } catch (Exception e) {
            log.warn("OCR 识别失败，降级为人工补录：{}", e.getMessage());
            return null;
        }
    }
}

package com.omnisynth.chat;

import com.omnisynth.common.SecretResolver;
import com.omnisynth.config.OmniProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

/**
 * 服务端语音识别客户端（T-M5-04）。
 *
 * <p>走 OpenAI 兼容的 {@code POST /audio/transcriptions}（multipart/form-data）协议，
 * 这是 Whisper／阿里云百炼／硅基流动／Groq 等厂商的公共接口形态，
 * 因此配置里只需要换 {@code base-url}、{@code model} 与密钥，不必为每家写适配器。</p>
 *
 * <p>可用性判断（{@link #available()}）：开关打开、地址非空、且密钥引用能解析出非空值。
 * 任一不满足时 {@link #transcribe} 返回 null，由上层返回 {@code degraded=true}
 * 引导前端回退浏览器 Web Speech 识别——不静默返回空字符串。</p>
 */
@Component
public class AsrClient {

    private static final Logger log = LoggerFactory.getLogger(AsrClient.class);

    private final OmniProperties properties;
    private final SecretResolver secretResolver;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public AsrClient(OmniProperties properties, SecretResolver secretResolver, ObjectMapper objectMapper) {
        this.properties = properties;
        this.secretResolver = secretResolver;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(5000))
                .build();
    }

    /**
     * 服务端识别是否可用：用于上层决定「真实转写」还是「降级浏览器识别」。
     */
    public boolean available() {
        return properties.getAsr().isEnabled()
                && notBlank(properties.getAsr().getBaseUrl())
                && !apiKey().isBlank();
    }

    /** 当前生效的模型名，写入回执便于前端排查 */
    public String model() {
        return properties.getAsr().getModel();
    }

    /**
     * 执行语音识别。
     *
     * @param fileName 原始文件名（仅用于 multipart 的 filename 字段，帮助服务端判定格式）
     * @param mimeType 片段声明的 MIME；为空时按扩展名兜底
     * @param audio    音频字节
     * @return 识别文本；不可用或识别为空时返回 null
     * @throws AsrException 已配置但调用失败（网络、鉴权、格式），调用方决定是否降级
     */
    public String transcribe(String fileName, String mimeType, byte[] audio) {
        if (audio == null || audio.length == 0) {
            return null;
        }
        OmniProperties.Asr cfg = properties.getAsr();
        if (!available()) {
            return null;
        }
        if (audio.length > cfg.getMaxBytes()) {
            throw new AsrException("音频超出大小上限（" + cfg.getMaxBytes() + " 字节），请缩短录音或改用手动输入");
        }
        String boundary = "----OmniAsr" + UUID.randomUUID().toString().replace("-", "");
        String safeName = sanitizeFileName(fileName, mimeType);
        byte[] body = buildMultipart(boundary, safeName, mimeType, audio, cfg);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(endpoint()))
                .timeout(Duration.ofMillis(Math.max(5000, cfg.getTimeoutMs())))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .header("Authorization", "Bearer " + apiKey())
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
        try {
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() / 100 != 2) {
                throw new AsrException("语音识别服务返回 " + response.statusCode() + "：" + abbreviate(response.body()));
            }
            String text = parseText(response.body());
            return text.isBlank() ? null : text;
        } catch (AsrException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AsrException("语音识别被中断，请重试");
        } catch (Exception e) {
            log.warn("语音识别调用失败：{}", e.toString());
            throw new AsrException("语音识别调用失败：" + e.getMessage());
        }
    }

    /* ============================================================
     * 内部实现
     * ============================================================ */

    /** 兼容用户把地址填成网关根路径或多带了斜杠的写法 */
    private String endpoint() {
        String base = properties.getAsr().getBaseUrl().trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base.endsWith("/audio/transcriptions") ? base : base + "/audio/transcriptions";
    }

    private String apiKey() {
        String ref = properties.getAsr().getApiKeyRef();
        if (ref == null || ref.isBlank()) {
            return "";
        }
        String value = secretResolver.resolve(ref);
        return value == null ? "" : value.trim();
    }

    /** 从响应体取转写文本：标准返回是 {"text": "..."}，部分网关直接返回纯文本 */
    private String parseText(String body) {
        if (body == null || body.isBlank()) {
            return "";
        }
        String trimmed = body.trim();
        if (!trimmed.startsWith("{")) {
            return trimmed;
        }
        try {
            JsonNode root = objectMapper.readTree(trimmed);
            JsonNode text = root.path("text");
            return text.isMissingNode() || text.isNull() ? "" : text.asText("").trim();
        } catch (Exception e) {
            log.warn("语音识别响应解析失败，按纯文本处理：{}", e.getMessage());
            return trimmed;
        }
    }

    /**
     * 组装 multipart 请求体。
     * 同时带上 {@code model}、{@code language}（非空时）与 {@code file} 三部分，
     * 与 OpenAI 官方参数一致；language 为空则不发送，交给模型自动判定。
     */
    private byte[] buildMultipart(String boundary, String fileName, String mimeType,
                                  byte[] audio, OmniProperties.Asr cfg) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(audio.length + 1024);
        StringBuilder head = new StringBuilder();
        head.append("--").append(boundary).append("\r\n")
                .append("Content-Disposition: form-data; name=\"model\"").append("\r\n\r\n")
                .append(cfg.getModel()).append("\r\n");
        if (notBlank(cfg.getLanguage())) {
            head.append("--").append(boundary).append("\r\n")
                    .append("Content-Disposition: form-data; name=\"language\"").append("\r\n\r\n")
                    .append(cfg.getLanguage()).append("\r\n");
        }
        head.append("--").append(boundary).append("\r\n")
                .append("Content-Disposition: form-data; name=\"file\"; filename=\"").append(fileName).append("\"")
                .append("\r\n")
                .append("Content-Type: ").append(mimeOrDefault(mimeType, fileName)).append("\r\n\r\n");
        out.writeBytes(head.toString().getBytes(StandardCharsets.UTF_8));
        out.writeBytes(audio);
        out.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return out.toByteArray();
    }

    /** multipart 的 filename 不能带引号与换行，否则服务端解析会截断 */
    private String sanitizeFileName(String fileName, String mimeType) {
        String name = fileName == null ? "" : fileName.replaceAll("[\"\\r\\n\\\\/]", "_").trim();
        if (name.isEmpty()) {
            name = "audio" + extensionFor(mimeType);
        }
        return name;
    }

    private String mimeOrDefault(String mimeType, String fileName) {
        if (notBlank(mimeType)) {
            return mimeType.trim();
        }
        String lower = fileName == null ? "" : fileName.toLowerCase();
        if (lower.endsWith(".wav")) {
            return "audio/wav";
        }
        if (lower.endsWith(".mp3")) {
            return "audio/mpeg";
        }
        if (lower.endsWith(".m4a")) {
            return "audio/mp4";
        }
        if (lower.endsWith(".webm")) {
            return "audio/webm";
        }
        if (lower.endsWith(".ogg")) {
            return "audio/ogg";
        }
        return "application/octet-stream";
    }

    private String extensionFor(String mimeType) {
        if (mimeType == null) {
            return ".webm";
        }
        return switch (mimeType.trim().toLowerCase()) {
            case "audio/wav", "audio/x-wav", "audio/wave" -> ".wav";
            case "audio/mpeg", "audio/mp3" -> ".mp3";
            case "audio/mp4", "audio/m4a", "audio/x-m4a" -> ".m4a";
            case "audio/ogg" -> ".ogg";
            default -> ".webm";
        };
    }

    private static String abbreviate(String text) {
        if (text == null) {
            return "";
        }
        String trimmed = text.trim();
        return trimmed.length() <= 200 ? trimmed : trimmed.substring(0, 200) + "…";
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    /** 已配置但识别失败：带上可读原因，调用方据此决定是否降级 */
    public static class AsrException extends RuntimeException {
        public AsrException(String message) {
            super(message);
        }
    }
}

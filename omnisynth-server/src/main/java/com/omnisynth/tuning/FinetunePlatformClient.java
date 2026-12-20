package com.omnisynth.tuning;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.config.OmniProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 第三方训练平台客户端（T-M13-04）。
 *
 * <p>只对接一个最小契约：<b>提交训练任务 → 拿到平台任务号 → 按任务号查状态</b>。
 * 绝大多数训练平台（云厂商 SFT、自建 LLaMA-Factory 网关、K8s 训练服务）都提供
 * 这两个 REST 动作，路径通过配置项可改，因此不绑定某一家的 SDK。</p>
 *
 * <p><b>降级是显式的</b>：{@code provider} / {@code endpoint} / {@code apiKey} 任一为空即
 * 视为「未配置」，{@link #configured()} 返回 false，调用方改用提示词优化建议；
 * 配置了但调用失败不会伪造 jobId，而是把平台返回的错误原样带回，由服务层落到失败阶段。</p>
 */
@Component
public class FinetunePlatformClient {

    private static final Logger log = LoggerFactory.getLogger(FinetunePlatformClient.class);

    private final OmniProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public FinetunePlatformClient(OmniProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(500, properties.getTuning().getTimeoutMs())))
                .build();
    }

    /** 训练平台是否具备真实提交能力：三要素齐全才算配置完成 */
    public boolean configured() {
        OmniProperties.Tuning tuning = properties.getTuning();
        return hasText(tuning.getProvider()) && hasText(tuning.getEndpoint()) && hasText(tuning.getApiKey());
    }

    public String provider() {
        return properties.getTuning().getProvider();
    }

    /** 未配置时的原因，用于落库展示 */
    public String missingReason() {
        OmniProperties.Tuning tuning = properties.getTuning();
        if (!hasText(tuning.getEndpoint())) {
            return "训练平台地址未配置（omni.tuning.endpoint）";
        }
        if (!hasText(tuning.getApiKey())) {
            return "训练平台访问令牌未配置（omni.tuning.api-key）";
        }
        return "训练平台未配置（omni.tuning.provider）";
    }

    /**
     * 提交训练任务。
     *
     * @return 平台任务号；调用失败返回 null，错误信息通过 {@link SubmitResult#error()} 带回
     */
    public SubmitResult submit(String jobName, String baseModel, int sampleCount, String trainingParams) {
        if (!configured()) {
            return new SubmitResult(null, missingReason());
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", jobName);
        body.put("model", baseModel);
        body.put("task", "sft");
        body.put("samples", sampleCount);
        body.put("params", parseParams(trainingParams));
        try {
            HttpRequest request = HttpRequest.newBuilder(resolve(properties.getTuning().getSubmitPath()))
                    .timeout(Duration.ofMillis(properties.getTuning().getTimeoutMs()))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + properties.getTuning().getApiKey())
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return new SubmitResult(null, "训练平台返回 " + response.statusCode() + "：" + brief(response.body()));
            }
            JsonNode json = objectMapper.readTree(response.body());
            String jobId = firstText(json, "jobId", "id", "taskId");
            if (jobId == null) {
                return new SubmitResult(null, "训练平台未返回任务号，响应：" + brief(response.body()));
            }
            return new SubmitResult(jobId, null);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return new SubmitResult(null, "提交训练任务被中断");
        } catch (Exception e) {
            log.warn("提交训练任务失败：{}", e.getMessage());
            return new SubmitResult(null, "提交训练任务失败：" + e.getMessage());
        }
    }

    /**
     * 查询训练任务状态。
     *
     * @return 归一化后的阶段（训练中 / 已完成 / 失败）；查询失败返回 null，由调用方保留原阶段
     */
    public String queryStage(String providerJobId) {
        if (!configured() || !hasText(providerJobId)) {
            return null;
        }
        String path = properties.getTuning().getStatusPath().replace("{jobId}", providerJobId);
        try {
            HttpRequest request = HttpRequest.newBuilder(resolve(path))
                    .timeout(Duration.ofMillis(properties.getTuning().getTimeoutMs()))
                    .header("Authorization", "Bearer " + properties.getTuning().getApiKey())
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return null;
            }
            JsonNode json = objectMapper.readTree(response.body());
            String raw = firstText(json, "stage", "status", "state");
            return normalizeStage(raw);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            log.warn("查询训练任务状态失败：jobId={} {}", providerJobId, e.getMessage());
            return null;
        }
    }

    /**
     * 平台状态归一化：不同平台用 running/succeeded/failed 等词，统一映射到
     * 平台内的三态，未识别的一律视为训练中（不能因为词表差异误判成功）。
     */
    static String normalizeStage(String raw) {
        if (raw == null) {
            return null;
        }
        return switch (raw.trim().toLowerCase()) {
            case "succeeded", "success", "completed", "complete", "finished", "done" -> "已完成";
            case "failed", "failure", "error", "cancelled", "canceled", "stopped" -> "失败";
            case "running", "training", "in_progress", "pending", "queued", "submitted" -> "训练中";
            default -> "训练中";
        };
    }

    private JsonNode parseParams(String trainingParams) {
        if (!hasText(trainingParams)) {
            return objectMapper.createObjectNode();
        }
        try {
            return objectMapper.readTree(trainingParams);
        } catch (Exception e) {
            // 参数不是合法 JSON 时按空对象提交，训练平台会用默认超参
            return objectMapper.createObjectNode();
        }
    }

    private URI resolve(String path) {
        String base = properties.getTuning().getEndpoint().trim();
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String suffix = path == null || path.isBlank() ? "" : (path.startsWith("/") ? path : "/" + path);
        return URI.create(base + suffix);
    }

    private String firstText(JsonNode node, String... keys) {
        for (String key : keys) {
            JsonNode value = node.path(key);
            if (!value.isMissingNode() && !value.isNull() && hasText(value.asText())) {
                return value.asText();
            }
        }
        return null;
    }

    private String brief(String body) {
        if (body == null) {
            return "";
        }
        String trimmed = body.replaceAll("\\s+", " ").trim();
        return trimmed.length() > 200 ? trimmed.substring(0, 200) + "…" : trimmed;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    /** 提交结果：成功带平台任务号，失败带可读原因 */
    public record SubmitResult(String providerJobId, String error) {
        public boolean ok() {
            return providerJobId != null;
        }
    }
}

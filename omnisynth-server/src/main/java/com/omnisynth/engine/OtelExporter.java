package com.omnisynth.engine;

import com.omnisynth.config.OmniProperties;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicLong;

/**
 * OTel 导出（T-M10-06，P2）：把节点 trace 上报到外部 APM。
 *
 * <p>不引入 OTel SDK —— 只为一条可选上报链路拖进整套采集依赖不划算，这里直接按
 * <a href="https://opentelemetry.io/docs/specs/otel/protocol/otlp/">OTLP/HTTP</a>
 * 协议发送 JSON 报文，端点是标准 collector 的 {@code /v1/traces}，任何兼容 OTLP 的
 * 后端（Collector / Jaeger / Tempo / 云 APM）都能直接收。</p>
 *
 * <p><b>降级口径</b>：{@code omnisynth.observe.otel-endpoint} 未配置时只做字段映射、
 * 不发起任何网络调用，{@link #status()} 会如实返回「未配置」；配置了但发送失败，
 * 记一次失败并计数，绝不影响业务执行——trace 上报永远是旁路能力。</p>
 *
 * <p>发送走独立守护线程与有界队列：collector 卡住时队列满即丢弃新 span，
 * 不会把执行线程、内存拖垮，丢弃数在 {@link #status()} 里可见。</p>
 */
@Component
public class OtelExporter {

    private static final Logger log = LoggerFactory.getLogger(OtelExporter.class);

    /** 语义约定中的 span 名称前缀 */
    public static final String SPAN_PREFIX = "gen_ai.";
    /** operation.name 取值：对话补全 */
    public static final String OP_CHAT = "chat";
    /** operation.name 取值：工具执行 */
    public static final String OP_EXECUTE_TOOL = "execute_tool";
    /** 标准 OTLP traces 路径后缀 */
    public static final String TRACES_PATH = "/v1/traces";

    private final boolean enabled;
    private final URI endpoint;
    private final String serviceName;
    private final Duration timeout;
    private final int queueCapacity;

    private final BlockingQueue<String> pending;
    private final AtomicLong exported = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();
    private final AtomicLong dropped = new AtomicLong();
    private volatile boolean running = true;
    private final Thread worker;
    private final HttpClient httpClient;

    public OtelExporter(OmniProperties properties,
                        @Value("${omnisynth.observe.otel-endpoint:}") String otelEndpoint,
                        @Value("${omnisynth.observe.otel-service-name:omnisynth-server}") String serviceName,
                        @Value("${omnisynth.observe.otel-timeout-ms:3000}") long timeoutMillis,
                        @Value("${omnisynth.observe.otel-queue-capacity:512}") int queueCapacity) {
        this.enabled = properties.getObserve().isOtelEnabled();
        this.endpoint = resolveEndpoint(otelEndpoint);
        this.serviceName = serviceName == null || serviceName.isBlank() ? "omnisynth-server" : serviceName;
        this.timeout = Duration.ofMillis(Math.max(200, timeoutMillis));
        this.queueCapacity = Math.max(16, queueCapacity);
        this.pending = new ArrayBlockingQueue<>(this.queueCapacity);
        this.httpClient = HttpClient.newBuilder().connectTimeout(this.timeout).build();
        this.worker = enabled && endpoint != null ? startWorker() : null;
    }

    public boolean enabled() {
        return enabled;
    }

    /** 是否真的具备上报能力：开关打开且配置了端点 */
    public boolean exporting() {
        return enabled && endpoint != null;
    }

    /**
     * 端点规范化：允许用户只填 collector 根地址（如 {@code http://collector:4318}），
     * 自动补上 {@code /v1/traces}；已经带路径的按原样使用。
     */
    private URI resolveEndpoint(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (!trimmed.endsWith(TRACES_PATH)) {
            trimmed = trimmed.endsWith("/") ? trimmed + "v1/traces" : trimmed + TRACES_PATH;
        }
        try {
            return URI.create(trimmed);
        } catch (IllegalArgumentException e) {
            log.warn("OTel 端点不合法，按未配置处理：{}", raw);
            return null;
        }
    }

    /**
     * 把一条节点 trace 映射为 OTel 属性集合。
     *
     * <p>字段口径：</p>
     * <ul>
     *   <li>{@code gen_ai.operation.name}：模型调用为 chat，工具调用为 execute_tool；</li>
     *   <li>{@code gen_ai.request.model} / {@code gen_ai.usage.input_tokens} /
     *       {@code gen_ai.usage.output_tokens}：仅在模型调用时写入；</li>
     *   <li>{@code gen_ai.tool.name}：仅在工具调用时写入。</li>
     * </ul>
     *
     * @return 关闭开关或非可导出类型时返回空 Map（调用方按「无属性」处理）
     */
    public Map<String, Object> attributes(ExecutionNodeEntity node) {
        if (!enabled || node == null || node.getTraceType() == null) {
            return Map.of();
        }
        Map<String, Object> attrs = new LinkedHashMap<>();
        attrs.put("gen_ai.system", "omnisynth");
        attrs.put("gen_ai.operation.name",
                TraceCollector.TYPE_TOOL.equals(node.getTraceType()) ? OP_EXECUTE_TOOL : OP_CHAT);
        if (TraceCollector.TYPE_MODEL.equals(node.getTraceType())) {
            attrs.put("gen_ai.request.model", node.getTraceTarget());
            // 存量节点 tokens 列为 NULL（M10 之前执行的行），按 0 导出
            attrs.put("gen_ai.usage.input_tokens",
                    node.getPromptTokens() != null ? node.getPromptTokens() : 0L);
            attrs.put("gen_ai.usage.output_tokens",
                    node.getCompletionTokens() != null ? node.getCompletionTokens() : 0L);
        }
        if (TraceCollector.TYPE_TOOL.equals(node.getTraceType())) {
            attrs.put("gen_ai.tool.name", node.getTraceTarget());
        }
        attrs.put("omnisynth.execution.id", node.getExecutionId());
        attrs.put("omnisynth.node.id", node.getNodeId());
        if (node.getTraceUserId() != null) {
            attrs.put("enduser.id", node.getTraceUserId());
        }
        if (node.getTraceTenantId() != null) {
            attrs.put("omnisynth.tenant.id", node.getTraceTenantId());
        }
        return attrs;
    }

    /**
     * 导出一条 span。
     *
     * <p>未开启或未配置端点时立即返回，不产生任何网络开销与线程开销；
     * 开启时把报文塞进队列由后台线程发送，调用方（执行线程）不会被网络阻塞。</p>
     */
    public void export(ExecutionNodeEntity node) {
        if (!exporting()) {
            return;
        }
        Map<String, Object> attrs = attributes(node);
        if (attrs.isEmpty()) {
            return;
        }
        String spanName = SPAN_PREFIX + attrs.get("gen_ai.operation.name");
        String payload = OtelSpanEncoder.encode(serviceName, spanName, attrs,
                node.getStartedAt(), node.getFinishedAt(), node.getId());
        if (!pending.offer(payload)) {
            long total = dropped.incrementAndGet();
            if (total == 1 || total % 100 == 0) {
                log.warn("OTel 上报队列已满，丢弃 span（累计 {} 条）：nodeId={}", total, node.getNodeId());
            }
        }
    }

    private Thread startWorker() {
        Thread thread = new Thread(this::drainLoop, "omni-otel-exporter");
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private void drainLoop() {
        while (running) {
            String payload;
            try {
                payload = pending.poll(500, java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
            if (payload == null) {
                continue;
            }
            send(payload);
        }
    }

    /** 单次上报；失败只计数并 debug 留痕，不重试（trace 丢失可接受，阻塞不可接受） */
    void send(String payload) {
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build();
        try {
            HttpResponse<Void> response = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                exported.incrementAndGet();
            } else {
                failed.incrementAndGet();
                log.debug("OTel 上报被拒绝：status={}", response.statusCode());
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            failed.incrementAndGet();
            log.debug("OTel 上报失败：{}", e.getMessage());
        }
    }

    /** 运行态快照，供健康检查与文档说明真实上报状态 */
    public Map<String, Object> status() {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("enabled", enabled);
        view.put("exporting", exporting());
        view.put("endpoint", endpoint == null ? "" : endpoint.toString());
        view.put("serviceName", serviceName);
        view.put("exported", exported.get());
        view.put("failed", failed.get());
        view.put("dropped", dropped.get());
        view.put("queued", pending.size());
        view.put("queueCapacity", queueCapacity);
        view.put("reason", !enabled ? "未开启（omnisynth.observe.otel-enabled=false）"
                : endpoint == null ? "未配置采集端点（omnisynth.observe.otel-endpoint 为空）" : "");
        return view;
    }

    @PreDestroy
    public void shutdown() {
        running = false;
        if (worker != null) {
            worker.interrupt();
        }
    }

    /** 等待队列清空，供测试与优雅停机使用 */
    boolean flush(Duration wait) {
        long deadline = System.nanoTime() + wait.toNanos();
        while (!pending.isEmpty() && System.nanoTime() < deadline) {
            try {
                Thread.sleep(20L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return pending.isEmpty();
    }

    /** 供测试直接取用编码结果 */
    String encodeFor(ExecutionNodeEntity node) {
        return OtelSpanEncoder.encode(serviceName, SPAN_PREFIX + OP_CHAT, attributes(node),
                node == null ? null : node.getStartedAt(), node == null ? null : node.getFinishedAt(),
                node == null ? null : node.getId());
    }

    /** 测试用：构造一个不启动后台线程的实例 */
    static OtelExporter detached(OmniProperties properties, String endpoint, String serviceName,
                                 long timeoutMillis, int capacity) {
        OtelExporter exporter = new OtelExporter(properties, endpoint, serviceName, timeoutMillis, capacity);
        exporter.running = false;
        return exporter;
    }

    static LocalDateTime now() {
        return LocalDateTime.now();
    }
}

package com.omnisynth.engine;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OTLP/HTTP 报文编码器（T-M10-06）。
 *
 * <p>OTLP JSON 的坑集中在三处，这里统一处理，避免调用方各写一遍：</p>
 * <ul>
 *   <li><b>64 位整数必须用字符串</b>：{@code timeUnixNano}、{@code asInt} 在 proto3 JSON
 *       映射中属于 int64，直接发数字会被多数 collector 判为解析错误；</li>
 *   <li><b>时间戳是纳秒</b>：Java 侧只有毫秒/秒精度，这里按「秒 × 1e9 + 纳秒」拼装；</li>
 *   <li><b>属性值带类型包装</b>：{@code {"stringValue":...}} / {@code {"intValue":"..."}}，
 *       不能直接发裸标量。</li>
 * </ul>
 *
 * <p>纯函数、无网络：便于单测逐字段比对，网络部分留给 {@link OtelExporter}。</p>
 */
public final class OtelSpanEncoder {

    /** instrumentation scope 名称，对应 OTel 的 InstrumentationScope */
    public static final String SCOPE_NAME = "com.omnisynth";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private OtelSpanEncoder() {
    }

    /**
     * 把一条 trace 属性集合编码为 OTLP ExportTraceServiceRequest。
     *
     * @param serviceName 资源服务名（一般取应用名）
     * @param spanName    span 名称，如 {@code gen_ai.chat}
     * @param attributes  GenAI 语义约定属性
     * @param startTime   开始时间，可为空（为空时用当前时间）
     * @param endTime     结束时间，可为空（为空时用当前时间）
     * @param spanId      8 字节 span id 的十六进制串，空则随机生成
     * @return OTLP JSON 报文字符串
     */
    public static String encode(String serviceName, String spanName, Map<String, Object> attributes,
                                LocalDateTime startTime, LocalDateTime endTime, String spanId) {
        long endNanos = toEpochNanos(endTime);
        long startNanos = startTime == null ? endNanos : Math.min(toEpochNanos(startTime), endNanos);

        Map<String, Object> span = new LinkedHashMap<>();
        span.put("traceId", traceIdOf(spanId));
        span.put("spanId", spanIdOf(spanId));
        span.put("name", spanName);
        span.put("kind", 1); // SPAN_KIND_INTERNAL
        span.put("startTimeUnixNano", Long.toString(startNanos));
        span.put("endTimeUnixNano", Long.toString(endNanos));
        span.put("attributes", attributesOf(attributes));
        span.put("status", Map.of("code", 0)); // STATUS_CODE_UNSET，异常在属性里体现

        Map<String, Object> scopeSpans = Map.of(
                "scope", Map.of("name", SCOPE_NAME, "version", "1.0.0"),
                "spans", List.of(span));
        Map<String, Object> resource = Map.of("attributes", attributesOf(Map.of(
                "service.name", serviceName == null || serviceName.isBlank() ? "omnisynth-server" : serviceName)));
        Map<String, Object> body = Map.of("resourceSpans", List.of(Map.of(
                "resource", resource,
                "scopeSpans", List.of(scopeSpans))));
        try {
            return MAPPER.writeValueAsString(body);
        } catch (Exception e) {
            throw new IllegalStateException("OTLP 报文序列化失败：" + e.getMessage(), e);
        }
    }

    /** 属性集合 → OTLP KeyValue 列表；null 值直接丢弃（OTel 不接受空值） */
    static List<Map<String, Object>> attributesOf(Map<String, Object> attributes) {
        if (attributes == null || attributes.isEmpty()) {
            return List.of();
        }
        return attributes.entrySet().stream()
                .filter(entry -> entry.getKey() != null && entry.getValue() != null)
                .map(entry -> Map.<String, Object>of("key", entry.getKey(), "value", anyValue(entry.getValue())))
                .toList();
    }

    private static Map<String, Object> anyValue(Object value) {
        if (value instanceof Integer || value instanceof Long) {
            return Map.of("intValue", String.valueOf(value));
        }
        if (value instanceof Boolean flag) {
            return Map.of("boolValue", flag);
        }
        return Map.of("stringValue", String.valueOf(value));
    }

    /** 本地时间 → epoch 纳秒 */
    static long toEpochNanos(LocalDateTime time) {
        LocalDateTime target = time == null ? LocalDateTime.now() : time;
        Instant instant = target.atZone(ZoneId.systemDefault()).toInstant();
        return instant.getEpochSecond() * 1_000_000_000L + instant.getNano();
    }

    /** trace id：OTLP 要求 16 字节；本平台按 span id 派生，保证同一 span 稳定可关联 */
    private static String traceIdOf(String spanId) {
        String base = spanId == null || spanId.isBlank() ? randomHex(16) : spanId;
        StringBuilder builder = new StringBuilder(base);
        while (builder.length() < 32) {
            builder.append(base);
        }
        return builder.substring(0, 32);
    }

    private static String spanIdOf(String spanId) {
        if (spanId == null || spanId.isBlank()) {
            return randomHex(16);
        }
        String normalized = spanId.replaceAll("[^0-9a-fA-F]", "");
        if (normalized.length() >= 16) {
            return normalized.substring(0, 16).toLowerCase();
        }
        StringBuilder builder = new StringBuilder(normalized);
        while (builder.length() < 16) {
            builder.append('0');
        }
        return builder.toString().toLowerCase();
    }

    private static String randomHex(int length) {
        byte[] bytes = new byte[length / 2];
        new java.security.SecureRandom().nextBytes(bytes);
        StringBuilder builder = new StringBuilder();
        for (byte b : bytes) {
            builder.append(String.format("%02x", b));
        }
        return builder.toString();
    }

    /** 供测试校验编码结果的 UTF-8 字节长度 */
    static int byteLength(String payload) {
        return payload.getBytes(StandardCharsets.UTF_8).length;
    }
}

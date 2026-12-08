package com.omnisynth.system;

import com.omnisynth.common.ApiResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * 前端监控事件接收与查询。
 *
 * <p>内存环形缓冲保留最近 500 条事件，供管理员在治理中心排查线上异常；
 * 生产环境可替换为接入 Sentry / OpenTelemetry，本接口保持兼容。</p>
 */
@RestController
@RequestMapping("/api/v1/system/monitor")
public class MonitorController {

    private static final int CAPACITY = 500;
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final ConcurrentLinkedDeque<MonitorEvent> events = new ConcurrentLinkedDeque<>();

    public record EventRequest(String type, String message, String url, String stack, String userAgent) {
    }

    public record MonitorEvent(String type, String message, String url, String stack,
                               String userAgent, String time) {
    }

    @PostMapping("/events")
    public ApiResult<Void> report(@RequestBody EventRequest request) {
        events.addFirst(new MonitorEvent(
                safe(request.type(), "error"),
                safe(request.message(), ""),
                safe(request.url(), ""),
                safe(request.stack(), ""),
                safe(request.userAgent(), ""),
                LocalDateTime.now().format(TIME_FMT)));
        while (events.size() > CAPACITY) {
            events.pollLast();
        }
        return ApiResult.ok();
    }

    @GetMapping("/events")
    public ApiResult<List<MonitorEvent>> list() {
        return ApiResult.ok(new ArrayList<>(events));
    }

    private String safe(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}

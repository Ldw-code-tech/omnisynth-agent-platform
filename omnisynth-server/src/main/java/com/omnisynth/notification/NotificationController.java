package com.omnisynth.notification;

import com.omnisynth.common.ApiResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 站内通知接口。
 */
@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationController {

    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @GetMapping
    public ApiResult<List<NotificationService.View>> list() {
        return ApiResult.ok(notificationService.listMine());
    }

    @GetMapping("/unread-count")
    public ApiResult<Map<String, Long>> unreadCount() {
        return ApiResult.ok(Map.of("count", notificationService.unreadCount()));
    }

    @PostMapping("/{id}/read")
    public ApiResult<Void> markRead(@PathVariable String id) {
        notificationService.markRead(id);
        return ApiResult.ok();
    }

    @PostMapping("/read-all")
    public ApiResult<Map<String, Integer>> markAllRead() {
        return ApiResult.ok(Map.of("updated", notificationService.markAllRead()));
    }
}

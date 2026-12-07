package com.omnisynth.operate;

import com.omnisynth.common.ApiResult;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 运营中心接口：公告与 SLA 指标。
 */
@RestController
@RequestMapping("/api/v1/operations")
public class OperateController {

    private final OperateService operateService;

    public OperateController(OperateService operateService) {
        this.operateService = operateService;
    }

    @GetMapping("/announcements")
    public ApiResult<List<OperateDtos.AnnouncementView>> listAnnouncements() {
        return ApiResult.ok(operateService.listAnnouncements());
    }

    @PostMapping("/announcements")
    public ApiResult<OperateDtos.AnnouncementView> createAnnouncement(
            @Valid @RequestBody OperateDtos.AnnouncementRequest request) {
        return ApiResult.ok(operateService.createAnnouncement(request));
    }

    @DeleteMapping("/announcements/{id}")
    public ApiResult<Void> deleteAnnouncement(@PathVariable String id) {
        operateService.deleteAnnouncement(id);
        return ApiResult.ok();
    }

    @GetMapping("/sla")
    public ApiResult<OperateDtos.SlaView> sla() {
        return ApiResult.ok(operateService.sla());
    }
}

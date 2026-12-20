package com.omnisynth.governance.gray;

import com.omnisynth.common.ApiResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 灰度治理接口（M15）。
 *
 * <p>路由都挂在 {@code /governance/gray} 下，与评测运营 {@code /eval} 同属 governance 域；
 * 前端页面也放在「评测运营」的同级菜单，避免把发布能力塞进创作页。</p>
 */
@RestController
@RequestMapping("/api/v1/governance/gray")
public class GrayController {

    private final GrayReleaseService releaseService;
    private final GrayObservationService observationService;
    private final GrayReleaseRouter router;

    public GrayController(GrayReleaseService releaseService, GrayObservationService observationService,
                          GrayReleaseRouter router) {
        this.releaseService = releaseService;
        this.observationService = observationService;
        this.router = router;
    }

    /** 放量列表：status 可筛「灰度中 / 已全量 / 已回滚」 */
    @GetMapping("/releases")
    public ApiResult<List<GrayDtos.ReleaseView>> releases(@RequestParam(required = false) String status) {
        return ApiResult.ok(releaseService.list(status));
    }

    /** 单对象放量策略详情（首次访问惰性初始化，存量对象也能正常展示） */
    @GetMapping("/releases/{targetType}/{targetId}")
    public ApiResult<GrayDtos.ReleaseView> detail(@PathVariable String targetType,
                                                 @PathVariable String targetId) {
        return ApiResult.ok(releaseService.detail(targetType, targetId));
    }

    /** 调档 / 改人群白名单 */
    @PutMapping("/releases/{targetType}/{targetId}")
    public ApiResult<GrayDtos.ReleaseView> adjust(@PathVariable String targetType, @PathVariable String targetId,
                                                 @RequestBody GrayDtos.ReleaseRequest request) {
        return ApiResult.ok(releaseService.adjust(targetType, targetId, request));
    }

    /** 一键全量：需填发布说明 */
    @PostMapping("/releases/{targetType}/{targetId}/full")
    public ApiResult<GrayDtos.ReleaseView> full(@PathVariable String targetType, @PathVariable String targetId,
                                               @RequestBody GrayDtos.ActionRequest request) {
        return ApiResult.ok(releaseService.fullRelease(targetType, targetId, request.reason()));
    }

    /** 一键回滚：比例归零、对象退回灰度中，需填原因 */
    @PostMapping("/releases/{targetType}/{targetId}/rollback")
    public ApiResult<GrayDtos.ReleaseView> rollback(@PathVariable String targetType, @PathVariable String targetId,
                                                   @RequestBody GrayDtos.ActionRequest request) {
        return ApiResult.ok(releaseService.rollback(targetType, targetId, request.reason()));
    }

    /** 放量变更流水：谁在什么时候把比例从多少调到多少 */
    @GetMapping("/releases/{targetType}/{targetId}/logs")
    public ApiResult<List<GrayDtos.LogView>> logs(@PathVariable String targetType,
                                                 @PathVariable String targetId) {
        return ApiResult.ok(releaseService.logs(targetType, targetId));
    }

    /** 灰度观测：灰度组 vs 基线组的成功率 / 耗时 / 成本 / 差评率 */
    @GetMapping("/releases/{targetType}/{targetId}/observation")
    public ApiResult<GrayDtos.ObservationView> observation(@PathVariable String targetType,
                                                          @PathVariable String targetId) {
        return ApiResult.ok(observationService.observe(targetType, targetId));
    }

    /** 路由判定试算：运维验证白名单与比例分流是否符合预期 */
    @GetMapping("/route")
    public ApiResult<GrayDtos.RouteDecision> route(@RequestParam String targetType,
                                                  @RequestParam String targetId,
                                                  @RequestParam(required = false) String actor) {
        return ApiResult.ok(router.route(targetType, targetId, actor));
    }
}

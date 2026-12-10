package com.omnisynth.developer;

import com.omnisynth.common.ApiResult;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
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
 * 开发者平台接口：应用、AppKey、安全扫描、计量账单。
 */
@RestController
@RequestMapping("/api/v1/developer")
public class DeveloperController {

    private final DeveloperService developerService;

    public DeveloperController(DeveloperService developerService) {
        this.developerService = developerService;
    }

    @GetMapping("/apps")
    public ApiResult<List<DeveloperDtos.AppView>> listApps(@RequestParam(required = false) String scope) {
        return ApiResult.ok(developerService.listApps(scope));
    }

    @PostMapping("/apps")
    public ApiResult<DeveloperDtos.AppView> createApp(@Valid @RequestBody DeveloperDtos.AppRequest request) {
        return ApiResult.ok(developerService.createApp(request));
    }

    /** 更新应用：局部更新（空值不修改），status 走状态流转校验，响应与列表项一致 */
    @PutMapping("/apps/{id}")
    public ApiResult<DeveloperDtos.AppView> updateApp(@PathVariable String id,
                                                      @Valid @RequestBody DeveloperDtos.AppUpdateRequest request) {
        return ApiResult.ok(developerService.updateApp(id, request));
    }

    @DeleteMapping("/apps/{id}")
    public ApiResult<Void> deleteApp(@PathVariable String id) {
        developerService.deleteApp(id);
        return ApiResult.ok();
    }

    @GetMapping("/apps/{id}/keys")
    public ApiResult<List<DeveloperDtos.KeyView>> listKeys(@PathVariable String id) {
        return ApiResult.ok(developerService.listKeys(id));
    }

    /** 创建 AppKey：secret 仅此一次返回 */
    @PostMapping("/apps/{id}/keys")
    public ApiResult<DeveloperDtos.KeyCreated> createKey(@PathVariable String id,
                                                         @RequestBody(required = false) DeveloperDtos.KeyRequest request) {
        return ApiResult.ok(developerService.createKey(id, request));
    }

    @DeleteMapping("/apps/{id}/keys/{keyId}")
    public ApiResult<Void> revokeKey(@PathVariable String id, @PathVariable String keyId) {
        developerService.revokeKey(id, keyId);
        return ApiResult.ok();
    }

    /** 应用安全体检 */
    @PostMapping("/apps/{id}/scan")
    public ApiResult<DeveloperDtos.ScanResult> scan(@PathVariable String id) {
        return ApiResult.ok(developerService.scan(id));
    }

    /** 月度账单与分润 */
    @GetMapping("/apps/{id}/billing")
    public ApiResult<DeveloperDtos.BillingView> billing(@PathVariable String id,
                                                        @RequestParam(required = false) String period) {
        return ApiResult.ok(developerService.billing(id, period));
    }

    /** AppKey 校验：供网关或联调工具验证密钥有效性 */
    @PostMapping("/verify")
    public ApiResult<Boolean> verify(@RequestBody VerifyRequest request) {
        developerService.verify(request.appKey());
        return ApiResult.ok(true);
    }

    public record VerifyRequest(String appKey) {
    }
}

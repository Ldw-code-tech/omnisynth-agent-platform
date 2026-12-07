package com.omnisynth.system;

import com.omnisynth.common.ApiResult;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 系统管理接口：用户、角色、权限点与租户。
 */
@RestController
@RequestMapping("/api/v1/system")
public class SystemController {

    private final SystemService systemService;

    public SystemController(SystemService systemService) {
        this.systemService = systemService;
    }

    /* ============================ 用户 ============================ */

    @GetMapping("/users")
    public ApiResult<List<SystemDtos.UserView>> listUsers() {
        return ApiResult.ok(systemService.listUsers());
    }

    @PostMapping("/users")
    public ApiResult<SystemDtos.UserView> createUser(@Valid @RequestBody SystemDtos.UserRequest request) {
        return ApiResult.ok(systemService.createUser(request));
    }

    @PutMapping("/users/{id}")
    public ApiResult<SystemDtos.UserView> updateUser(@PathVariable String id,
                                                     @Valid @RequestBody SystemDtos.UserRequest request) {
        return ApiResult.ok(systemService.updateUser(id, request));
    }

    @PostMapping("/users/{id}/status")
    public ApiResult<SystemDtos.UserView> updateUserStatus(@PathVariable String id,
                                                           @Valid @RequestBody SystemDtos.StatusRequest request) {
        return ApiResult.ok(systemService.updateUserStatus(id, request.status()));
    }

    @PostMapping("/users/{id}/password")
    public ApiResult<Void> resetPassword(@PathVariable String id,
                                         @Valid @RequestBody SystemDtos.ResetPasswordRequest request) {
        systemService.resetPassword(id, request.password());
        return ApiResult.ok();
    }

    @DeleteMapping("/users/{id}")
    public ApiResult<Void> deleteUser(@PathVariable String id) {
        systemService.deleteUser(id);
        return ApiResult.ok();
    }

    /* ============================ 角色 ============================ */

    @GetMapping("/roles")
    public ApiResult<List<SystemDtos.RoleView>> listRoles() {
        return ApiResult.ok(systemService.listRoles());
    }

    @PutMapping("/roles/{key}")
    public ApiResult<SystemDtos.RoleView> updateRole(@PathVariable String key,
                                                     @RequestBody SystemDtos.RoleUpdateRequest request) {
        return ApiResult.ok(systemService.updateRole(key, request));
    }

    /* ============================ 权限点 ============================ */

    @GetMapping("/permissions")
    public ApiResult<List<SystemDtos.PermissionView>> listPermissions() {
        return ApiResult.ok(systemService.listPermissions());
    }

    /* ============================ 租户 ============================ */

    @GetMapping("/tenants")
    public ApiResult<List<SystemDtos.TenantView>> listTenants() {
        return ApiResult.ok(systemService.listTenants());
    }

    @PostMapping("/tenants")
    public ApiResult<SystemDtos.TenantView> createTenant(@Valid @RequestBody SystemDtos.TenantRequest request) {
        return ApiResult.ok(systemService.createTenant(request));
    }

    @PutMapping("/tenants/{id}")
    public ApiResult<SystemDtos.TenantView> updateTenant(@PathVariable String id,
                                                         @Valid @RequestBody SystemDtos.TenantRequest request) {
        return ApiResult.ok(systemService.updateTenant(id, request));
    }

    @PostMapping("/tenants/{id}/status")
    public ApiResult<SystemDtos.TenantView> updateTenantStatus(@PathVariable String id,
                                                               @Valid @RequestBody SystemDtos.StatusRequest request) {
        return ApiResult.ok(systemService.updateTenantStatus(id, request.status()));
    }
}

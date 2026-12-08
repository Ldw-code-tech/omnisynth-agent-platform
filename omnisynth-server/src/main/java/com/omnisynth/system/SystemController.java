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

    @PostMapping("/roles")
    public ApiResult<SystemDtos.RoleView> createRole(@Valid @RequestBody SystemDtos.RoleCreateRequest request) {
        return ApiResult.ok(systemService.createRole(request));
    }

    @PutMapping("/roles/{key}")
    public ApiResult<SystemDtos.RoleView> updateRole(@PathVariable String key,
                                                     @RequestBody SystemDtos.RoleUpdateRequest request) {
        return ApiResult.ok(systemService.updateRole(key, request));
    }

    @DeleteMapping("/roles/{key}")
    public ApiResult<Void> deleteRole(@PathVariable String key) {
        systemService.deleteRole(key);
        return ApiResult.ok();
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

    /** 租户配额使用情况：席位、调用量与到期天数 */
    @GetMapping("/tenants/{id}/usage")
    public ApiResult<SystemDtos.TenantUsageView> tenantUsage(@PathVariable String id) {
        return ApiResult.ok(systemService.tenantUsage(id));
    }

    /** 调整租户调用配额 */
    @PostMapping("/tenants/{id}/quota")
    public ApiResult<SystemDtos.TenantUsageView> updateTenantQuota(
            @PathVariable String id, @RequestBody SystemDtos.QuotaRequest request) {
        return ApiResult.ok(systemService.updateTenantQuota(id,
                request.callQuota() == null ? 0 : request.callQuota()));
    }

    /* ============================ 部门 ============================ */

    @GetMapping("/departments/tree")
    public ApiResult<List<SystemDtos.DepartmentNode>> departmentTree() {
        return ApiResult.ok(systemService.departmentTree());
    }

    @PostMapping("/departments")
    public ApiResult<SystemDtos.DepartmentNode> createDepartment(
            @Valid @RequestBody SystemDtos.DepartmentRequest request) {
        return ApiResult.ok(systemService.createDepartment(request));
    }

    @PutMapping("/departments/{id}")
    public ApiResult<SystemDtos.DepartmentNode> updateDepartment(
            @PathVariable String id, @Valid @RequestBody SystemDtos.DepartmentRequest request) {
        return ApiResult.ok(systemService.updateDepartment(id, request));
    }

    @DeleteMapping("/departments/{id}")
    public ApiResult<Void> deleteDepartment(@PathVariable String id) {
        systemService.deleteDepartment(id);
        return ApiResult.ok();
    }

    /* ============================ 租户菜单配置 ============================ */

    /** 当前租户的菜单覆盖配置（排序/隐藏/删除/新增） */
    @GetMapping("/menus")
    public ApiResult<List<SystemDtos.MenuConfigView>> listMenus() {
        return ApiResult.ok(systemService.listMenus());
    }

    /** 首次配置静态菜单：不存在则按默认信息补一条配置，已存在则原样返回 */
    @PostMapping("/menus/ensure")
    public ApiResult<SystemDtos.MenuConfigView> ensureMenu(
            @Valid @RequestBody SystemDtos.MenuCreateRequest request) {
        return ApiResult.ok(systemService.ensureMenu(request));
    }

    @PostMapping("/menus")
    public ApiResult<SystemDtos.MenuConfigView> createMenu(
            @Valid @RequestBody SystemDtos.MenuCreateRequest request) {
        return ApiResult.ok(systemService.createMenu(request));
    }

    @PutMapping("/menus/{key}")
    public ApiResult<SystemDtos.MenuConfigView> updateMenu(
            @PathVariable String key, @Valid @RequestBody SystemDtos.MenuUpdateRequest request) {
        return ApiResult.ok(systemService.updateMenu(key, request));
    }

    @DeleteMapping("/menus/{key}")
    public ApiResult<Void> deleteMenu(@PathVariable String key) {
        systemService.deleteMenu(key);
        return ApiResult.ok();
    }

    /** 隐藏 / 显示菜单 */
    @PostMapping("/menus/{key}/hidden")
    public ApiResult<SystemDtos.MenuConfigView> toggleMenuHidden(
            @PathVariable String key, @Valid @RequestBody SystemDtos.MenuHiddenRequest request) {
        return ApiResult.ok(systemService.toggleHidden(key, request.hidden()));
    }

    /** 批量重排同级菜单 */
    @PostMapping("/menus/reorder")
    public ApiResult<List<SystemDtos.MenuConfigView>> reorderMenus(
            @RequestBody SystemDtos.MenuReorderRequest request) {
        return ApiResult.ok(systemService.reorderMenus(request));
    }

    /** 恢复默认菜单：清空当前租户全部配置 */
    @PostMapping("/menus/reset")
    public ApiResult<Void> resetMenus() {
        systemService.resetMenus();
        return ApiResult.ok();
    }

    /* ============================ 系统设置 ============================ */

    /** 读取平台设置：登录页与门户在登录前也需要品牌信息，匿名可读 */
    @GetMapping("/settings")
    public ApiResult<SystemDtos.SettingView> getSettings() {
        return ApiResult.ok(systemService.getSettings());
    }

    /** 更新平台设置：仅管理员可写 */
    @PutMapping("/settings")
    public ApiResult<SystemDtos.SettingView> updateSettings(@Valid @RequestBody SystemDtos.SettingRequest request) {
        return ApiResult.ok(systemService.updateSettings(request));
    }
}

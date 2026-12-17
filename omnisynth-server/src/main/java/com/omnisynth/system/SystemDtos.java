package com.omnisynth.system;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 系统管理接口的请求与响应模型（用户、角色、权限、租户）。
 */
public final class SystemDtos {

    private SystemDtos() {
    }

    public record UserView(
            String id,
            String name,
            String account,
            String department,
            String role,
            String status,
            String lastLogin,
            String tenantId,
            String avatar,
            String phone
    ) {
    }

    public record UserRequest(
            @NotBlank @Size(max = 40) String name,
            @NotBlank @Size(max = 60) String account,
            @Size(min = 6, max = 64) String password,
            @Size(max = 60) String department,
            @NotBlank String role,
            @Size(max = 10) String status,
            @Size(max = 40) String tenantId,
            String avatar,
            @Size(max = 20) String phone
    ) {
    }

    public record StatusRequest(@NotBlank String status) {
    }

    public record ResetPasswordRequest(@NotBlank @Size(min = 6, max = 64) String password) {
    }

    public record RoleView(
            String key,
            String name,
            String description,
            List<String> usage,
            List<String> manage,
            List<String> modules,
            List<String> permissions
    ) {
    }

    public record RoleCreateRequest(
            @NotBlank @Size(max = 30) String key,
            @NotBlank @Size(max = 40) String name,
            @Size(max = 200) String description,
            List<String> usage,
            List<String> manage,
            List<String> modules,
            List<String> permissions
    ) {
    }

    public record RoleUpdateRequest(
            @Size(max = 40) String name,
            @Size(max = 200) String description,
            List<String> usage,
            List<String> manage,
            List<String> modules,
            List<String> permissions
    ) {
    }

    public record PermissionView(String key, String name, String type, String module, String description) {
    }

    public record TenantView(
            String id,
            String name,
            String plan,
            int seats,
            int usedSeats,
            long calls,
            String status,
            String expireAt
    ) {
    }

    public record TenantRequest(
            @NotBlank @Size(max = 120) String name,
            @Size(max = 20) String plan,
            Integer seats,
            @Size(max = 12) String status,
            String expireAt
    ) {
    }

    /** 租户配额与到期情况 */
    public record TenantUsageView(String id, String name, int seats, int usedSeats, double seatRate,
                                  long calls, long callQuota, double callRate,
                                  String expireAt, long daysLeft, String status) {
    }

    /** 调整租户调用配额 */
    public record QuotaRequest(Long callQuota) {
    }

    /** 部门树节点 */
    public record DepartmentNode(String id, String name, String parentId, int sort,
                                 List<DepartmentNode> children) {
    }

    public record DepartmentRequest(
            @NotBlank @Size(max = 80) String name,
            String parentId,
            Integer sort
    ) {
    }

    /* ============================ 系统设置 ============================ */

    /** 平台级系统设置视图 */
    public record SettingView(
            String platformName,
            String platformSubtitle,
            String logo,
            String loginVisual,
            String loginSlogan,
            String footerText,
            String beianNo,
            String contactEmail,
            String updatedAt
    ) {
    }

    /** 系统设置更新请求：logo 与 loginVisual 为 data URI（前端已压缩），置空表示清除 */
    public record SettingRequest(
            @NotBlank @Size(max = 40) String platformName,
            @Size(max = 60) String platformSubtitle,
            String logo,
            String loginVisual,
            @Size(max = 200) String loginSlogan,
            @Size(max = 120) String footerText,
            @Size(max = 60) String beianNo,
            @Size(max = 80) String contactEmail
    ) {
    }

    /* ============================ 租户菜单配置 ============================ */

    /** 菜单配置视图：供管理页与侧栏读取 */
    public record MenuConfigView(
            String key,
            String parentKey,
            String title,
            String path,
            String icon,
            String module,
            boolean hidden,
            boolean deleted,
            boolean custom,
            int sortOrder
    ) {
    }

    /** 新增菜单：从现有页面选择，必填 key/title/path/module */
    public record MenuCreateRequest(
            @NotBlank @Size(max = 60) String key,
            @Size(max = 60) String parentKey,
            @NotBlank @Size(max = 60) String title,
            @NotBlank @Size(max = 160) String path,
            @Size(max = 40) String icon,
            @NotBlank @Size(max = 30) String module,
            int sortOrder
    ) {
    }

    /** 修改菜单显示名与图标；隐藏与排序走独立接口 */
    public record MenuUpdateRequest(
            @NotBlank @Size(max = 60) String title,
            @Size(max = 40) String icon
    ) {
    }

    /** 切换隐藏状态 */
    public record MenuHiddenRequest(boolean hidden) {
    }

    /** 批量排序条目 */
    public record MenuOrderItem(String key, int sortOrder) {
    }

    /** 批量重排：前端拖拽后一次性提交同级顺序 */
    public record MenuReorderRequest(List<MenuOrderItem> items) {
    }
}

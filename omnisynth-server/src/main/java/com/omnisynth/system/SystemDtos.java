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
            String tenantId
    ) {
    }

    public record UserRequest(
            @NotBlank @Size(max = 40) String name,
            @NotBlank @Size(max = 60) String account,
            @Size(min = 6, max = 64) String password,
            @Size(max = 60) String department,
            @NotBlank String role,
            @Size(max = 10) String status,
            @Size(max = 40) String tenantId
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
}

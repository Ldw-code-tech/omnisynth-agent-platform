package com.omnisynth.auth;

/**
 * 用户视图对象（对外不暴露密码哈希与盐值）。
 */
public record UserDto(
        String id,
        String name,
        String account,
        String role,
        String department,
        String status,
        String tenantId,
        String avatar,
        String phone
) {
    public static UserDto from(UserEntity entity) {
        return new UserDto(
                entity.getId(),
                entity.getName(),
                entity.getAccount(),
                entity.getRole(),
                entity.getDepartment(),
                entity.getStatus(),
                entity.getTenantId(),
                entity.getAvatar(),
                entity.getPhone());
    }
}

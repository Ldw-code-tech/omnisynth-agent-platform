package com.omnisynth.system;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.audit.AuditService;
import com.omnisynth.auth.PasswordHasher;
import com.omnisynth.auth.UserEntity;
import com.omnisynth.auth.UserRepository;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * 系统管理服务：账号、角色、权限点与租户。
 *
 * <p>所有写操作强制留痕；账号密码只保存 BCrypt 摘要，新建账号与重置密码
 * 都必须显式提供明文密码，服务端不会生成或回显默认密码。</p>
 */
@Service
public class SystemService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PermissionRepository permissionRepository;
    private final TenantRepository tenantRepository;
    private final PasswordHasher passwordHasher;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public SystemService(UserRepository userRepository, RoleRepository roleRepository,
                         PermissionRepository permissionRepository, TenantRepository tenantRepository,
                         PasswordHasher passwordHasher, AuditService auditService, ObjectMapper objectMapper) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.permissionRepository = permissionRepository;
        this.tenantRepository = tenantRepository;
        this.passwordHasher = passwordHasher;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    /* ============================================================
     * 用户
     * ============================================================ */

    @Transactional(readOnly = true)
    public List<SystemDtos.UserView> listUsers() {
        return userRepository.findAll().stream()
                .map(this::toUserView)
                .sorted((a, b) -> b.lastLogin().compareTo(a.lastLogin()))
                .toList();
    }

    @Transactional
    public SystemDtos.UserView createUser(SystemDtos.UserRequest request) {
        String account = request.account().trim();
        if (userRepository.existsByAccount(account)) {
            throw BizException.conflict("登录账号已存在：" + account);
        }
        if (request.password() == null || request.password().isBlank()) {
            throw BizException.badRequest("新建账号必须设置初始密码");
        }
        ensureRole(request.role());
        UserEntity entity = new UserEntity();
        entity.setId(Ids.next("u"));
        entity.setName(request.name().trim());
        entity.setAccount(account);
        entity.setSalt("");
        entity.setPasswordHash(passwordHasher.hash(request.password()));
        entity.setRole(request.role());
        entity.setDepartment(request.department());
        entity.setStatus(defaultIfBlank(request.status(), "启用"));
        entity.setTenantId(request.tenantId());
        entity.setCreatedAt(LocalDateTime.now());
        userRepository.save(entity);
        auditService.success("新建用户", entity.getName(), "用户", "账号 " + account);
        return toUserView(entity);
    }

    @Transactional
    public SystemDtos.UserView updateUser(String id, SystemDtos.UserRequest request) {
        UserEntity entity = requireUser(id);
        String account = request.account().trim();
        userRepository.findByAccount(account)
                .filter(other -> !other.getId().equals(id))
                .ifPresent(other -> {
                    throw BizException.conflict("登录账号已存在：" + account);
                });
        ensureRole(request.role());
        entity.setName(request.name().trim());
        entity.setAccount(account);
        entity.setRole(request.role());
        entity.setDepartment(request.department());
        entity.setStatus(defaultIfBlank(request.status(), entity.getStatus()));
        entity.setTenantId(request.tenantId());
        if (request.password() != null && !request.password().isBlank()) {
            entity.setSalt("");
            entity.setPasswordHash(passwordHasher.hash(request.password()));
        }
        userRepository.save(entity);
        auditService.success("更新用户", entity.getName(), "用户", "账号 " + account);
        return toUserView(entity);
    }

    @Transactional
    public SystemDtos.UserView updateUserStatus(String id, String status) {
        if (!List.of("启用", "禁用").contains(status)) {
            throw BizException.badRequest("不支持的账号状态：" + status);
        }
        UserEntity entity = requireUser(id);
        entity.setStatus(status);
        userRepository.save(entity);
        auditService.success("变更用户状态", entity.getName(), "用户", status);
        return toUserView(entity);
    }

    @Transactional
    public void resetPassword(String id, String password) {
        UserEntity entity = requireUser(id);
        entity.setSalt("");
        entity.setPasswordHash(passwordHasher.hash(password));
        userRepository.save(entity);
        auditService.success("重置用户密码", entity.getName(), "用户", "管理员重置密码");
    }

    @Transactional
    public void deleteUser(String id) {
        UserEntity entity = requireUser(id);
        userRepository.delete(entity);
        auditService.success("删除用户", entity.getName(), "用户", "删除账号 " + entity.getAccount());
    }

    /* ============================================================
     * 角色与权限点
     * ============================================================ */

    @Transactional(readOnly = true)
    public List<SystemDtos.RoleView> listRoles() {
        return roleRepository.findAllByOrderByBuiltinDescRoleKeyAsc().stream()
                .map(r -> new SystemDtos.RoleView(r.getRoleKey(), r.getName(), r.getDescription(),
                        readList(r.getUsageJson()), readList(r.getManageJson()),
                        readList(r.getModulesJson()), readList(r.getPermissionsJson())))
                .toList();
    }

    @Transactional
    public SystemDtos.RoleView updateRole(String roleKey, SystemDtos.RoleUpdateRequest request) {
        RoleEntity entity = roleRepository.findById(roleKey)
                .orElseThrow(() -> BizException.notFound("角色不存在：" + roleKey));
        if (request.name() != null && !request.name().isBlank()) {
            entity.setName(request.name().trim());
        }
        if (request.description() != null) {
            entity.setDescription(request.description().trim());
        }
        entity.setUsageJson(write(request.usage()));
        entity.setManageJson(write(request.manage()));
        entity.setModulesJson(write(request.modules()));
        entity.setPermissionsJson(write(request.permissions()));
        roleRepository.save(entity);
        auditService.success("更新角色权限", entity.getName(), "角色", roleKey);
        return new SystemDtos.RoleView(entity.getRoleKey(), entity.getName(), entity.getDescription(),
                readList(entity.getUsageJson()), readList(entity.getManageJson()),
                readList(entity.getModulesJson()), readList(entity.getPermissionsJson()));
    }

    @Transactional(readOnly = true)
    public List<SystemDtos.PermissionView> listPermissions() {
        return permissionRepository.findAllByOrderBySortAsc().stream()
                .map(p -> new SystemDtos.PermissionView(p.getPermissionKey(), p.getName(),
                        p.getType(), p.getModule(), p.getDescription()))
                .toList();
    }

    /* ============================================================
     * 租户
     * ============================================================ */

    @Transactional(readOnly = true)
    public List<SystemDtos.TenantView> listTenants() {
        return tenantRepository.findAllByOrderByCreatedAtAsc().stream().map(this::toTenantView).toList();
    }

    @Transactional
    public SystemDtos.TenantView createTenant(SystemDtos.TenantRequest request) {
        String name = request.name().trim();
        if (tenantRepository.existsByName(name)) {
            throw BizException.conflict("租户名称已存在：" + name);
        }
        TenantEntity entity = new TenantEntity();
        entity.setId(Ids.next("t"));
        entity.setName(name);
        entity.setPlan(defaultIfBlank(request.plan(), "标准版"));
        entity.setSeats(request.seats() == null ? 50 : Math.max(1, request.seats()));
        entity.setStatus(defaultIfBlank(request.status(), "正常"));
        entity.setExpireAt(parseDate(request.expireAt(), LocalDate.now().plusYears(1)));
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        tenantRepository.save(entity);
        auditService.success("新建租户", entity.getName(), "租户", entity.getPlan());
        return toTenantView(entity);
    }

    @Transactional
    public SystemDtos.TenantView updateTenant(String id, SystemDtos.TenantRequest request) {
        TenantEntity entity = requireTenant(id);
        String name = request.name().trim();
        tenantRepository.findAll().stream()
                .filter(other -> !other.getId().equals(id) && other.getName().equals(name))
                .findFirst()
                .ifPresent(other -> {
                    throw BizException.conflict("租户名称已存在：" + name);
                });
        entity.setName(name);
        entity.setPlan(defaultIfBlank(request.plan(), entity.getPlan()));
        if (request.seats() != null) {
            entity.setSeats(Math.max(1, request.seats()));
        }
        entity.setStatus(defaultIfBlank(request.status(), entity.getStatus()));
        entity.setExpireAt(parseDate(request.expireAt(), entity.getExpireAt()));
        entity.setUpdatedAt(LocalDateTime.now());
        tenantRepository.save(entity);
        auditService.success("更新租户", entity.getName(), "租户", entity.getPlan());
        return toTenantView(entity);
    }

    @Transactional
    public SystemDtos.TenantView updateTenantStatus(String id, String status) {
        if (!List.of("正常", "即将到期", "已停用").contains(status)) {
            throw BizException.badRequest("不支持的租户状态：" + status);
        }
        TenantEntity entity = requireTenant(id);
        entity.setStatus(status);
        entity.setUpdatedAt(LocalDateTime.now());
        tenantRepository.save(entity);
        auditService.success("变更租户状态", entity.getName(), "租户", status);
        return toTenantView(entity);
    }

    /* ============================================================
     * 内部工具
     * ============================================================ */

    private UserEntity requireUser(String id) {
        return userRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("用户不存在：" + id));
    }

    private TenantEntity requireTenant(String id) {
        return tenantRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("租户不存在：" + id));
    }

    private void ensureRole(String role) {
        if (role == null || role.isBlank()) {
            throw BizException.badRequest("必须指定用户角色");
        }
        if (!roleRepository.existsById(role)) {
            throw BizException.badRequest("角色不存在：" + role);
        }
    }

    private SystemDtos.UserView toUserView(UserEntity entity) {
        String lastLogin = entity.getLastLogin() == null ? "" : entity.getLastLogin().format(TIME_FMT);
        return new SystemDtos.UserView(entity.getId(), entity.getName(), entity.getAccount(),
                entity.getDepartment(), entity.getRole(), entity.getStatus(), lastLogin, entity.getTenantId());
    }

    private SystemDtos.TenantView toTenantView(TenantEntity entity) {
        return new SystemDtos.TenantView(entity.getId(), entity.getName(), entity.getPlan(),
                entity.getSeats(), entity.getUsedSeats(), entity.getCalls(), entity.getStatus(),
                entity.getExpireAt() == null ? "" : entity.getExpireAt().format(DATE_FMT));
    }

    private LocalDate parseDate(String value, LocalDate fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return LocalDate.parse(value.trim());
        } catch (Exception e) {
            throw BizException.badRequest("日期格式应为 yyyy-MM-dd：" + value);
        }
    }

    private List<String> readList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }

    private String write(List<String> values) {
        try {
            return objectMapper.writeValueAsString(values == null ? List.of() : values);
        } catch (Exception e) {
            return "[]";
        }
    }

    private String defaultIfBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    /** 供种子初始化判断使用 */
    public static String normalizeRole(String role) {
        return role == null ? "" : role.toLowerCase(Locale.ROOT);
    }
}

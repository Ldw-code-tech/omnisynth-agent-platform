package com.omnisynth.system;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.audit.AuditService;
import com.omnisynth.auth.PasswordHasher;
import com.omnisynth.auth.UserEntity;
import com.omnisynth.auth.UserRepository;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.common.TenantScope;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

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
    private final DepartmentRepository departmentRepository;
    private final SystemSettingRepository settingRepository;
    private final MenuConfigRepository menuConfigRepository;
    private final TenantScope tenantScope;
    private final PasswordHasher passwordHasher;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public SystemService(UserRepository userRepository, RoleRepository roleRepository,
                         PermissionRepository permissionRepository, TenantRepository tenantRepository,
                         DepartmentRepository departmentRepository, SystemSettingRepository settingRepository,
                         MenuConfigRepository menuConfigRepository, TenantScope tenantScope,
                         PasswordHasher passwordHasher, AuditService auditService, ObjectMapper objectMapper) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.permissionRepository = permissionRepository;
        this.tenantRepository = tenantRepository;
        this.departmentRepository = departmentRepository;
        this.settingRepository = settingRepository;
        this.menuConfigRepository = menuConfigRepository;
        this.tenantScope = tenantScope;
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
        entity.setAvatar(request.avatar());
        entity.setPhone(request.phone() == null ? null : request.phone().trim());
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
        entity.setAvatar(request.avatar());
        entity.setPhone(request.phone() == null ? null : request.phone().trim());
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
        // 禁止删除当前登录账号，避免管理员误删自己导致无法登录
        String actor = com.omnisynth.common.ActorContext.get();
        if (entity.getName().equals(actor) || entity.getAccount().equals(actor)) {
            throw new BizException(403, "不能删除当前登录账号");
        }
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

    /** 新建自定义角色：内置五类角色之外允许扩展，key 全局唯一 */
    @Transactional
    public SystemDtos.RoleView createRole(SystemDtos.RoleCreateRequest request) {
        String key = request.key().trim().toLowerCase(java.util.Locale.ROOT);
        if (!key.matches("^[a-z][a-z0-9_]{2,29}$")) {
            throw BizException.badRequest("角色标识需以字母开头，3-30 位小写字母、数字或下划线");
        }
        if (roleRepository.existsById(key)) {
            throw BizException.conflict("角色标识已存在：" + key);
        }
        RoleEntity entity = new RoleEntity();
        entity.setRoleKey(key);
        entity.setName(request.name().trim());
        entity.setDescription(request.description() == null ? "自定义角色" : request.description().trim());
        entity.setUsageJson(write(request.usage() == null ? List.of() : request.usage()));
        entity.setManageJson(write(request.manage() == null ? List.of() : request.manage()));
        entity.setModulesJson(write(request.modules() == null ? List.of("home") : request.modules()));
        entity.setPermissionsJson(write(request.permissions() == null
                ? List.of("menu:home") : request.permissions()));
        entity.setBuiltin(false);
        roleRepository.save(entity);
        auditService.success("新建角色", entity.getName(), "角色", key);
        return new SystemDtos.RoleView(entity.getRoleKey(), entity.getName(), entity.getDescription(),
                readList(entity.getUsageJson()), readList(entity.getManageJson()),
                readList(entity.getModulesJson()), readList(entity.getPermissionsJson()));
    }

    /** 删除自定义角色：内置角色与仍有成员的角色不允许删除 */
    @Transactional
    public void deleteRole(String roleKey) {
        RoleEntity entity = roleRepository.findById(roleKey)
                .orElseThrow(() -> BizException.notFound("角色不存在：" + roleKey));
        if (entity.isBuiltin()) {
            throw new BizException(403, "内置角色不允许删除");
        }
        boolean inUse = userRepository.findAll().stream().anyMatch(u -> roleKey.equals(u.getRole()));
        if (inUse) {
            throw BizException.conflict("仍有用户属于该角色，请先调整成员后再删除");
        }
        roleRepository.delete(entity);
        auditService.success("删除角色", entity.getName(), "角色", roleKey);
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
     * 部门树
     * ============================================================ */

    @Transactional(readOnly = true)
    public List<SystemDtos.DepartmentNode> departmentTree() {
        List<DepartmentEntity> rows = departmentRepository.findAllByOrderBySortAsc();
        Map<String, List<DepartmentEntity>> grouped = new java.util.LinkedHashMap<>();
        for (DepartmentEntity row : rows) {
            grouped.computeIfAbsent(row.getParentId() == null ? "" : row.getParentId(),
                    key -> new java.util.ArrayList<>()).add(row);
        }
        return buildDepartmentNodes(grouped, "");
    }

    private List<SystemDtos.DepartmentNode> buildDepartmentNodes(
            Map<String, List<DepartmentEntity>> grouped, String parentId) {
        return grouped.getOrDefault(parentId, List.of()).stream()
                .map(row -> new SystemDtos.DepartmentNode(row.getId(), row.getName(), row.getParentId(),
                        row.getSort(), buildDepartmentNodes(grouped, row.getId())))
                .toList();
    }

    @Transactional
    public SystemDtos.DepartmentNode createDepartment(SystemDtos.DepartmentRequest request) {
        if (request.parentId() != null && !request.parentId().isBlank()
                && !departmentRepository.existsById(request.parentId())) {
            throw BizException.badRequest("上级部门不存在：" + request.parentId());
        }
        DepartmentEntity entity = new DepartmentEntity();
        entity.setId(Ids.next("dept"));
        entity.setName(request.name().trim());
        entity.setParentId(request.parentId() == null || request.parentId().isBlank()
                ? null : request.parentId().trim());
        entity.setSort(request.sort() == null ? 0 : request.sort());
        entity.setCreatedAt(LocalDateTime.now());
        departmentRepository.save(entity);
        auditService.success("新建部门", entity.getName(), "部门", entity.getId());
        return new SystemDtos.DepartmentNode(entity.getId(), entity.getName(), entity.getParentId(),
                entity.getSort(), List.of());
    }

    @Transactional
    public SystemDtos.DepartmentNode updateDepartment(String id, SystemDtos.DepartmentRequest request) {
        DepartmentEntity entity = departmentRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("部门不存在：" + id));
        if (id.equals(request.parentId())) {
            throw BizException.badRequest("上级部门不能是自身");
        }
        entity.setName(request.name().trim());
        entity.setParentId(request.parentId() == null || request.parentId().isBlank()
                ? null : request.parentId().trim());
        if (request.sort() != null) {
            entity.setSort(request.sort());
        }
        departmentRepository.save(entity);
        auditService.success("更新部门", entity.getName(), "部门", entity.getId());
        return new SystemDtos.DepartmentNode(entity.getId(), entity.getName(), entity.getParentId(),
                entity.getSort(), List.of());
    }

    @Transactional
    public void deleteDepartment(String id) {
        DepartmentEntity entity = departmentRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("部门不存在：" + id));
        if (departmentRepository.existsByParentId(id)) {
            throw BizException.conflict("请先删除下级部门");
        }
        boolean inUse = userRepository.findAll().stream()
                .anyMatch(user -> entity.getName().equals(user.getDepartment()));
        if (inUse) {
            throw BizException.conflict("仍有用户归属该部门，请先调整成员");
        }
        departmentRepository.delete(entity);
        auditService.success("删除部门", entity.getName(), "部门", id);
    }

    /* ============================================================
     * 租户配额
     * ============================================================ */

    /** 租户配额使用情况：席位、调用量与到期天数 */
    @Transactional(readOnly = true)
    public SystemDtos.TenantUsageView tenantUsage(String id) {
        TenantEntity entity = requireTenant(id);
        int seats = Math.max(0, entity.getSeats());
        double seatRate = seats == 0 ? 0
                : Math.round(entity.getUsedSeats() * 1000.0 / seats) / 10.0;
        long quota = entity.getCallQuota() > 0 ? entity.getCallQuota() : (long) seats * 10000;
        double callRate = quota <= 0 ? 0
                : Math.round(entity.getCalls() * 1000.0 / quota) / 10.0;
        long daysLeft = entity.getExpireAt() == null ? -1
                : java.time.temporal.ChronoUnit.DAYS.between(LocalDate.now(), entity.getExpireAt());
        return new SystemDtos.TenantUsageView(entity.getId(), entity.getName(), seats,
                entity.getUsedSeats(), seatRate, entity.getCalls(), quota, callRate,
                entity.getExpireAt() == null ? "" : entity.getExpireAt().format(DATE_FMT),
                daysLeft, entity.getStatus());
    }

    @Transactional
    public SystemDtos.TenantUsageView updateTenantQuota(String id, long callQuota) {
        TenantEntity entity = requireTenant(id);
        if (callQuota < 0) {
            throw BizException.badRequest("调用配额不能为负数");
        }
        entity.setCallQuota(callQuota);
        entity.setUpdatedAt(LocalDateTime.now());
        tenantRepository.save(entity);
        auditService.success("调整租户配额", entity.getName(), "租户", String.valueOf(callQuota));
        return tenantUsage(id);
    }

    /* ============================================================
     * 系统设置（平台品牌与合规配置，单行表）
     * ============================================================ */

    @Transactional(readOnly = true)
    public SystemDtos.SettingView getSettings() {
        return toSettingView(requireSettings());
    }

    @Transactional
    public SystemDtos.SettingView updateSettings(SystemDtos.SettingRequest request) {
        SystemSettingEntity entity = requireSettings();
        String name = request.platformName().trim();
        entity.setPlatformName(name);
        entity.setPlatformSubtitle(trimToNull(request.platformSubtitle()));
        entity.setLogo(trimToNull(request.logo()));
        entity.setLoginVisual(trimToNull(request.loginVisual()));
        entity.setLoginSlogan(trimToNull(request.loginSlogan()));
        entity.setFooterText(trimToNull(request.footerText()));
        entity.setBeianNo(trimToNull(request.beianNo()));
        entity.setContactEmail(trimToNull(request.contactEmail()));
        entity.setUpdatedAt(LocalDateTime.now());
        settingRepository.save(entity);
        auditService.success("更新系统设置", name, "系统设置", "平台名称 " + name);
        return toSettingView(entity);
    }

    /* ============================================================
     * 租户菜单配置
     * ============================================================ */

    @Transactional(readOnly = true)
    public List<SystemDtos.MenuConfigView> listMenus() {
        String tenantId = tenantScope.currentTenantId();
        return menuConfigRepository.findAllByTenantIdOrderBySortOrderAsc(tenantId).stream()
                .filter(entity -> !entity.isDeleted())
                .map(this::toMenuView)
                .toList();
    }

    /** 新增菜单：从现有页面选择，租户内菜单键唯一 */
    @Transactional
    public SystemDtos.MenuConfigView createMenu(SystemDtos.MenuCreateRequest request) {
        return createMenuInternal(request, true);
    }

    /** 建配置：custom=true 为租户自定义菜单，false 为静态菜单的覆盖配置 */
    private SystemDtos.MenuConfigView createMenuInternal(SystemDtos.MenuCreateRequest request, boolean custom) {
        String tenantId = tenantScope.currentTenantId();
        String key = request.key().trim();
        if (menuConfigRepository.findByTenantIdAndMenuKey(tenantId, key).isPresent()) {
            throw new BizException(400, "菜单已存在：" + key);
        }
        MenuConfigEntity entity = new MenuConfigEntity();
        entity.setId(Ids.next("menu"));
        entity.setTenantId(tenantId);
        entity.setMenuKey(key);
        entity.setParentKey(trimToNull(request.parentKey()));
        entity.setTitle(request.title().trim());
        entity.setPath(request.path().trim());
        entity.setIcon(trimToNull(request.icon()));
        entity.setModule(request.module().trim());
        entity.setSortOrder(request.sortOrder());
        entity.setHidden(false);
        entity.setDeleted(false);
        entity.setCustom(custom);
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        menuConfigRepository.save(entity);
        auditService.success("新增菜单", key, "菜单管理", "租户 " + tenantId + " 新增菜单 " + entity.getTitle());
        return toMenuView(entity);
    }

    @Transactional
    public SystemDtos.MenuConfigView updateMenu(String key, SystemDtos.MenuUpdateRequest request) {
        MenuConfigEntity entity = requireMenu(key);
        entity.setTitle(request.title().trim());
        entity.setIcon(trimToNull(request.icon()));
        entity.setUpdatedAt(LocalDateTime.now());
        menuConfigRepository.save(entity);
        auditService.success("修改菜单", key, "菜单管理", "菜单改名 " + entity.getTitle());
        return toMenuView(entity);
    }

    /** 删除菜单：自定义项物理删除，静态项配置软删除（前端仍按静态目录恢复默认） */
    @Transactional
    public void deleteMenu(String key) {
        MenuConfigEntity entity = requireMenu(key);
        if (entity.isCustom()) {
            menuConfigRepository.delete(entity);
        } else {
            entity.setDeleted(true);
            entity.setUpdatedAt(LocalDateTime.now());
            menuConfigRepository.save(entity);
        }
        auditService.success("删除菜单", key, "菜单管理", "租户 " + entity.getTenantId() + " 删除菜单 " + entity.getTitle());
    }

    /** 切换隐藏：隐藏项仍保留配置，可随时恢复显示 */
    @Transactional
    public SystemDtos.MenuConfigView toggleHidden(String key, boolean hidden) {
        MenuConfigEntity entity = requireMenu(key);
        entity.setHidden(hidden);
        entity.setUpdatedAt(LocalDateTime.now());
        menuConfigRepository.save(entity);
        auditService.success(hidden ? "隐藏菜单" : "显示菜单", key, "菜单管理",
                "菜单 " + entity.getTitle() + (hidden ? " 已隐藏" : " 已显示"));
        return toMenuView(entity);
    }

    /** 批量重排：按提交的 key 顺序覆盖 sortOrder，未提交的条目保持原值 */
    @Transactional
    public List<SystemDtos.MenuConfigView> reorderMenus(SystemDtos.MenuReorderRequest request) {
        String tenantId = tenantScope.currentTenantId();
        if (request.items() != null) {
            for (SystemDtos.MenuOrderItem item : request.items()) {
                menuConfigRepository.findByTenantIdAndMenuKey(tenantId, item.key())
                        .ifPresent(entity -> {
                            entity.setSortOrder(item.sortOrder());
                            entity.setUpdatedAt(LocalDateTime.now());
                            menuConfigRepository.save(entity);
                        });
            }
        }
        auditService.success("调整菜单顺序", "menus", "菜单管理", "租户 " + tenantId + " 重排菜单");
        return listMenus();
    }

    /** 恢复默认：清空当前租户全部菜单配置，侧栏回到静态目录 */
    @Transactional
    public void resetMenus() {
        String tenantId = tenantScope.currentTenantId();
        menuConfigRepository.deleteAll(menuConfigRepository.findAllByTenantIdOrderBySortOrderAsc(tenantId));
        auditService.success("恢复默认菜单", "menus", "菜单管理", "租户 " + tenantId + " 恢复默认菜单");
    }

    /** 读取配置：不存在时为静态菜单补一条默认配置，便于管理页直接排序/隐藏 */
    @Transactional
    public SystemDtos.MenuConfigView ensureMenu(SystemDtos.MenuCreateRequest request) {
        String tenantId = tenantScope.currentTenantId();
        String key = request.key().trim();
        return menuConfigRepository.findByTenantIdAndMenuKey(tenantId, key)
                .map(this::toMenuView)
                .orElseGet(() -> createMenuInternal(request, false));
    }

    private MenuConfigEntity requireMenu(String key) {
        String tenantId = tenantScope.currentTenantId();
        return menuConfigRepository.findByTenantIdAndMenuKey(tenantId, key)
                .orElseThrow(() -> new BizException(404, "菜单不存在：" + key));
    }

    private SystemDtos.MenuConfigView toMenuView(MenuConfigEntity entity) {
        return new SystemDtos.MenuConfigView(entity.getMenuKey(), entity.getParentKey(), entity.getTitle(),
                entity.getPath(), entity.getIcon(), entity.getModule(), entity.isHidden(), entity.isDeleted(),
                entity.isCustom(), entity.getSortOrder());
    }

    /** 读取单行配置；首次访问时用内置默认值初始化，保证接口永远可用 */
    private SystemSettingEntity requireSettings() {
        return settingRepository.findById("global").orElseGet(() -> {
            SystemSettingEntity entity = new SystemSettingEntity();
            entity.setId("global");
            entity.setUpdatedAt(LocalDateTime.now());
            return settingRepository.save(entity);
        });
    }

    private SystemDtos.SettingView toSettingView(SystemSettingEntity entity) {
        return new SystemDtos.SettingView(entity.getPlatformName(), entity.getPlatformSubtitle(),
                entity.getLogo(), entity.getLoginVisual(), entity.getLoginSlogan(), entity.getFooterText(),
                entity.getBeianNo(), entity.getContactEmail(),
                entity.getUpdatedAt() == null ? "" : entity.getUpdatedAt().format(TIME_FMT));
    }

    private String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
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
                entity.getDepartment(), entity.getRole(), entity.getStatus(), lastLogin, entity.getTenantId(),
                entity.getAvatar(), entity.getPhone());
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

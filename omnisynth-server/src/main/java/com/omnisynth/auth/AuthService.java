package com.omnisynth.auth;

import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.system.TenantEntity;
import com.omnisynth.system.TenantRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 认证服务。
 *
 * <p>负责账号密码校验、JWT 签发与当前用户查询。密码使用 BCrypt 校验，
 * 历史 SHA-256 摘要在登录成功后自动升级，保证存量账号平滑迁移。</p>
 */
@Service
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordHasher passwordHasher;
    private final JwtService jwtService;
    private final TenantRepository tenantRepository;

    public AuthService(UserRepository userRepository, PasswordHasher passwordHasher, JwtService jwtService,
                       TenantRepository tenantRepository) {
        this.userRepository = userRepository;
        this.passwordHasher = passwordHasher;
        this.jwtService = jwtService;
        this.tenantRepository = tenantRepository;
    }

    /**
     * 账号密码登录。
     *
     * <p>错误提示统一为「账号或密码错误」，不区分账号不存在与密码错误，避免账号枚举。</p>
     */
    @Transactional
    public LoginResult login(String account, String password) {
        UserEntity user = userRepository.findByAccount(account == null ? "" : account.trim())
                .orElseThrow(() -> new BizException(401, "账号或密码错误"));
        if (!"启用".equals(user.getStatus())) {
            throw new BizException(403, "账号已停用，请联系超级管理员");
        }
        // 租户级准入：租户被删除或停用（到期自动停用 / 管理员手动停用）时拒绝登录；
        // 状态口径与系统管理一致，「正常 / 即将到期」视为可用。平台级账号（无租户）不受限。
        if (user.getTenantId() != null && !user.getTenantId().isBlank()) {
            TenantEntity tenant = tenantRepository.findById(user.getTenantId()).orElse(null);
            if (tenant == null || "已停用".equals(tenant.getStatus())) {
                throw new BizException(403, "所属租户已停用，请联系管理员");
            }
        }
        if (!passwordHasher.matches(user.getSalt(), password, user.getPasswordHash())) {
            throw new BizException(401, "账号或密码错误");
        }
        // 历史摘要登录成功后升级为 BCrypt，逐步淘汰弱哈希
        if (passwordHasher.isLegacy(user.getPasswordHash())) {
            user.setPasswordHash(passwordHasher.hash(password));
            user.setSalt("");
        }
        user.setLastLogin(LocalDateTime.now());
        userRepository.save(user);

        JwtService.Issued issued = jwtService.issue(user);
        JwtService.Session session = jwtService.parse(issued.token())
                .orElseThrow(() -> new IllegalStateException("令牌签发失败"));
        return new LoginResult(issued.token(), session, UserDto.from(user));
    }

    /**
     * 开发者自助注册。
     *
     * <p>注册即开通开发者角色账号，可创建应用与申请 AppKey；管理员账号仍需后台开通。</p>
     */
    @Transactional
    public LoginResult registerSelf(String name, String account, String password, String department) {
        String loginAccount = account == null ? "" : account.trim().toLowerCase(java.util.Locale.ROOT);
        if (!loginAccount.matches("^[a-z0-9][a-z0-9_.-]{3,59}$")) {
            throw BizException.badRequest("账号需为 4-60 位小写字母、数字、点、下划线或中划线");
        }
        if (name == null || name.trim().length() < 2) {
            throw BizException.badRequest("姓名至少 2 个字符");
        }
        if (password == null || password.length() < 8) {
            throw BizException.badRequest("密码至少 8 位");
        }
        if (userRepository.findByAccount(loginAccount).isPresent()) {
            throw BizException.conflict("账号已存在：" + loginAccount);
        }
        UserEntity user = new UserEntity();
        user.setId(Ids.next("u"));
        user.setName(name.trim());
        user.setAccount(loginAccount);
        user.setPasswordHash(passwordHasher.hash(password));
        user.setSalt("");
        user.setRole("developer");
        user.setDepartment(department == null || department.isBlank() ? "开发者" : department.trim());
        user.setStatus("启用");
        user.setTenantId("t-1");
        user.setCreatedAt(LocalDateTime.now());
        user.setLastLogin(LocalDateTime.now());
        userRepository.save(user);
        JwtService.Issued issued = jwtService.issue(user);
        JwtService.Session session = jwtService.parse(issued.token())
                .orElseThrow(() -> new IllegalStateException("令牌签发失败"));
        return new LoginResult(issued.token(), session, UserDto.from(user));
    }

    /** 为已校验的外部身份（SSO）签发令牌 */
    public JwtService.Issued issueFor(UserEntity user) {
        return jwtService.issue(user);
    }

    /** 解析签发后的令牌，供 SSO 回调返回会话信息 */
    public JwtService.Session parseSession(String token) {
        return jwtService.parse(token)
                .orElseThrow(() -> new IllegalStateException("令牌签发失败"));
    }

    /** 按登录态读取用户，用于 /auth/me 刷新页面后恢复身份 */
    public UserDto currentUser(String userId) {
        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> new BizException(401, "用户不存在或已被删除"));
        return UserDto.from(user);
    }

    /** 更新用户资料（姓名、手机号）：姓名 2-40 字必填，手机号选填但填了必须是大陆手机号格式 */
    @Transactional
    public UserDto updateProfile(String userId, String name, String phone) {
        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> new BizException(401, "用户不存在或已被删除"));
        String trimmedName = name == null ? "" : name.trim();
        if (trimmedName.length() < 2 || trimmedName.length() > 40) {
            throw BizException.badRequest("姓名需为 2-40 个字符");
        }
        String trimmedPhone = phone == null ? "" : phone.trim();
        if (!trimmedPhone.isEmpty() && !trimmedPhone.matches("^1[3-9]\\d{9}$")) {
            throw BizException.badRequest("手机号格式不正确");
        }
        user.setName(trimmedName);
        user.setPhone(trimmedPhone.isEmpty() ? null : trimmedPhone);
        userRepository.save(user);
        return UserDto.from(user);
    }

    /** 更新用户头像（入参已由控制器做格式与大小校验；传空清除头像） */
    @Transactional
    public UserDto updateAvatar(String userId, String avatar) {
        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> new BizException(401, "用户不存在或已被删除"));
        user.setAvatar(avatar);
        userRepository.save(user);
        return UserDto.from(user);
    }

    /** 签发结果：Token 明文 + 会话信息 + 用户视图 */
    public record LoginResult(String token, JwtService.Session session, UserDto user) {
    }
}

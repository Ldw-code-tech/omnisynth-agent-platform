package com.omnisynth.auth;

import com.omnisynth.common.BizException;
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

    public AuthService(UserRepository userRepository, PasswordHasher passwordHasher, JwtService jwtService) {
        this.userRepository = userRepository;
        this.passwordHasher = passwordHasher;
        this.jwtService = jwtService;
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

    /** 按登录态读取用户，用于 /auth/me 刷新页面后恢复身份 */
    public UserDto currentUser(String userId) {
        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> new BizException(401, "用户不存在或已被删除"));
        return UserDto.from(user);
    }

    /** 签发结果：Token 明文 + 会话信息 + 用户视图 */
    public record LoginResult(String token, JwtService.Session session, UserDto user) {
    }
}

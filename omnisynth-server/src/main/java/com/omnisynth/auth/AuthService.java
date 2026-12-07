package com.omnisynth.auth;

import com.omnisynth.common.BizException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * 认证服务。
 *
 * <p>负责账号密码校验、令牌签发与当前用户查询。生产环境将替换为
 * Keycloak OIDC 登录（P2-E），本服务保留为本地开发与应急账号通道。</p>
 */
@Service
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordHasher passwordHasher;
    private final TokenStore tokenStore;

    public AuthService(UserRepository userRepository, PasswordHasher passwordHasher, TokenStore tokenStore) {
        this.userRepository = userRepository;
        this.passwordHasher = passwordHasher;
        this.tokenStore = tokenStore;
    }

    /**
     * 账号密码登录。
     *
     * <p>错误提示统一为「账号或密码错误」，不区分账号不存在与密码错误，避免账号枚举。</p>
     */
    public LoginResult login(String account, String password) {
        UserEntity user = userRepository.findByAccount(account == null ? "" : account.trim())
                .orElseThrow(() -> new BizException(401, "账号或密码错误"));
        if (!"启用".equals(user.getStatus())) {
            throw new BizException(403, "账号已停用，请联系超级管理员");
        }
        if (!passwordHasher.matches(user.getSalt(), password, user.getPasswordHash())) {
            throw new BizException(401, "账号或密码错误");
        }
        user.setLastLogin(LocalDateTime.now());
        userRepository.save(user);
        String token = tokenStore.issue(user);
        TokenStore.Session session = tokenStore.resolve(token)
                .orElseThrow(() -> new IllegalStateException("令牌签发失败"));
        return new LoginResult(token, session, UserDto.from(user));
    }

    /** 按登录态读取用户，用于 /auth/me 刷新页面后恢复身份 */
    public UserDto currentUser(String userId) {
        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> new BizException(401, "用户不存在或已被删除"));
        return UserDto.from(user);
    }

    /** 签发结果：Token 明文 + 会话信息 + 用户视图 */
    public record LoginResult(String token, TokenStore.Session session, UserDto user) {
    }
}

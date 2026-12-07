package com.omnisynth.auth;

import com.omnisynth.common.ApiResult;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.format.DateTimeFormatter;
import java.util.Map;

/**
 * 认证接口。
 *
 * <p>二期前端保留既有 Mock 登录作为演示兜底，同时在设置「对接后端」后
 * 可直接切换为本接口，实现真实账号体系。</p>
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;
    private final TokenStore tokenStore;

    public AuthController(AuthService authService, TokenStore tokenStore) {
        this.authService = authService;
        this.tokenStore = tokenStore;
    }

    /** 登录请求体 */
    public record LoginRequest(@NotBlank String account, @NotBlank String password) {
    }

    /** 登录响应体：token 用于后续请求头，expiresAt 便于前端做续期提示 */
    public record LoginResponse(String token, String expiresAt, UserDto user) {
    }

    @PostMapping("/login")
    public ApiResult<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        AuthService.LoginResult result = authService.login(request.account(), request.password());
        String expiresAt = result.session().expiresAt()
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        return ApiResult.ok(new LoginResponse(result.token(), expiresAt, result.user()));
    }

    /**
     * 当前登录人信息。
     *
     * <p>开发态未开启鉴权时返回演示账号，便于前端在无 Token 情况下仍可展示身份。</p>
     */
    @GetMapping("/me")
    public ApiResult<UserDto> me(HttpServletRequest request) {
        String userId = (String) request.getAttribute("omni.userId");
        if (userId == null) {
            return ApiResult.ok(new UserDto("u-2", "王主任", "wangzhuren", "developer", "办公室", "启用", "t-1"));
        }
        return ApiResult.ok(authService.currentUser(userId));
    }

    /** 退出登录：主动失效当前 Token（无状态环境下前端清除本地 Token 即可） */
    @PostMapping("/logout")
    public ApiResult<Map<String, String>> logout(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            tokenStore.revoke(header.substring(7).trim());
        }
        return ApiResult.ok(Map.of("message", "已退出登录"));
    }

    /** 健康探针：供前端判断后端是否可用，不做鉴权 */
    @GetMapping("/health")
    public ApiResult<Map<String, String>> health() {
        return ApiResult.ok(Map.of("status", "UP", "service", "omnisynth-server"));
    }
}

package com.omnisynth.auth;

import com.omnisynth.common.ApiResult;
import com.omnisynth.common.BizException;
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
 * <p>登录成功后返回 JWT，前端在后续请求头携带 {@code Authorization: Bearer <token>}；
 * SSE 场景 EventSource 无法自定义请求头，允许通过 {@code ?token=} 传入。</p>
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;
    private final JwtService jwtService;
    private final TokenStore tokenStore;

    public AuthController(AuthService authService, JwtService jwtService, TokenStore tokenStore) {
        this.authService = authService;
        this.jwtService = jwtService;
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
     * <p>优先使用鉴权过滤器解析出的用户 ID；开发态关闭过滤器时回退解析 Bearer Token，
     * 未携带有效令牌一律返回 401，不再返回演示账号。</p>
     */
    @GetMapping("/me")
    public ApiResult<UserDto> me(HttpServletRequest request) {
        String userId = (String) request.getAttribute("omni.userId");
        if (userId == null) {
            userId = jwtService.parse(extractToken(request))
                    .map(JwtService.Session::userId)
                    .orElse(null);
        }
        if (userId == null) {
            throw new BizException(401, "未登录或登录已过期");
        }
        return ApiResult.ok(authService.currentUser(userId));
    }

    /** 退出登录：把当前 JWT 的 jti 加入吊销名单，令牌立即失效 */
    @PostMapping("/logout")
    public ApiResult<Map<String, String>> logout(HttpServletRequest request) {
        String token = extractToken(request);
        jwtService.parse(token).ifPresent(session ->
                tokenStore.revoke(session.jti(), session.expiresAt()));
        return ApiResult.ok(Map.of("message", "已退出登录"));
    }

    /** 健康探针：供前端判断后端是否可用，不做鉴权 */
    @GetMapping("/health")
    public ApiResult<Map<String, String>> health() {
        return ApiResult.ok(Map.of("status", "UP", "service", "omnisynth-server"));
    }

    private String extractToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            return header.substring(7).trim();
        }
        return request.getParameter("token");
    }
}

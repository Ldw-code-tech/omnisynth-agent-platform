package com.omnisynth.auth;

import com.omnisynth.common.ApiResult;
import com.omnisynth.common.BizException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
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
    private final SsoService ssoService;

    public AuthController(AuthService authService, JwtService jwtService,
                          TokenStore tokenStore, SsoService ssoService) {
        this.authService = authService;
        this.jwtService = jwtService;
        this.tokenStore = tokenStore;
        this.ssoService = ssoService;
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

    /** 开发者自助注册：注册即登录，角色固定为 developer */
    public record RegisterRequest(@NotBlank String name, @NotBlank String account,
                                  @NotBlank String password, String department) {
    }

    @PostMapping("/register")
    public ApiResult<LoginResponse> register(@Valid @RequestBody RegisterRequest request) {
        AuthService.LoginResult result = authService.registerSelf(
                request.name(), request.account(), request.password(), request.department());
        String expiresAt = result.session().expiresAt()
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        return ApiResult.ok(new LoginResponse(result.token(), expiresAt, result.user()));
    }

    /** SSO 登录配置：登录页据此决定是否展示企业 SSO 入口（含 state/nonce） */
    @GetMapping("/sso/config")
    public ApiResult<Map<String, Object>> ssoConfig() {
        return ApiResult.ok(ssoService.config());
    }

    /**
     * 统一身份回调（T-M16-01 / 03 / 04）。
     *
     * <p>一个入口服务三种协议，字段含义随协议变化：</p>
     * <ul>
     *   <li>OIDC：{@code code} 授权码 + {@code state} 防重放；</li>
     *   <li>SAML：{@code code} 为 Base64 SAMLResponse，{@code state} 即 RelayState；</li>
     *   <li>LDAP：{@code account} 账号 + {@code code} 密码。</li>
     * </ul>
     */
    public record SsoCallbackRequest(@NotBlank String code, String account, String state) {
    }

    @PostMapping("/sso/callback")
    public ApiResult<LoginResponse> ssoCallback(@Valid @RequestBody SsoCallbackRequest request) {
        AuthService.LoginResult result = ssoService.callback(request.code(), request.account(),
                request.state());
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

    /** 资料更新请求体：姓名必填，手机号选填 */
    public record ProfileRequest(@NotBlank String name, String phone) {
    }

    /** 更新当前登录人资料（姓名、手机号），与 /avatar 一样仅作用于本人 */
    @PutMapping("/profile")
    public ApiResult<UserDto> updateProfile(@Valid @RequestBody ProfileRequest request,
                                            HttpServletRequest httpRequest) {
        String userId = (String) httpRequest.getAttribute("omni.userId");
        if (userId == null) {
            userId = jwtService.parse(extractToken(httpRequest))
                    .map(JwtService.Session::userId)
                    .orElse(null);
        }
        if (userId == null) {
            throw new BizException(401, "未登录或登录已过期");
        }
        return ApiResult.ok(authService.updateProfile(userId, request.name(), request.phone()));
    }

    /** 头像更新请求体：avatar 为前端压缩后的 data URI */
    public record AvatarRequest(String avatar) {
    }

    /** 更新当前登录人头像：仅接受图片 data URI，解码后不超过 100KB */
    @PutMapping("/avatar")
    public ApiResult<UserDto> updateAvatar(@Valid @RequestBody AvatarRequest request,
                                           HttpServletRequest httpRequest) {
        String userId = (String) httpRequest.getAttribute("omni.userId");
        if (userId == null) {
            userId = jwtService.parse(extractToken(httpRequest))
                    .map(JwtService.Session::userId)
                    .orElse(null);
        }
        if (userId == null) {
            throw new BizException(401, "未登录或登录已过期");
        }
        String avatar = request.avatar();
        if (avatar != null && !avatar.isBlank()) {
            if (!avatar.startsWith("data:image/")) {
                throw new BizException(400, "头像仅支持图片格式");
            }
            int base64Start = avatar.indexOf("base64,");
            if (base64Start > 0) {
                byte[] bytes = java.util.Base64.getDecoder()
                        .decode(avatar.substring(base64Start + 7));
                if (bytes.length > 100 * 1024) {
                    throw new BizException(400, "头像文件过大，请控制在 100KB 以内");
                }
            }
        } else {
            avatar = null;
        }
        return ApiResult.ok(authService.updateAvatar(userId, avatar));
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

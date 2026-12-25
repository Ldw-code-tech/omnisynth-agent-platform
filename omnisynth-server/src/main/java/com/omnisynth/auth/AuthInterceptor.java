package com.omnisynth.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.ApiResult;
import com.omnisynth.config.OmniProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * 鉴权拦截器。
 *
 * <p>两条路径：</p>
 * <ul>
 *   <li>开发态（auth.enabled=false）：允许直接联调，操作人取请求头 X-Actor，
 *       缺省为「王主任」，便于前端在未接入登录时也能写审计留痕；</li>
 *   <li>生产态（auth.enabled=true）：必须携带有效 JWT，且未被吊销；
 *       校验失败返回 401，并把操作人写入上下文供业务层使用。</li>
 * </ul>
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    private static final String ACTOR_HEADER = "X-Actor";
    private static final String DEFAULT_DEV_ACTOR = "王主任";

    private final OmniProperties properties;
    private final JwtService jwtService;
    private final TokenStore tokenStore;
    private final ObjectMapper objectMapper;

    public AuthInterceptor(OmniProperties properties, JwtService jwtService,
                           TokenStore tokenStore, ObjectMapper objectMapper) {
        this.properties = properties;
        this.jwtService = jwtService;
        this.tokenStore = tokenStore;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        // 预检请求直接放行，否则浏览器跨域会被拦截
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }

        // 平台品牌设置公开可读：登录页与门户在认证前需展示名称、LOGO 与登录页视觉图片
        if ("GET".equalsIgnoreCase(request.getMethod())
                && "/api/v1/system/settings".equals(request.getRequestURI())) {
            return true;
        }

        // 统一身份入口：登录页需在认证前读取协议配置并发起回调（T-M16-01）
        String uri = request.getRequestURI();
        if ("/api/v1/auth/sso/config".equals(uri) || "/api/v1/auth/sso/callback".equals(uri)) {
            return true;
        }

        // 平台自维护的 OpenAPI 规范公开可下载（T-M11-04）：第三方接入前即需读取，
        // 只描述对外接口，不含内部管理路径，与 SecurityConfig 的放行口径保持一致
        if ("GET".equalsIgnoreCase(request.getMethod()) && "/api/v1/openapi/spec".equals(uri)) {
            return true;
        }

        // 平台 MCP 端点（T-KB-11）：外部 IDE / Agent 仅携带 X-App-Key 接入，
        // 密钥由控制器校验，并通过 ActorContext 覆盖为应用身份
        if (uri.startsWith("/api/v1/mcp/services/") && uri.endsWith("/rpc")
                && request.getHeader("X-App-Key") != null) {
            ActorContext.set("MCP 应用");
            return true;
        }

        if (!properties.getAuth().isEnabled()) {
            // 开发态：优先使用有效 JWT 解析出的操作人（JwtAuthenticationFilter 已写入），
            // 保证租户隔离与配额计量在联调时按真实身份生效
            Object authName = request.getAttribute("omni.name");
            if (authName instanceof String text && !text.isBlank()) {
                ActorContext.set(text);
                return true;
            }
            String actor = request.getHeader(ACTOR_HEADER);
            if (actor != null && !actor.isBlank()) {
                // 前端对中文操作人做了 URL 编码，这里解码还原，避免审计日志出现乱码
                actor = URLDecoder.decode(actor, StandardCharsets.UTF_8);
            }
            ActorContext.set(actor == null || actor.isBlank() ? DEFAULT_DEV_ACTOR : actor);
            return true;
        }

        String token = extractToken(request);
        Optional<JwtService.Session> session = jwtService.parse(token);
        if (session.isEmpty() || tokenStore.isRevoked(session.get().jti())) {
            writeUnauthorized(response, "登录状态已失效，请重新登录");
            return false;
        }
        JwtService.Session current = session.get();
        ActorContext.set(current.name());
        // 把用户信息挂到请求属性，Controller 需要时可直接读取
        request.setAttribute("omni.userId", current.userId());
        request.setAttribute("omni.role", current.role());
        request.setAttribute("omni.tenantId", current.tenantId());
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        // 必须清理，避免 Tomcat 线程复用时把上一个请求的操作人带给下一个请求
        ActorContext.clear();
    }

    private String extractToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            return header.substring(7).trim();
        }
        // SSE 场景 EventSource 无法自定义请求头，允许通过查询参数传 Token
        return request.getParameter("token");
    }

    private void writeUnauthorized(HttpServletResponse response, String message) throws Exception {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/json;charset=UTF-8");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(objectMapper.writeValueAsString(ApiResult.fail(401, message)));
    }
}

package com.omnisynth.auth;

import com.omnisynth.config.OmniProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * JWT 鉴权过滤器。
 *
 * <p>从请求头或查询参数解析 JWT，校验签名、过期时间与吊销状态后，
 * 把身份写入 Spring Security 上下文与请求属性。开发态（auth.enabled=false）
 * 不做拦截，交给 {@link AuthInterceptor} 的 X-Actor 兼容通道。</p>
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final OmniProperties properties;
    private final JwtService jwtService;
    private final TokenStore tokenStore;

    public JwtAuthenticationFilter(OmniProperties properties, JwtService jwtService, TokenStore tokenStore) {
        this.properties = properties;
        this.jwtService = jwtService;
        this.tokenStore = tokenStore;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if (properties.getAuth().isEnabled()) {
            String token = extractToken(request);
            Optional<JwtService.Session> session = jwtService.parse(token);
            if (session.isPresent() && !tokenStore.isRevoked(session.get().jti())) {
                JwtService.Session current = session.get();
                String role = current.role() == null ? "user" : current.role();
                UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                        current.userId(), null,
                        List.of(new SimpleGrantedAuthority("ROLE_" + role.toUpperCase())));
                SecurityContextHolder.getContext().setAuthentication(authentication);
                request.setAttribute("omni.userId", current.userId());
                request.setAttribute("omni.role", current.role());
                request.setAttribute("omni.tenantId", current.tenantId());
            }
        }
        filterChain.doFilter(request, response);
    }

    private String extractToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            return header.substring(7).trim();
        }
        return request.getParameter("token");
    }
}

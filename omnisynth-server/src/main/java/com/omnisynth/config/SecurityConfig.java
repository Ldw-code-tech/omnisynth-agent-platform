package com.omnisynth.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.auth.JwtAuthenticationFilter;
import com.omnisynth.common.ApiResult;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.config.Customizer;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Spring Security 配置。
 *
 * <p>无状态 JWT 鉴权：关闭 CSRF 与会话，登录接口、健康探针、H2 控制台放行，
 * 其余接口在 {@code omnisynth.auth.enabled=true} 时必须携带有效令牌。
 * 开发态默认关闭强制鉴权，便于本地联调；生产态务必开启。</p>
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private final OmniProperties properties;
    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final ObjectMapper objectMapper;

    public SecurityConfig(OmniProperties properties, JwtAuthenticationFilter jwtAuthenticationFilter,
                          ObjectMapper objectMapper) {
        this.properties = properties;
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.objectMapper = objectMapper;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults())
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // H2 控制台使用 iframe，开发态需要允许同源嵌套
                .headers(headers -> headers.frameOptions(frame -> frame.sameOrigin()))
                .authorizeHttpRequests(auth -> {
                    // SSE 异步请求结束时会再走一次 ASYNC 派发，此时响应已提交，
                    // 若再过一遍鉴权失败会直接关闭已建立的流（表现为前端流式连接中断）
                    auth.dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR).permitAll();
                    auth.requestMatchers(HttpMethod.OPTIONS, "/**").permitAll();
                    // 平台品牌设置公开可读：登录页与门户在认证前即需展示名称、LOGO 与登录页视觉图片
                    auth.requestMatchers(HttpMethod.GET, "/api/v1/system/settings").permitAll();
                    auth.requestMatchers(
                            "/api/v1/auth/login",
                            "/api/v1/auth/register",
                            "/api/v1/auth/health",
                            // 统一身份入口必须在认证前可达：登录页要先取配置才知道走哪个协议（T-M16-01）
                            "/api/v1/auth/sso/config",
                            "/api/v1/auth/sso/callback",
                            // 渠道嵌入匿名接口（T-M11-02 / T-M11-03）：由 AppKey 与域名白名单兜底
                            "/api/v1/public/**",
                            // 嵌入外壳页与 SDK 脚本由浏览器跨站加载，不能要求平台登录态
                            "/embed/**",
                            "/sdk/**",
                            // OpenAPI 文档（T-M11-04）
                            "/v3/api-docs/**",
                            "/swagger-ui/**",
                            "/swagger-ui.html",
                            // 平台自维护的 OpenAPI 规范：只描述对外接口，不含内部管理路径，可公开下载
                            "/api/v1/openapi/spec",
                            "/actuator/health/**",
                            "/actuator/info",
                            "/h2-console/**",
                            "/error").permitAll();
                    if (properties.getAuth().isEnabled()) {
                        auth.anyRequest().authenticated();
                    } else {
                        auth.anyRequest().permitAll();
                    }
                })
                .exceptionHandling(handler -> handler
                        .authenticationEntryPoint(authenticationEntryPoint())
                        .accessDeniedHandler(accessDeniedHandler()));
        http.addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    /** CORS 来源由配置注入，禁止生产环境使用通配符 */
    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        List<String> origins = Arrays.stream(properties.getCors().getAllowedOrigins().split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .toList();
        // 内网私有网段用模式匹配放开：测试环境常用「服务器 IP:端口」直连门户，IP 会随环境变化，
        // 逐个枚举不现实；限定 RFC1918 网段与回环地址，不放开公网来源。
        // 注意：一旦设置了 allowedOriginPatterns，精确来源必须一并放进这里，否则精确项会被忽略。
        List<String> patterns = new ArrayList<>(origins);
        patterns.addAll(List.of(
                "http://10.*:*", "http://192.168.*:*", "http://172.16.*:*", "http://172.17.*:*",
                "http://172.18.*:*", "http://172.19.*:*", "http://172.2*.*:*", "http://172.30.*:*",
                "http://172.31.*:*", "https://10.*:*", "https://192.168.*:*", "https://172.16.*:*",
                "https://172.17.*:*", "https://172.18.*:*", "https://172.19.*:*",
                "https://172.2*.*:*", "https://172.30.*:*", "https://172.31.*:*"));
        configuration.setAllowedOriginPatterns(patterns);
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("*"));
        configuration.setExposedHeaders(List.of("Authorization"));
        configuration.setAllowCredentials(true);
        configuration.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", configuration);
        source.registerCorsConfiguration("/actuator/**", configuration);
        return source;
    }

    private AuthenticationEntryPoint authenticationEntryPoint() {
        return (request, response, exception) -> writeError(response, 401, "登录状态已失效，请重新登录");
    }

    private AccessDeniedHandler accessDeniedHandler() {
        return (request, response, exception) -> writeError(response, 403, "没有访问该资源的权限");
    }

    /**
     * 关闭 JWT 过滤器在 Servlet 容器中的自动注册。
     *
     * <p>该过滤器只应在 Spring Security 过滤链中执行一次，
     * 否则会被容器再注册一遍造成重复解析。</p>
     */
    @Bean
    public org.springframework.boot.web.servlet.FilterRegistrationBean<JwtAuthenticationFilter>
    jwtFilterRegistration(JwtAuthenticationFilter filter) {
        org.springframework.boot.web.servlet.FilterRegistrationBean<JwtAuthenticationFilter> registration =
                new org.springframework.boot.web.servlet.FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    private void writeError(HttpServletResponse response, int code, String message) throws java.io.IOException {
        response.setStatus(code);
        response.setContentType("application/json;charset=UTF-8");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(objectMapper.writeValueAsString(ApiResult.fail(code, message)));
    }
}

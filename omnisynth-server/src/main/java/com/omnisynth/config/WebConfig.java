package com.omnisynth.config;

import com.omnisynth.auth.AuthInterceptor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Web 层配置：鉴权拦截。
 *
 * <p>跨域统一由 {@link SecurityConfig} 中的 CorsConfigurationSource 处理，
 * 避免 MVC 与 Security 两处同时写入响应头造成重复。鉴权拦截器对 {@code /api/**}
 * 生效，登录与健康检查放行。</p>
 */
@Configuration
@EnableConfigurationProperties(OmniProperties.class)
public class WebConfig implements WebMvcConfigurer {

    private final AuthInterceptor authInterceptor;

    public WebConfig(AuthInterceptor authInterceptor) {
        this.authInterceptor = authInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(authInterceptor)
                .addPathPatterns("/api/**")
                // 登录接口必须匿名可访问，否则无法取得 Token
                .excludePathPatterns("/api/v1/auth/login", "/api/v1/auth/register", "/api/v1/auth/health")
                // 渠道嵌入接口供外部站点匿名调用（T-M11-03）：鉴权由渠道状态 + AppKey + 域名白名单负责
                .excludePathPatterns("/api/v1/public/**");
    }
}

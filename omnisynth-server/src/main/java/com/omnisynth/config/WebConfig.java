package com.omnisynth.config;

import com.omnisynth.auth.AuthInterceptor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Web 层配置：跨域与鉴权拦截。
 *
 * <p>跨域来源通过配置项注入，避免生产环境写成 {@code *}；
 * 鉴权拦截器对 {@code /api/**} 生效，健康检查与 H2 控制台放行。</p>
 */
@Configuration
@EnableConfigurationProperties(OmniProperties.class)
public class WebConfig implements WebMvcConfigurer {

    private final OmniProperties properties;
    private final AuthInterceptor authInterceptor;

    public WebConfig(OmniProperties properties, AuthInterceptor authInterceptor) {
        this.properties = properties;
        this.authInterceptor = authInterceptor;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        String[] origins = properties.getCors().getAllowedOrigins().split(",");
        registry.addMapping("/api/**")
                .allowedOrigins(origins)
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .allowCredentials(true)
                .maxAge(3600);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(authInterceptor)
                .addPathPatterns("/api/**")
                // 登录接口必须匿名可访问，否则无法取得 Token
                .excludePathPatterns("/api/v1/auth/login", "/api/v1/auth/health");
    }
}

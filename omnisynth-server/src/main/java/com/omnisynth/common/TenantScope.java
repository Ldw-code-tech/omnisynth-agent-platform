package com.omnisynth.common;

import com.omnisynth.auth.UserEntity;
import com.omnisynth.auth.UserRepository;
import com.omnisynth.config.OmniProperties;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 多租户隔离助手：资产列表按当前用户所属租户过滤。
 *
 * <p>管理员跨租户可见；未绑定租户的历史账号与租户为空的数据默认放行，
 * 避免存量数据在升级后突然不可见。</p>
 */
@Component
public class TenantScope {

    private final UserRepository userRepository;
    private final OmniProperties properties;

    public TenantScope(UserRepository userRepository, OmniProperties properties) {
        this.userRepository = userRepository;
        this.properties = properties;
    }

    /** 是否启用了强制鉴权：开发态（false）允许匿名联调，管理类接口据此放宽 */
    public boolean isAuthEnabled() {
        return properties.getAuth().isEnabled();
    }

    /** 当前用户是否可以访问指定租户的数据 */
    public boolean canAccess(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            return true;
        }
        // 优先读取鉴权链路写入的请求属性（JwtAuthenticationFilter / AuthInterceptor），
        // 与 currentTenantId 同模式，避免按名字查档案失败时静默全放行
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servletAttributes) {
            Object userId = servletAttributes.getRequest().getAttribute("omni.userId");
            if (userId instanceof String text && !text.isBlank()) {
                Object ownTenant = servletAttributes.getRequest().getAttribute("omni.tenantId");
                if (!(ownTenant instanceof String own) || own.isBlank()) {
                    // 平台级账号（无租户归属）：跨租户可见
                    return true;
                }
                return "admin".equals(servletAttributes.getRequest().getAttribute("omni.role"))
                        || tenantId.equals(own);
            }
        }
        UserEntity user = userRepository.findFirstByName(ActorContext.get()).orElse(null);
        if (user == null || user.getTenantId() == null || user.getTenantId().isBlank()) {
            return true;
        }
        if ("admin".equals(user.getRole())) {
            return true;
        }
        return tenantId.equals(user.getTenantId());
    }

    /**
     * 当前用户所属租户 ID。
     *
     * <p>优先读取鉴权链路（JwtAuthenticationFilter / AuthInterceptor）写入请求属性的
     * {@code omni.tenantId}；开发态 X-Actor 与后台线程取不到请求属性时，按操作人查用户档案兜底。
     * 平台级账号（无租户）以及种子数据、定时任务等无请求上下文的场景回退默认租户 t-1。</p>
     */
    public String currentTenantId() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servletAttributes) {
            Object tenantId = servletAttributes.getRequest().getAttribute("omni.tenantId");
            if (tenantId instanceof String text && !text.isBlank()) {
                return text;
            }
        }
        UserEntity user = userRepository.findFirstByName(ActorContext.get()).orElse(null);
        if (user != null && user.getTenantId() != null && !user.getTenantId().isBlank()) {
            return user.getTenantId();
        }
        return "t-1";
    }
}

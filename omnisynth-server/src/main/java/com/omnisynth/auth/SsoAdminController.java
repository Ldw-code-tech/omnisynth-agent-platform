package com.omnisynth.auth;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ApiResult;
import com.omnisynth.common.BizException;
import com.omnisynth.common.TenantScope;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 统一身份（SSO / SAML / LDAP）配置与角色映射管理（T-M16-05）。
 *
 * <p>映射维护需要管理员身份；协议自身的连接参数来自 application.yml
 * （企业级部署通常由运维在配置中心注入），此处只读展示与自检，避免在页面上
 * 写入 IdP 密钥。</p>
 */
@RestController
@RequestMapping("/api/v1/auth/sso")
public class SsoAdminController {

    private final SsoService ssoService;
    private final SsoRoleMappingService roleMappingService;
    private final TenantScope tenantScope;
    private final AuditService auditService;

    public SsoAdminController(SsoService ssoService, SsoRoleMappingService roleMappingService,
                              TenantScope tenantScope, AuditService auditService) {
        this.ssoService = ssoService;
        this.roleMappingService = roleMappingService;
        this.tenantScope = tenantScope;
        this.auditService = auditService;
    }

    /** 自检：协议、必填项缺失、是否可降级 */
    @GetMapping("/status")
    public ApiResult<Map<String, Object>> status() {
        return ApiResult.ok(ssoService.status());
    }

    /** 角色映射列表 */
    @GetMapping("/role-mappings")
    public ApiResult<List<Map<String, Object>>> listMappings() {
        return ApiResult.ok(roleMappingService.list());
    }

    public record MappingRequest(@Size(max = 16) String protocol,
                                 @NotBlank @Size(max = 200) String idpGroup,
                                 @NotBlank @Size(max = 30) String roleKey,
                                 @Size(max = 300) String description,
                                 Boolean enabled) {
    }

    /** 新增映射 */
    @PostMapping("/role-mappings")
    public ApiResult<Map<String, Object>> createMapping(@Valid @RequestBody MappingRequest request,
                                                        HttpServletRequest servletRequest) {
        requireAdmin(servletRequest);
        Map<String, Object> view = roleMappingService.create(request.protocol(), request.idpGroup(),
                request.roleKey(), request.description(),
                request.enabled() == null || request.enabled());
        auditService.success("新增SSO角色映射", request.idpGroup(), "统一身份",
                request.protocol() + " → " + request.roleKey());
        return ApiResult.ok(view);
    }

    /** 更新映射 */
    @PutMapping("/role-mappings/{id}")
    public ApiResult<Map<String, Object>> updateMapping(@PathVariable String id,
                                                        @Valid @RequestBody MappingRequest request,
                                                        HttpServletRequest servletRequest) {
        requireAdmin(servletRequest);
        Map<String, Object> view = roleMappingService.update(id, request.protocol(), request.idpGroup(),
                request.roleKey(), request.description(),
                request.enabled() == null || request.enabled());
        auditService.success("更新SSO角色映射", request.idpGroup(), "统一身份",
                request.protocol() + " → " + request.roleKey());
        return ApiResult.ok(view);
    }

    /** 删除映射 */
    @DeleteMapping("/role-mappings/{id}")
    public ApiResult<Map<String, String>> deleteMapping(@PathVariable String id,
                                                        HttpServletRequest servletRequest) {
        requireAdmin(servletRequest);
        roleMappingService.delete(id);
        auditService.success("删除SSO角色映射", id, "统一身份", "删除映射 " + id);
        return ApiResult.ok(Map.of("id", id));
    }

    /** 最近登录流水：用于排查「谁登录失败、为什么」 */
    @GetMapping("/logins")
    public ApiResult<List<Map<String, Object>>> logins(
            @RequestParam(defaultValue = "20") int limit) {
        return ApiResult.ok(ssoService.recentLogins(limit));
    }

    private void requireAdmin(HttpServletRequest request) {
        Object role = request.getAttribute("omni.role");
        if (role != null && "admin".equals(String.valueOf(role))) {
            return;
        }
        // 开发态未强制鉴权时允许联调；生产态必须 admin
        if (role == null && !tenantScope.isAuthEnabled()) {
            return;
        }
        throw new BizException(403, "仅超级管理员可维护 SSO 角色映射");
    }

    /** 角色下拉选项（供页面维护映射时选择） */
    @GetMapping("/role-options")
    public ApiResult<List<Map<String, String>>> roleOptions() {
        return ApiResult.ok(roleMappingService.roleOptions().stream()
                .map(item -> {
                    Map<String, String> map = new LinkedHashMap<>();
                    map.put("roleKey", String.valueOf(item.get("roleKey")));
                    map.put("name", String.valueOf(item.get("name")));
                    return map;
                }).toList());
    }
}

package com.omnisynth.auth;

import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.common.TenantScope;
import com.omnisynth.system.RoleRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * SSO 角色映射（T-M16-05）。
 *
 * <p>映射口径：</p>
 * <ul>
 *   <li>IdP 组名与协议均大小写不敏感；协议为 {@code *} 的规则对所有协议生效；</li>
 *   <li>多个组命中多个角色时按「最高权限优先」取一个：admin &gt; developer &gt; operator
 *       &gt; auditor &gt; user，避免同一账号因组叠加出现权限歧义；</li>
 *   <li>一个组都没命中时使用 {@code sso.default-role}（默认 user，最小权限），
 *       并在登录流水里标注「未映射」，管理员可在设置页看到后补映射。</li>
 * </ul>
 */
@Service
public class SsoRoleMappingService {

    /** 角色优先级：数值越大权限越高，命中多个时取最大 */
    private static final List<String> ROLE_PRIORITY =
            List.of("user", "auditor", "operator", "developer", "admin");

    private final SsoRoleMappingRepository repository;
    private final RoleRepository roleRepository;
    private final TenantScope tenantScope;

    public SsoRoleMappingService(SsoRoleMappingRepository repository, RoleRepository roleRepository,
                                 TenantScope tenantScope) {
        this.repository = repository;
        this.roleRepository = roleRepository;
        this.tenantScope = tenantScope;
    }

    /* ============================================================
     * 映射解析
     * ============================================================ */

    /** 解析结果：角色 + 是否命中映射 + 命中的组 */
    public record Resolution(String role, boolean mapped, List<String> matchedGroups) {
    }

    /**
     * 依据 IdP 下发的组/角色解析平台角色。
     *
     * @param protocol   协议：oidc / saml / ldap
     * @param idpGroups  IdP 下发的组或角色（已按属性拆分）
     * @param defaultRole 未命中时的兜底角色
     */
    public Resolution resolve(String protocol, List<String> idpGroups, String defaultRole) {
        String tenantId = tenantScope.currentTenantId();
        List<String> groups = idpGroups == null ? List.of() : idpGroups.stream()
                .filter(g -> g != null && !g.isBlank())
                .map(g -> g.trim().toLowerCase(Locale.ROOT))
                .toList();
        if (groups.isEmpty()) {
            return new Resolution(fallback(defaultRole), false, List.of());
        }
        List<SsoRoleMappingEntity> rules = repository.findAllByEnabledTrueAndTenantId(tenantId);
        List<String> matched = new ArrayList<>();
        String best = "";
        for (SsoRoleMappingEntity rule : rules) {
            if (!"*".equals(rule.getProtocol()) && !rule.getProtocol().equalsIgnoreCase(protocol)) {
                continue;
            }
            String key = rule.getIdpGroup() == null ? "" : rule.getIdpGroup().trim().toLowerCase(Locale.ROOT);
            if (!groups.contains(key)) {
                continue;
            }
            matched.add(rule.getIdpGroup());
            if (priority(rule.getRoleKey()) > priority(best)) {
                best = rule.getRoleKey();
            }
        }
        if (best.isBlank()) {
            return new Resolution(fallback(defaultRole), false, matched);
        }
        return new Resolution(best, true, matched);
    }

    int priority(String roleKey) {
        int index = ROLE_PRIORITY.indexOf(roleKey == null ? "" : roleKey.toLowerCase(Locale.ROOT));
        return index < 0 ? -1 : index;
    }

    private String fallback(String defaultRole) {
        String role = defaultRole == null || defaultRole.isBlank() ? "user" : defaultRole.trim();
        return roleRepository.findByRoleKey(role).isPresent() ? role : "user";
    }

    /* ============================================================
     * 设置页维护
     * ============================================================ */

    @Transactional(readOnly = true)
    public List<Map<String, Object>> list() {
        return repository.findAllByTenantIdOrderByProtocolAscIdpGroupAsc(tenantScope.currentTenantId())
                .stream().map(this::toView).toList();
    }

    @Transactional
    public Map<String, Object> create(String protocol, String idpGroup, String roleKey,
                                      String description, boolean enabled) {
        String cleanProtocol = normalizeProtocol(protocol);
        String cleanGroup = requireGroup(idpGroup);
        requireRole(roleKey);
        String tenantId = tenantScope.currentTenantId();
        boolean duplicated = repository.findAllByTenantIdOrderByProtocolAscIdpGroupAsc(tenantId).stream()
                .anyMatch(r -> r.getProtocol().equalsIgnoreCase(cleanProtocol)
                        && r.getIdpGroup().equalsIgnoreCase(cleanGroup)
                        && r.getRoleKey().equalsIgnoreCase(roleKey.trim()));
        if (duplicated) {
            throw BizException.conflict("映射已存在：同一协议下该 IdP 组已映射到此角色");
        }
        SsoRoleMappingEntity entity = new SsoRoleMappingEntity();
        entity.setId(Ids.next("srm"));
        entity.setProtocol(cleanProtocol);
        entity.setIdpGroup(cleanGroup);
        entity.setRoleKey(roleKey.trim());
        entity.setTenantId(tenantId);
        entity.setEnabled(enabled);
        entity.setDescription(description);
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        return toView(repository.save(entity));
    }

    @Transactional
    public Map<String, Object> update(String id, String protocol, String idpGroup, String roleKey,
                                      String description, boolean enabled) {
        SsoRoleMappingEntity entity = requireOwned(id);
        if (protocol != null && !protocol.isBlank()) {
            entity.setProtocol(normalizeProtocol(protocol));
        }
        if (idpGroup != null && !idpGroup.isBlank()) {
            entity.setIdpGroup(requireGroup(idpGroup));
        }
        if (roleKey != null && !roleKey.isBlank()) {
            requireRole(roleKey);
            entity.setRoleKey(roleKey.trim());
        }
        if (description != null) {
            entity.setDescription(description.isBlank() ? null : description.trim());
        }
        entity.setEnabled(enabled);
        entity.setUpdatedAt(LocalDateTime.now());
        return toView(repository.save(entity));
    }

    @Transactional
    public void delete(String id) {
        repository.delete(requireOwned(id));
    }

    private SsoRoleMappingEntity requireOwned(String id) {
        SsoRoleMappingEntity entity = repository.findById(id)
                .orElseThrow(() -> BizException.notFound("角色映射不存在"));
        if (!tenantScope.canAccess(entity.getTenantId())) {
            throw new BizException(403, "无权操作其他租户的角色映射");
        }
        return entity;
    }

    private String normalizeProtocol(String protocol) {
        String value = protocol == null || protocol.isBlank() ? "*" : protocol.trim().toLowerCase(Locale.ROOT);
        if (!List.of("*", "oidc", "saml", "ldap").contains(value)) {
            throw BizException.badRequest("协议只支持 oidc / saml / ldap / *");
        }
        return value;
    }

    private String requireGroup(String group) {
        if (group == null || group.isBlank()) {
            throw BizException.badRequest("IdP 组/角色名不能为空");
        }
        if (group.trim().length() > 200) {
            throw BizException.badRequest("IdP 组/角色名不能超过 200 字符");
        }
        return group.trim();
    }

    private void requireRole(String roleKey) {
        if (roleKey == null || roleKey.isBlank()) {
            throw BizException.badRequest("平台角色不能为空");
        }
        Optional<?> role = roleRepository.findByRoleKey(roleKey.trim());
        if (role.isEmpty()) {
            throw BizException.badRequest("平台角色不存在：" + roleKey);
        }
    }

    /** 平台角色下拉：供页面维护映射时选择 */
    @Transactional(readOnly = true)
    public List<Map<String, String>> roleOptions() {
        return roleRepository.findAllByOrderByBuiltinDescRoleKeyAsc().stream()
                .map(role -> Map.of("roleKey", role.getRoleKey(),
                        "name", role.getName() == null ? role.getRoleKey() : role.getName()))
                .toList();
    }

    private Map<String, Object> toView(SsoRoleMappingEntity entity) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", entity.getId());
        view.put("protocol", entity.getProtocol());
        view.put("idpGroup", entity.getIdpGroup());
        view.put("roleKey", entity.getRoleKey());
        view.put("enabled", entity.isEnabled());
        view.put("description", entity.getDescription());
        view.put("updatedAt", entity.getUpdatedAt() == null ? "" : entity.getUpdatedAt().toString());
        return view;
    }
}

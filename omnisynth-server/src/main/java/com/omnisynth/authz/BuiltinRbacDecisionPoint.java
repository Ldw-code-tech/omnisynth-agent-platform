package com.omnisynth.authz;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.system.RoleEntity;
import com.omnisynth.system.RoleRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 内置 RBAC 决策点（T-M16-11 的兜底实现）。
 *
 * <p>不依赖任何外部组件：把 {@code os_role.permissions_json} 里的权限点映射为
 * 资源+动作，命中即放行。映射口径：</p>
 * <ul>
 *   <li>动作 → 权限点动词：read/use → {@code use}，write/publish/delete → {@code manage}，
 *       invoke → {@code use}；</li>
 *   <li>资源 → 权限点名词：agent → agent，workflow → workflow，mcp-service → mcp，
 *       knowledge-base → knowledge，model → model，setting → system。</li>
 * </ul>
 *
 * <p>未命中任何权限点按最小权限拒绝；admin 角色直接放行，避免运维被自己的策略锁死。</p>
 */
@Component
public class BuiltinRbacDecisionPoint implements AuthorizationDecisionPoint {

    private static final Logger log = LoggerFactory.getLogger(BuiltinRbacDecisionPoint.class);

    static final String NAME = "builtin";

    private static final Map<String, String> VERB = Map.of(
            "read", "use",
            "use", "use",
            "invoke", "use",
            "write", "manage",
            "publish", "manage",
            "delete", "manage",
            "manage", "manage");

    private static final Map<String, String> NOUN = Map.of(
            "agent", "agent",
            "workflow", "workflow",
            "mcp-service", "mcp",
            "knowledge-base", "knowledge",
            "model", "model",
            "setting", "system",
            "user", "user",
            "role", "role",
            "tenant", "tenant");

    private final RoleRepository roleRepository;
    private final ObjectMapper objectMapper;

    public BuiltinRbacDecisionPoint(RoleRepository roleRepository, ObjectMapper objectMapper) {
        this.roleRepository = roleRepository;
        this.objectMapper = objectMapper;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Decision decide(Request request) {
        String role = request.role() == null || request.role().isBlank() ? "user" : request.role();
        if ("admin".equals(role)) {
            return Decision.allow(role, "管理员默认放行", NAME);
        }
        String required = permissionPoint(request.action(), request.resource());
        if (required == null) {
            return Decision.deny(role, "未知动作或资源：" + request.action() + "/" + request.resource(), NAME);
        }
        Optional<RoleEntity> entity = roleRepository.findByRoleKey(role);
        if (entity.isEmpty()) {
            return Decision.denyByDefault(role, NAME);
        }
        List<String> granted = readPermissions(entity.get().getPermissionsJson());
        if (granted.contains(required) || granted.contains(modulePoint(request.resource()))) {
            return Decision.allow(role, "命中权限点 " + required, NAME);
        }
        return Decision.denyByDefault(role, NAME);
    }

    /** 计算所需权限点；无法映射时返回 null，调用方拒绝 */
    String permissionPoint(String action, String resource) {
        String verb = VERB.get(action == null ? "" : action.toLowerCase());
        String noun = NOUN.get(resource == null ? "" : resource.toLowerCase());
        if (verb == null || noun == null) {
            return null;
        }
        return verb + ":" + noun;
    }

    /** 模块级权限点：{@code menu:mcp} 亦可放行读操作，兼容只配了菜单的存量角色 */
    private String modulePoint(String resource) {
        String noun = NOUN.get(resource == null ? "" : resource.toLowerCase());
        return noun == null ? "" : "menu:" + noun;
    }

    List<String> readPermissions(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {
            });
        } catch (Exception e) {
            log.debug("角色权限 JSON 解析失败，按空权限处理：{}", e.getMessage());
            return List.of();
        }
    }
}

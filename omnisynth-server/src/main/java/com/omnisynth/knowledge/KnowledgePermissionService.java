package com.omnisynth.knowledge;

import com.omnisynth.auth.UserEntity;
import com.omnisynth.auth.UserRepository;
import com.omnisynth.common.BizException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * 知识库细粒度权限服务（T-M17-20）。
 *
 * <p>集中裁决「谁能看/改/检索某个知识库」，避免权限规则散落在各业务流程里。
 * 判定顺序：库负责人 → 平台角色（管理员/审计员）→ 可见性 → 机密等级 → 部门/角色白名单。</p>
 *
 * <p>规则要点：</p>
 * <ul>
 *   <li>{@code 公开} 库对登录用户全开放（不含未登录）；</li>
 *   <li>{@code 机密} 库只对负责人、管理员、审计员、以及部门/角色白名单命中者开放；</li>
 *   <li>{@code 绝密} 库只对负责人、管理员、审计员开放，白名单不生效——这是与「机密」的关键差异；</li>
 *   <li>白名单按英文逗号切分后<b>整段相等</b>匹配，避免「研发部」误命中「研发部一组」。</li>
 * </ul>
 */
@Service
public class KnowledgePermissionService {

    /** 平台级角色：拥有跨部门、跨机密等级的读权限 */
    private static final List<String> PLATFORM_ROLES = List.of("admin", "auditor");

    private final UserRepository userRepository;

    public KnowledgePermissionService(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    /**
     * 读权限：列表展示、详情、检索、绑定智能体都要过这一关。
     *
     * @param kb    知识库实体
     * @param actor 当前操作人（用户名或用户 ID）；为空表示匿名
     */
    public boolean canRead(KnowledgeBaseEntity kb, String actor) {
        if (kb == null) {
            return false;
        }
        String visibility = normalize(kb.getVisibility(), "内部");
        // 公开库：任何已识别身份的调用方都可读（匿名仍拒绝，避免未登录场景裸奔）
        if ("公开".equals(visibility)) {
            return notBlank(actor);
        }
        if (!notBlank(actor)) {
            return false;
        }
        if (actor.equals(kb.getOwner())) {
            return true;
        }
        String role = roleOf(actor);
        if (PLATFORM_ROLES.contains(role)) {
            return true;
        }
        String secretLevel = normalize(kb.getSecretLevel(), "普通");
        if ("绝密".equals(secretLevel)) {
            // 绝密：白名单不生效，仅负责人与平台角色可读
            return false;
        }
        if (!"机密".equals(visibility) && !"机密".equals(secretLevel)) {
            // 内部 + 普通：登录用户在租户内即可读
            return true;
        }
        // 机密：部门白名单或角色白名单任一命中即放行
        return whitelistHit(kb.getAllowedRoles(), role)
                || whitelistHit(kb.getAllowedDepartments(), departmentOf(actor));
    }

    /**
     * 管理权限：改配置、删库、改文档、重建索引等写操作。
     *
     * <p>只有负责人与管理员可写；审计员只读，符合审计岗「可查不可改」的合规要求。</p>
     */
    public boolean canManage(KnowledgeBaseEntity kb, String actor) {
        if (kb == null || !notBlank(actor)) {
            return false;
        }
        if (actor.equals(kb.getOwner())) {
            return true;
        }
        return "admin".equals(roleOf(actor));
    }

    /**
     * 写权限断言：无权限时抛 403，消息直接说明原因，便于前端提示。
     */
    public void requireManage(KnowledgeBaseEntity kb, String actor) {
        if (!canManage(kb, actor)) {
            throw new BizException(403,
                    "无权修改该知识库（仅负责人与管理员可操作）：" + (kb == null ? "" : kb.getName()));
        }
    }

    /** 读权限断言 */
    public void requireRead(KnowledgeBaseEntity kb, String actor) {
        if (!canRead(kb, actor)) {
            throw new BizException(403, "无权访问该知识库："
                    + (kb == null ? "" : kb.getName()));
        }
    }

    /**
     * 解析授权白名单字段（英文逗号分隔）为列表，供页面回显。
     * 空值返回空列表，不返回 null，前端无需再做判空。
     */
    public static List<String> splitWhitelist(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> items = new ArrayList<>();
        for (String piece : Arrays.asList(raw.split(","))) {
            String trimmed = piece.trim();
            if (!trimmed.isEmpty() && !items.contains(trimmed)) {
                items.add(trimmed);
            }
        }
        return items;
    }

    /** 白名单整段匹配：空白名单视为「未授权任何人」，而不是「不限」 */
    private static boolean whitelistHit(String raw, String candidate) {
        if (!notBlank(candidate)) {
            return false;
        }
        return splitWhitelist(raw).contains(candidate);
    }

    private String roleOf(String actor) {
        return resolveUser(actor).map(UserEntity::getRole).orElse("");
    }

    private String departmentOf(String actor) {
        return resolveUser(actor).map(UserEntity::getDepartment).orElse("");
    }

    /** 操作人既可能是用户名也可能是用户 ID，两种都查一遍 */
    private Optional<UserEntity> resolveUser(String actor) {
        if (!notBlank(actor)) {
            return Optional.empty();
        }
        return userRepository.findFirstByName(actor).or(() -> userRepository.findById(actor));
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static String normalize(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }
}

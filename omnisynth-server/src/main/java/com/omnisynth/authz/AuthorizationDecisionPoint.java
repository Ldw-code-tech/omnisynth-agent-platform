package com.omnisynth.authz;

import java.util.List;
import java.util.Map;

/**
 * 授权决策点抽象（T-M16-10）。
 *
 * <p>平台把「谁能做什么」收敛到一个决策接口，实现可选：</p>
 * <ul>
 *   <li>{@link BuiltinRbacDecisionPoint}：内置 RBAC，读取 {@code os_role} 的权限点，零外部依赖；</li>
 *   <li>{@link OpaDecisionPoint}：远程 OPA，策略以 Rego 表达，配置 {@code omnisynth.opa.url} 后启用。</li>
 * </ul>
 *
 * <p>调用方只依赖本接口；选择与降级由 {@link AuthorizationRouter} 负责，
 * 保证「OPA 断连功能权限不失效」。</p>
 */
public interface AuthorizationDecisionPoint {

    /** 实现标识：builtin / opa */
    String name();

    /**
     * 裁决一次访问请求。
     *
     * @param request 裁决输入（主体、动作、资源、租户）
     * @return 裁决结果，永不为 null
     */
    Decision decide(Request request);

    /**
     * 裁决输入。
     *
     * @param subject   主体：用户 ID 或应用 Key
     * @param role      角色 key，例如 admin / developer / user
     * @param tenantId  租户 ID
     * @param action    动作：read / write / invoke / publish / delete
     * @param resource  资源类型：agent / workflow / mcp-service / knowledge-base / setting
     * @param resourceId 资源 ID，可为空
     */
    record Request(String subject, String role, String tenantId, String action,
                   String resource, String resourceId) {

        /** OPA 输入映射：扁平字段 + 组合键，Rego 侧按需取用 */
        public Map<String, Object> toInput() {
            return new java.util.LinkedHashMap<>(Map.of(
                    "subject", nullToEmpty(subject),
                    "role", nullToEmpty(role),
                    "tenantId", nullToEmpty(tenantId),
                    "action", nullToEmpty(action),
                    "resource", nullToEmpty(resource),
                    "resourceId", nullToEmpty(resourceId),
                    "path", nullToEmpty(resource) + ":" + nullToEmpty(action)));
        }

        private static String nullToEmpty(String value) {
            return value == null ? "" : value;
        }
    }

    /**
     * 裁决结果。
     *
     * @param allowed    是否放行
     * @param decision   allow / deny / unconfigured
     * @param reason     中文原因，直接回显给调用方
     * @param policy     命中的策略名（内置为角色 key，OPA 为决策路径）
     * @param degraded   是否发生了降级（远程不可用回落内置）
     * @param evaluatedBy 实际裁决方：builtin / opa
     */
    record Decision(boolean allowed, String decision, String reason, String policy,
                    boolean degraded, String evaluatedBy) {

        public static Decision allow(String policy, String reason, String by) {
            return new Decision(true, "allow", reason, policy, false, by);
        }

        public static Decision deny(String policy, String reason, String by) {
            return new Decision(false, "deny", reason, policy, false, by);
        }

        public static Decision degradedTo(boolean allowed, String policy, String reason, String by) {
            return new Decision(allowed, allowed ? "allow" : "deny", reason, policy, true, by);
        }

        /** 内置 RBAC 需要的权限点列表（未命中任何规则时按最小权限拒绝） */
        public static Decision denyByDefault(String role, String by) {
            return new Decision(false, "deny",
                    "角色「" + role + "」未授予该操作权限（最小权限原则）", role, false, by);
        }

        public static Decision empty() {
            return new Decision(false, "unconfigured", "未获取到裁决结果", "", false, "builtin");
        }

        public List<String> hints() {
            return reason == null || reason.isBlank() ? List.of() : List.of(reason);
        }
    }
}

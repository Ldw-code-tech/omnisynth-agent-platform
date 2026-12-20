# =============================================================================
# 万象智合 OmniSynth · 授权策略基线（T-M16-10）
# -----------------------------------------------------------------------------
# 随包提供的 Rego 基线，与内置 RBAC 口径一致，便于内外网同一套策略语义：
#   资源 → 权限点名词：agent / workflow / mcp / knowledge / model / system
#   动作 → 权限点动词：read|use|invoke → use，write|publish|delete → manage
# 部署方式：
#   opa run --server resources/policies/authz.rego
#   平台侧配置 omnisynth.opa.url=http://<opa-host>:8181/v1/data/omnisynth/authz/allow
# 注意：本文件只做「角色 + 权限点」的粗粒度裁决，数据行级过滤仍由 services 侧完成。
# =============================================================================

package omnisynth.authz

default allow := false

# 管理员放行，避免运维被自身策略锁死
allow if {
	input.role == "admin"
}

allow if {
	# 命中角色权限点即放行
	some granted in granted_points
	granted == required_point
}

allow if {
	# 仅配置了菜单可见性的存量角色，读操作放行
	some granted in granted_points
	granted == concat("", ["menu:", noun])
	verb == "use"
}

# ---- 角色 → 权限点：由平台在请求头/输入中下发的有效权限点清单 ----
granted_points contains point if {
	some point in input.permissions
}

# ---- 动作/资源映射 ----
verb := "use" if { some v in ["read", "use", "invoke"]; v == input.action }
verb := "manage" if { some v in ["write", "publish", "delete", "manage"]; v == input.action }

noun := "agent" if { input.resource == "agent" }
noun := "workflow" if { input.resource == "workflow" }
noun := "mcp" if { input.resource == "mcp-service" }
noun := "knowledge" if { input.resource == "knowledge-base" }
noun := "model" if { input.resource == "model" }
noun := "system" if { input.resource == "setting" }

required_point := concat(":", [verb, noun]) if {
	verb != null
	noun != null
}

# ---- 供调用方展示的拒绝原因 ----
reason := "允许" if { allow }
reason := "角色未授予所需权限（最小权限原则）" if { not allow }

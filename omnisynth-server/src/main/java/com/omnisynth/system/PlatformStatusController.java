package com.omnisynth.system;

import com.omnisynth.auth.SsoService;
import com.omnisynth.authz.AuthorizationRouter;
import com.omnisynth.common.ApiResult;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.secret.SecretProviderRouter;
import com.omnisynth.secret.SecretRotationJob;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 平台加固状态汇总（T-M16-14）。
 *
 * <p>设置页需要在一屏内看清四条外部依赖的当前口径与降级情况：
 * 统一身份、密钥托管、策略引擎、MCP 传输。每行都只返回
 * 「是否启用 / 当前模式 / 是否已降级 / 降级原因」，绝不返回任何密钥原文。</p>
 */
@RestController
@RequestMapping("/api/v1/system")
public class PlatformStatusController {

    private final SsoService ssoService;
    private final SecretProviderRouter secretRouter;
    private final SecretRotationJob rotationJob;
    private final AuthorizationRouter authorizationRouter;
    private final OmniProperties properties;

    public PlatformStatusController(SsoService ssoService, SecretProviderRouter secretRouter,
                                    SecretRotationJob rotationJob, AuthorizationRouter authorizationRouter,
                                    OmniProperties properties) {
        this.ssoService = ssoService;
        this.secretRouter = secretRouter;
        this.rotationJob = rotationJob;
        this.authorizationRouter = authorizationRouter;
        this.properties = properties;
    }

    /** 四行降级状态：统一身份 / 密钥托管 / 策略引擎 / MCP 传输 */
    @GetMapping("/platform-status")
    public ApiResult<Map<String, Object>> platformStatus() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sso", ssoRow());
        result.put("secret", secretRow());
        result.put("authz", authzRow());
        result.put("mcp", mcpRow());
        return ApiResult.ok(result);
    }

    private Map<String, Object> ssoRow() {
        Map<String, Object> status = ssoService.status();
        boolean ready = Boolean.TRUE.equals(status.get("ready"));
        boolean enabled = Boolean.TRUE.equals(status.get("enabled"));
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("enabled", enabled);
        row.put("mode", String.valueOf(status.get("protocol")).toUpperCase());
        row.put("provider", status.getOrDefault("provider", ""));
        row.put("ready", ready);
        // 未启用不算降级；启用但配置不全才算「已降级，回落到本地账号密码」
        row.put("degraded", enabled && !ready);
        row.put("fallbackLocal", status.get("fallbackLocal"));
        row.put("detail", enabled
                ? (ready ? "统一身份可用" : "配置不完整，已回落本地登录")
                : "未启用，使用本地账号密码登录");
        row.put("issues", status.get("issues"));
        return row;
    }

    private Map<String, Object> secretRow() {
        String preferred = secretRouter.preferredProvider();
        boolean vaultAvailable = secretRouter.vaultAvailable();
        SecretRotationJob.SecretRotationEntity rotation = rotationJob.status();
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("enabled", true);
        row.put("mode", "vault".equals(preferred) && vaultAvailable ? "VAULT" : "LOCAL");
        row.put("provider", preferred);
        row.put("ready", !"vault".equals(preferred) || vaultAvailable);
        // 首选 Vault 却不可用 = 已降级到本地加密存储
        row.put("degraded", "vault".equals(preferred) && !vaultAvailable);
        row.put("fallbackCount", secretRouter.fallbackCount());
        row.put("lastDegradeReason", secretRouter.lastDegradeReason());
        row.put("rotationDays", rotationJob.effectiveIntervalDays());
        row.put("rotationResult", rotation == null ? "未执行" : rotation.getResult());
        row.put("rotationAt", rotation == null || rotation.getLastRunAt() == null
                ? "" : rotation.getLastRunAt().toString());
        row.put("detail", "vault".equals(preferred)
                ? (vaultAvailable ? "密钥托管于 Vault" : "Vault 不可达，已回落本地加密存储")
                : "本地 AES 加密存储（未接入 Vault）");
        return row;
    }

    private Map<String, Object> authzRow() {
        boolean configured = authorizationRouter.opaConfigured();
        boolean breakerOpen = authorizationRouter.breakerOpen();
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("enabled", configured);
        row.put("mode", configured ? "OPA" : "BUILTIN");
        row.put("ready", !configured || !breakerOpen);
        // 配了 OPA 但处于熔断 = 已降级为内置 RBAC
        row.put("degraded", configured && breakerOpen);
        row.put("activeDecisionPoint", authorizationRouter.activeDecisionPoint());
        row.put("failOpen", properties.getOpa().isFailOpen());
        row.put("degradedCount", authorizationRouter.degradedCount());
        row.put("totalCount", authorizationRouter.totalCount());
        row.put("lastDegradeReason", authorizationRouter.lastDegradeReason());
        row.put("detail", !configured
                ? "使用内置 RBAC（未配置 OPA）"
                : (breakerOpen ? "OPA 连续失败已熔断，临时回落内置 RBAC" : "策略引擎可用"));
        return row;
    }

    private Map<String, Object> mcpRow() {
        OmniProperties.Mcp mcp = properties.getMcp();
        boolean stdioAllowed = mcp.isAllowStdio();
        String allowCommands = mcp.getStdioAllowCommands() == null ? "" : mcp.getStdioAllowCommands();
        boolean allowRealCalls = mcp.isAllowRealCalls();
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("enabled", true);
        row.put("mode", allowRealCalls ? "REAL" : "MOCK");
        row.put("ready", true);
        // 关闭真实调用 = 已降级为模拟返回，避免误连外部系统
        row.put("degraded", !allowRealCalls);
        row.put("allowRealCalls", allowRealCalls);
        row.put("allowStdio", stdioAllowed);
        row.put("stdioWhitelist", allowCommands.isBlank() ? 0 : allowCommands.split(",").length);
        row.put("sseEndpointTimeoutMs", mcp.getSseEndpointTimeoutMs());
        row.put("detail", allowRealCalls
                ? "允许真实调用外部 MCP 服务（" + (stdioAllowed ? "含本地进程" : "仅 HTTP/SSE") + "）"
                : "仅模拟返回，不连外部系统");
        return row;
    }
}

package com.omnisynth.mcp.connector;

import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 连接器安全扫描（T-M8-08）。
 *
 * <p>扫描规则全部基于连接器自身声明（授权方式、端点、授权范围），
 * 不做网络探测，结论可解释、可复现：</p>
 * <ul>
 *   <li><b>高风险</b>：明文 http 授权端点、申请全量/写权限范围、无鉴权端点；</li>
 *   <li><b>警告</b>：API Key 授权但未声明工具模板、OAuth2 但缺少 tokenUrl、范围过多（&gt;10）；</li>
 *   <li><b>通过</b>：以上问题均不命中。</li>
 * </ul>
 */
@Service
public class ConnectorScanService {

    /** 扫描结论 */
    public static final String PASS = "通过";
    public static final String WARN = "警告";
    public static final String HIGH = "高风险";

    /** 权限范围中属于写操作/全量授权的高危关键字 */
    private static final List<String> RISKY_SCOPES = List.of(
            "all", "admin", "write", "delete", "manage", "root", "*");

    public ConnectorDtos.ScanResult scan(ConnectorEntity connector) {
        List<String> high = new ArrayList<>();
        List<String> warn = new ArrayList<>();

        String authType = connector.getAuthType() == null ? "" : connector.getAuthType().toLowerCase(Locale.ROOT);
        List<String> scopes = splitScopes(connector.getDefaultScopes());

        // 1. 授权方式与端点检查
        if (authType.isBlank()) {
            high.add("未声明授权方式");
        }
        if (connector.getAuthorizeUrl() != null && connector.getAuthorizeUrl().startsWith("http://")) {
            high.add("授权端点使用明文 http");
        }
        if (connector.getTokenUrl() != null && connector.getTokenUrl().startsWith("http://")) {
            high.add("token 端点使用明文 http");
        }
        if ("oauth2".equals(authType)) {
            if (!hasText(connector.getAuthorizeUrl())) {
                warn.add("OAuth2 连接器未配置 authorizeUrl，将降级为 API Key 授权");
            }
            if (!hasText(connector.getTokenUrl())) {
                warn.add("OAuth2 连接器未配置 tokenUrl，无法换取真实 token");
            }
        }
        if ("apikey".equals(authType) && !hasText(connector.getToolTemplate())) {
            warn.add("API Key 连接器未声明工具模板，授权后无可注册工具");
        }

        // 2. 授权范围检查
        for (String scope : scopes) {
            String lower = scope.toLowerCase(Locale.ROOT);
            for (String risky : RISKY_SCOPES) {
                if (lower.contains(risky)) {
                    high.add("申请高危授权范围：" + scope);
                    break;
                }
            }
        }
        if (scopes.size() > 10) {
            warn.add("申请授权范围过多（" + scopes.size() + " 项），建议按最小必要收敛");
        }

        String result = !high.isEmpty() ? HIGH : (!warn.isEmpty() ? WARN : PASS);
        List<String> details = new ArrayList<>();
        details.addAll(high);
        details.addAll(warn);
        if (details.isEmpty()) {
            details.add("未发现明文端点、全量权限等风险项");
        }
        return new ConnectorDtos.ScanResult(connector.getId(), result, String.join("；", details), scopes.size());
    }

    /** 授权范围切分：逗号、空格、分号均视为分隔符 */
    private List<String> splitScopes(String raw) {
        List<String> scopes = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return scopes;
        }
        for (String part : raw.split("[,;\\s]+")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                scopes.add(trimmed);
            }
        }
        return scopes;
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}

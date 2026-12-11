package com.omnisynth.sandbox;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.BizException;
import com.omnisynth.config.OmniProperties;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;

/**
 * 沙箱网络出口管控（M1 / T-M1-13 + T-M1-14）。
 *
 * <p>沙箱内所有对外网络访问（HTTP 调用、Socket 连接）在出平台前必须经过本组件校验：
 * <ol>
 *   <li>主机白名单：配置了 allow-hosts 后仅放行白名单内主机（支持 {@code *.example.com} 通配）；</li>
 *   <li>私网 / 回环拦截：默认拦截 127.0.0.1、10.x、172.16-31.x、192.168.x、169.254.x
 *       （链路本地）等地址，防止 SSRF 打内网；</li>
 *   <li>端口黑名单（T-M1-14）：3389(RDP)/5900(VNC)/22(SSH)/445(SMB)/139(NetBIOS) 等
 *       远程控制类端口默认禁止；</li>
 *   <li>远程控制类软件进程黑名单（T-M1-14）：命令级拦截
 *       （TeamViewer / AnyDesk / ToDesk / 向日葵 / RustDesk / VNC 等可执行名）。</li>
 * </ol>
 *
 * <p>所有拦截动作写审计留痕（验收口径：拦截命中率 100%、拦截写审计），
 * 被拦截时抛 403 业务异常，由调用方透出明确原因。</p>
 */
@Component
public class SandboxNetworkPolicy {

    /** 远程控制类软件可执行名黑名单（T-M1-14）：小写匹配，覆盖常见跨平台命名 */
    private static final List<String> REMOTE_CONTROL_SOFTWARE = List.of(
            "teamviewer", "anydesk", "todesk", "rustdesk", "sunlogin", "sunloginclient",
            "oray", "vnc", "vncserver", "vncviewer", "xvnc", "tightvnc", "ultravnc",
            "remcos", "awesun", "g2link", "splashtop", "parsec", "webrtc-remote");

    /** 拦截原因常量 */
    private static final String REASON_PRIVATE = "私网/回环地址禁止访问";
    private static final String REASON_PORT = "端口在黑名单中（远程控制类端口）";
    private static final String REASON_HOST = "主机不在出口白名单内";
    private static final String REASON_SOFTWARE = "远程控制类软件被禁止执行";

    private final OmniProperties properties;
    private final AuditService auditService;

    public SandboxNetworkPolicy(OmniProperties properties, AuditService auditService) {
        this.properties = properties;
        this.auditService = auditService;
    }

    /**
     * 校验一次对外连接（主机 + 端口）。不通过抛 403 并写审计。
     *
     * @param sandboxId 沙箱 ID（审计定位用）
     * @param host      目标主机名 / IP
     * @param port      目标端口
     */
    public void checkConnection(String sandboxId, String host, int port) {
        OmniProperties.Sandbox cfg = properties.getSandbox();
        String reason = null;

        // 1. 主机白名单：非空时仅放行白名单内主机
        if (reason == null && !cfg.getAllowHosts().isBlank() && !hostAllowed(host, cfg.getAllowHosts())) {
            reason = REASON_HOST;
        }
        // 2. 端口黑名单（T-M1-14）
        if (reason == null && blockedPort(port, cfg.getBlockedPorts())) {
            reason = REASON_PORT;
        }
        // 3. 私网 / 回环拦截：仅对 IP 形态主机做地址级判定，域名交给运行时 DNS 后再校验
        if (reason == null && cfg.isBlockPrivate() && isPrivateAddress(host)) {
            reason = REASON_PRIVATE;
        }

        if (reason != null) {
            auditService.record("沙箱网络出口拦截", sandboxId, "沙箱", "拦截",
                    "host=" + host + " port=" + port + " reason=" + reason);
            throw new BizException(403, "沙箱网络出口被拦截：" + reason + "（" + host + ":" + port + "）");
        }
    }

    /**
     * 校验沙箱内命令是否尝试启动远程控制类软件（T-M1-14）。
     * 命中黑名单抛 403 并写审计；返回值仅在放行时有意义（false = 未命中，放行）。
     */
    public boolean checkCommand(String sandboxId, String command) {
        if (command == null || command.isBlank()) {
            return false;
        }
        String lower = command.toLowerCase();
        for (String banned : REMOTE_CONTROL_SOFTWARE) {
            // 以完整单词形式出现在命令中即视为尝试启动（避免误伤包含子串的正常文件名时，
            // 采用路径分隔符 / 空格 / 引号边界的粗粒度匹配）
            if (containsWord(lower, banned)) {
                auditService.record("沙箱远程控制拦截", sandboxId, "沙箱", "拦截",
                        "software=" + banned + " command=" + truncate(command));
                throw new BizException(403, "沙箱内禁止使用远程控制类软件（" + banned + "），已拦截并留痕");
            }
        }
        return false;
    }

    /** 单词级匹配：前后必须是路径分隔符 / 空白 / 引号 / 行首行尾 */
    private boolean containsWord(String text, String word) {
        int idx = text.indexOf(word);
        while (idx >= 0) {
            boolean leftOk = idx == 0 || isBoundary(text.charAt(idx - 1));
            int end = idx + word.length();
            boolean rightOk = end >= text.length() || isBoundary(text.charAt(end));
            if (leftOk && rightOk) {
                return true;
            }
            idx = text.indexOf(word, idx + 1);
        }
        return false;
    }

    private boolean isBoundary(char c) {
        return c == '/' || c == '\\' || c == ' ' || c == '"' || c == '\'' || c == '\t';
    }

    /**
     * 主机是否在白名单内：支持 {@code *.example.com} 通配（匹配一层及以上子域）。
     */
    private boolean hostAllowed(String host, String allowHosts) {
        List<String> rules = new ArrayList<>();
        for (String rule : allowHosts.split(",")) {
            if (!rule.isBlank()) {
                rules.add(rule.strip().toLowerCase());
            }
        }
        if (rules.isEmpty()) {
            return true;
        }
        String target = host.toLowerCase();
        for (String rule : rules) {
            if (rule.startsWith("*.")) {
                String suffix = rule.substring(1); // ".example.com"
                if (target.endsWith(suffix)) {
                    return true;
                }
            } else if (target.equals(rule)) {
                return true;
            }
        }
        return false;
    }

    /** 端口是否在黑名单中 */
    private boolean blockedPort(int port, String blockedPorts) {
        for (String p : blockedPorts.split(",")) {
            try {
                if (Integer.parseInt(p.strip()) == port) {
                    return true;
                }
            } catch (NumberFormatException ignored) {
                // 配置脏数据跳过
            }
        }
        return false;
    }

    /**
     * 判断主机字符串是否为私网 / 回环地址：
     * 回环 127.x、A 类私网 10.x、B 类私网 172.16-31.x、C 类私网 192.168.x、
     * 链路本地 169.254.x、本机 0.0.0.0，以及 IPv6 回环 / 链路本地（fe80::）。
     */
    private boolean isPrivateAddress(String host) {
        if (host == null || host.isBlank()) {
            return false;
        }
        String h = host.strip().toLowerCase();
        if (h.equals("localhost") || h.startsWith("127.") || h.equals("0.0.0.0")
                || h.equals("::1") || h.startsWith("fe80:") || h.startsWith("fc") || h.startsWith("fd")) {
            return true;
        }
        // 仅处理点分 IPv4
        String[] parts = h.split("\\.");
        if (parts.length != 4) {
            return false;
        }
        try {
            int a = Integer.parseInt(parts[0]);
            int b = Integer.parseInt(parts[1]);
            if (a == 10 || a == 192 && b == 168 || a == 169 && b == 254) {
                return true;
            }
            if (a == 172 && b >= 16 && b <= 31) {
                return true;
            }
        } catch (NumberFormatException ignored) {
            // 非纯数字段（可能是域名）交给 DNS 后校验
        }
        return false;
    }

    /** 审计命令截断，避免超长命令撑爆审计详情 */
    private String truncate(String command) {
        return command.length() > 200 ? command.substring(0, 200) + "…" : command;
    }

    /** 供 K8s / Docker 运行时生成网络策略用（组合默认策略） */
    public NetworkPolicy currentPolicy() {
        return NetworkPolicy.defaults(properties.getSandbox());
    }
}

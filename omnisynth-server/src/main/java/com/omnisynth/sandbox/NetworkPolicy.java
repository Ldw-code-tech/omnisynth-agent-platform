package com.omnisynth.sandbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.config.OmniProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * 沙箱出口网络策略（T-M1-13 / T-M1-14 的数据模型）。
 *
 * <p>策略在分配沙箱时序列化写入 {@code os_sandbox.network_policy_json}，
 * 由 K8s NetworkPolicy / Docker 网络规则实际下发；策略对象本身也作为
 * 命令与出站请求的判定依据，保证「策略即事实来源」。</p>
 */
public record NetworkPolicy(
        String mode,
        List<String> allowedHosts,
        boolean blockPrivate,
        List<Integer> blockedPorts
) {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * 由平台配置生成默认策略。
     *
     * @param cfg 沙箱配置
     * @return 策略对象（白名单为空表示不限制主机，但仍受 blockPrivate 约束）
     */
    public static NetworkPolicy defaults(OmniProperties.Sandbox cfg) {
        List<String> hosts = new ArrayList<>();
        if (cfg.getAllowHosts() != null && !cfg.getAllowHosts().isBlank()) {
            for (String host : cfg.getAllowHosts().split(",")) {
                String trimmed = host.trim();
                if (!trimmed.isEmpty()) {
                    hosts.add(trimmed);
                }
            }
        }
        List<Integer> ports = new ArrayList<>();
        if (cfg.getBlockedPorts() != null && !cfg.getBlockedPorts().isBlank()) {
            for (String port : cfg.getBlockedPorts().split(",")) {
                String trimmed = port.trim();
                if (!trimmed.isEmpty()) {
                    try {
                        ports.add(Integer.parseInt(trimmed));
                    } catch (NumberFormatException ignored) {
                        // 配置非法值直接跳过，交由启动期配置校验兜底
                    }
                }
            }
        }
        return new NetworkPolicy("whitelist", hosts, cfg.isBlockPrivate(), ports);
    }

    /** 序列化为 JSON 落库 */
    public String toJson() {
        try {
            return MAPPER.writeValueAsString(this);
        } catch (JsonProcessingException e) {
            // 策略结构固定，序列化失败属于编码错误，降级为空策略并记录日志由调用方处理
            return "{\"mode\":\"whitelist\",\"allowedHosts\":[],\"blockPrivate\":true,\"blockedPorts\":[]}";
        }
    }

    /** 从库中 JSON 还原策略；为空时返回默认拒绝私网的保守策略 */
    public static NetworkPolicy parse(String json) {
        if (json == null || json.isBlank()) {
            return new NetworkPolicy("whitelist", List.of(), true, List.of());
        }
        try {
            return MAPPER.readValue(json, NetworkPolicy.class);
        } catch (JsonProcessingException e) {
            return new NetworkPolicy("whitelist", List.of(), true, List.of());
        }
    }
}

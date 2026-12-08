package com.omnisynth.governance;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

/**
 * 治理中心接口的请求与响应模型。
 */
public final class GovernanceDtos {

    private GovernanceDtos() {
    }

    public record AuditView(String id, String time, String actor, String action, String resource,
                            String resourceType, String result, String ip, String detail) {
    }

    public record SensitiveWordView(String id, String word, String category, String level,
                                    String action, String replacement, String status, String createdAt) {
    }

    public record SensitiveWordRequest(
            @NotBlank @Size(max = 120) String word,
            @Size(max = 20) String category,
            @Size(max = 4) String level,
            @Size(max = 8) String action,
            @Size(max = 40) String replacement,
            @Size(max = 8) String status
    ) {
    }

    public record CheckRequest(@NotBlank String text) {
    }

    /** 敏感词命中项 */
    public record Hit(String word, String level, String action, String replacement, int count) {
    }

    /** 检查结果：是否命中、命中明细与脱敏后的文本 */
    public record CheckResult(boolean hit, List<Hit> hits, String sanitized) {
    }

    public record PolicyView(String id, String name, String level, String scope, String rule,
                             boolean enabled, String createdAt) {
    }

    public record PolicyRequest(
            @NotBlank @Size(max = 120) String name,
            @Size(max = 8) String level,
            @Size(max = 20) String scope,
            String rule,
            Boolean enabled
    ) {
    }

    public record RiskView(String id, String title, String level, String type, String target,
                           String detail, String status, String reporter, String handler,
                           String resolution, String createdAt, String handledAt) {
    }

    public record RiskRequest(
            @NotBlank @Size(max = 160) String title,
            @Size(max = 4) String level,
            @Size(max = 20) String type,
            @Size(max = 160) String target,
            String detail
    ) {
    }

    public record ResolveRequest(@NotBlank @Size(max = 300) String resolution) {
    }

    public record SecretView(String name, String ref, String provider, boolean configured) {
    }

    /** 策略裁决输入：数据级别 + 使用范围 + 角色 + 动作 */
    public record PolicyEvaluateRequest(
            @Size(max = 8) String level,
            @Size(max = 40) String scope,
            @Size(max = 30) String role,
            @Size(max = 60) String action
    ) {
    }

    /** 策略裁决结果：允许/拒绝、命中的策略与理由 */
    public record PolicyDecision(boolean allowed, String effect, String reason,
                                 String policyName, boolean remote) {
    }

    /** 密钥轮换：由平台托管本地密钥文件时可直接写入新值 */
    public record RotateSecretRequest(
            @NotBlank @Size(max = 120) String name,
            @NotBlank String value
    ) {
    }

    /** 治理总览指标 */
    public record StatsView(long audits, long sensitiveWords, long openRisks, long policies,
                            long secretRefs, long configuredSecrets) {
    }

    public record CheckSummary(boolean hit, List<Map<String, Object>> hits) {
    }
}

package com.omnisynth.developer;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 开发者平台 DTO。
 */
public final class DeveloperDtos {

    private DeveloperDtos() {
    }

    public record AppView(String id, String name, String description, String owner,
                          String environment, String endpoint, String status, long calls,
                          int keyCount, String createdAt, String updatedAt,
                          /** 试用次数额度，0 表示不限制（T-M12-07） */
                          int trialCalls,
                          /** 试用 Token 额度，0 表示不限制（T-M12-07） */
                          long trialTokens) {
    }

    public record AppRequest(
            @NotBlank @Size(max = 120) String name,
            @Size(max = 500) String description,
            @Size(max = 300) String endpoint,
            @Size(max = 10) String environment,
            /** 试用次数额度（T-M12-07），0 表示不限制 */
            Integer trialCalls,
            /** 试用 Token 额度（T-M12-07），0 表示不限制 */
            Long trialTokens
    ) {

        /** 兼容旧调用：不带试用额度 */
        public AppRequest(String name, String description, String endpoint, String environment) {
            this(name, description, endpoint, environment, null, null);
        }
    }

    /**
     * 应用更新请求：契约 body 为 { name?, callQuota?, status? }，
     * 兼容携带编辑弹窗的基础信息字段（description/endpoint/environment）。
     * 所有字段可空，空值表示不修改该字段。
     */
    public record AppUpdateRequest(
            @Size(max = 120) String name,
            Long callQuota,
            @Size(max = 10) String status,
            @Size(max = 500) String description,
            @Size(max = 300) String endpoint,
            @Size(max = 10) String environment,
            /** 试用次数额度（T-M12-07），0 表示不限制 */
            Integer trialCalls,
            /** 试用 Token 额度（T-M12-07），0 表示不限制 */
            Long trialTokens
    ) {

        /** 兼容旧调用：不带试用额度 */
        public AppUpdateRequest(String name, Long callQuota, String status, String description,
                                String endpoint, String environment) {
            this(name, callQuota, status, description, endpoint, environment, null, null);
        }
    }

    public record KeyView(String id, String appId, String name, String prefix,
                          String environment, String status, long callQuota, long calls,
                          String createdAt, String lastUsedAt) {
    }

    /** 创建密钥的响应：secret 仅此一次返回 */
    public record KeyCreated(KeyView key, String secret) {
    }

    public record KeyRequest(@Size(max = 60) String name, Long callQuota) {
    }

    public record ScanFinding(String level, String item, String advice) {
    }

    public record ScanResult(int score, List<ScanFinding> findings, String scannedAt) {
    }

    public record BillingView(String appId, String appName, String period, long calls, long tokens,
                              double callUnitPrice, double tokenUnitPrice, double amount,
                              double revenueShareRate, double revenueShare, long callQuota) {
    }

    /** 网关鉴权结果 */
    public record VerifiedApp(DevAppEntity app, AppKeyEntity key) {
    }

    public record UsageRequest(Long tokens) {
    }
}

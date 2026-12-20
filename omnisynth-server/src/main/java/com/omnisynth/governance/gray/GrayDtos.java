package com.omnisynth.governance.gray;

import java.util.List;

/**
 * 灰度治理接口的请求与响应模型（M15）。
 */
public final class GrayDtos {

    private GrayDtos() {
    }

    /** 放量策略视图：比例 + 三级人群白名单 + 当前阶段 */
    public record ReleaseView(
            String id,
            String targetType,
            String targetId,
            String targetName,
            String status,
            String grayVersion,
            String baselineVersion,
            int ratio,
            List<String> whiteTenants,
            List<String> whiteRoles,
            List<String> whiteUsers,
            String operator,
            String lastAdjustedAt,
            String updatedAt
    ) {
    }

    /**
     * 放量策略调整请求。
     *
     * <p>ratio 与三个白名单都是「可空表示不改」，便于前端只提交滑块
     * 或只提交人群选择，避免整表覆盖把另一维度清空。</p>
     */
    public record ReleaseRequest(
            Integer ratio,
            List<String> whiteTenants,
            List<String> whiteRoles,
            List<String> whiteUsers,
            String reason
    ) {
    }

    /** 一键全量 / 一键回滚请求 */
    public record ActionRequest(String reason) {
    }

    /** 放量变更流水的视图 */
    public record LogView(
            String id,
            String action,
            Integer ratioBefore,
            Integer ratioAfter,
            List<String> audienceBefore,
            List<String> audienceAfter,
            String operator,
            String reason,
            String createdAt
    ) {
    }

    /**
     * 路由判定结果：网关按此决定这次调用走灰度版本还是基线版本。
     *
     * <p>reasons 记录命中链路，便于「白名单命中准确」的验收与线上排障。</p>
     */
    public record RouteDecision(
            boolean gray,
            int ratio,
            String reason,
            String targetVersion
    ) {
    }

    /** 灰度观测：灰度组 vs 基线组的同口径指标对比 */
    public record ObservationView(
            String targetType,
            String targetId,
            String targetName,
            String grayVersion,
            String baselineVersion,
            int ratio,
            MetricSide gray,
            MetricSide baseline,
            List<String> notes
    ) {
    }

    /** 一侧指标：成功率 / 平均耗时 / 成本 / 差评率 */
    public record MetricSide(
            String label,
            long total,
            long success,
            double successRate,
            double avgLatencyMs,
            double totalCost,
            long negativeCount,
            double negativeRate
    ) {
    }
}

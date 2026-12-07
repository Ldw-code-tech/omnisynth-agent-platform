package com.omnisynth.square;

import com.omnisynth.workflow.dto.WorkflowCardDto;

/**
 * 榜单条目：用量排行与满意度排行共用。
 *
 * @param rank       名次，从 1 开始
 * @param type       资产类型：WORKFLOW / AGENT
 * @param id         资产 ID
 * @param name       资产名称
 * @param domain     业务域
 * @param owner      责任人
 * @param calls      调用/运行次数
 * @param successRate 成功率
 * @param avgCostMs  平均耗时
 */
public record RankingItemDto(
        int rank,
        String type,
        String id,
        String name,
        String domain,
        String owner,
        long calls,
        double successRate,
        long avgCostMs
) {
    /** 从工作流卡片转换，保持榜单与广场同一口径 */
    public static RankingItemDto ofWorkflow(int rank, WorkflowCardDto card) {
        return new RankingItemDto(rank, "WORKFLOW", card.id(), card.name(), card.domain(),
                card.owner(), card.runs(), card.successRate(), card.avgCostMs());
    }
}

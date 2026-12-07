package com.omnisynth.workflow.dto;

/**
 * 工作流卡片视图：广场、列表、排行共用，字段精简便于前端直接渲染。
 */
public record WorkflowCardDto(
        String id,
        String name,
        String description,
        String domain,
        String owner,
        String priority,
        String status,
        String version,
        int nodeCount,
        int edgeCount,
        boolean hitl,
        long runs,
        double successRate,
        long avgCostMs,
        String trigger,
        String updatedAt,
        boolean subscribed
) {
}

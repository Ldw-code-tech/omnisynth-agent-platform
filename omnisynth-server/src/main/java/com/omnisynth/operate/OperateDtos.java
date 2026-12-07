package com.omnisynth.operate;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 运营中心接口的请求与响应模型。
 */
public final class OperateDtos {

    private OperateDtos() {
    }

    public record AnnouncementView(String id, String title, String type, String publishedAt,
                                   String publisher, String content) {
    }

    public record AnnouncementRequest(
            @NotBlank @Size(max = 160) String title,
            @Size(max = 20) String type,
            String content
    ) {
    }

    /** SLA 指标：来自真实执行记录与 MCP 调用统计 */
    public record SlaView(
            long totalRuns,
            long successRuns,
            long failedRuns,
            long runningRuns,
            long waitingRuns,
            double successRate,
            long avgDurationMs,
            long p95DurationMs,
            long mcpCalls,
            double mcpSuccessRate,
            List<WorkflowRank> topWorkflows
    ) {
    }

    public record WorkflowRank(String workflowId, String workflowName, long runs, double successRate) {
    }
}

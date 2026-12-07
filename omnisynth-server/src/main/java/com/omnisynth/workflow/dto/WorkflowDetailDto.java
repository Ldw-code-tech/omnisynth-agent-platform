package com.omnisynth.workflow.dto;

import com.omnisynth.workflow.WorkflowDsl;

import java.util.List;

/**
 * 工作流详情：卡片信息 + 画布节点/连线 + 版本链。
 *
 * <p>广场详情页与编辑器加载共用该结构，保证两处看到的是同一份 DSL。</p>
 */
public record WorkflowDetailDto(
        WorkflowCardDto card,
        List<WorkflowDsl.DslNode> nodes,
        List<WorkflowDsl.DslEdge> edges,
        List<VersionItem> versions
) {
    /** 版本链条目 */
    public record VersionItem(String version, String savedAt, String operator, String note) {
    }
}

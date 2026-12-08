package com.omnisynth.approval;

import java.util.List;

/**
 * 审批中心 DTO。
 */
public final class ApprovalDtos {

    private ApprovalDtos() {
    }

    /** 审批单视图 */
    public record View(
            String id,
            String targetType,
            String targetId,
            String targetName,
            String targetVersion,
            String applicant,
            String status,
            String reviewer,
            String reviewedAt,
            String opinion,
            String snapshotJson,
            String createdAt
    ) {
    }

    /** 审批结论请求：通过时意见可选，驳回时必填 */
    public record DecisionRequest(String opinion) {
    }

    /** 分页结果：服务端分页 + 关键词过滤 */
    public record PageView(List<View> records, long total, int page, int size) {
    }
}

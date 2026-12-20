package com.omnisynth.tuning;

import jakarta.validation.constraints.NotBlank;

import java.util.List;

/**
 * 模型调优闭环 DTO（数据回流 / 标注 / 微调 / 闭环）。
 */
public final class TuningDtos {

    private TuningDtos() {
    }

    // ---------------- 回流样本 ----------------

    /** 手动回流：从指定会话或执行中提取样本（自动回流由后端在评价提交后触发） */
    public record FeedbackRequest(
            @NotBlank(message = "来源类型不能为空") String sourceType,
            @NotBlank(message = "来源 ID 不能为空") String sourceId,
            /** 点赞 / 采纳 / 纠错 */
            @NotBlank(message = "回流信号不能为空") String feedbackType,
            String inputText,
            String outputText,
            String expectText,
            String scene
    ) {
    }

    public record SampleView(
            String id,
            String sourceType,
            String sourceId,
            String sourceFeedbackId,
            String sessionId,
            String agentId,
            String feedbackType,
            String inputText,
            String outputText,
            String expectText,
            int qualityScore,
            String status,
            String scene,
            String owner,
            String createdAt
    ) {
    }

    public record SampleStatsView(
            long total,
            long likes,
            long adopted,
            long corrections,
            long ready,
            long pendingAnnotation,
            double readyRate
    ) {
    }

    // ---------------- 标注 ----------------

    public record AssignRequest(
            @NotBlank(message = "样本 ID 不能为空") String sampleId,
            @NotBlank(message = "标注人不能为空") String assignee,
            String deadline
    ) {
    }

    public record SubmitRequest(
            @NotBlank(message = "标注任务 ID 不能为空") String annotationId,
            String resultText,
            /** 好 / 差 / 修正 */
            String judge
    ) {
    }

    public record ReviewRequest(
            @NotBlank(message = "标注任务 ID 不能为空") String annotationId,
            /** true 通过，false 驳回 */
            boolean approved,
            String comment
    ) {
    }

    public record AnnotationView(
            String id,
            String sampleId,
            String sampleInput,
            String sampleOutput,
            String sampleExpect,
            String feedbackType,
            String assignee,
            String assignedBy,
            String resultText,
            String judge,
            String status,
            String reviewer,
            String reviewComment,
            int rejectCount,
            String deadline,
            String createdAt
    ) {
    }

    // ---------------- 微调 ----------------

    public record FinetuneRequest(
            @NotBlank(message = "任务名称不能为空") String name,
            String baseModel,
            String sampleScope,
            String trainingParams,
            /** 可选：关联智能体，闭环最后一步（灰度验证）据此判定是否已进入灰度 */
            String agentId
    ) {
        /** 兼容只有四个参数的老调用 */
        public FinetuneRequest(String name, String baseModel, String sampleScope, String trainingParams) {
            this(name, baseModel, sampleScope, trainingParams, null);
        }
    }

    public record FinetuneView(
            String id,
            String name,
            String baseModel,
            String sampleScope,
            int sampleCount,
            String provider,
            String providerJobId,
            String stage,
            String trainingParams,
            String metrics,
            String suggestion,
            String chartJson,
            String failureReason,
            String owner,
            String createdAt
    ) {
    }

    // ---------------- 闭环联动 ----------------

    /**
     * 闭环推进结果：回流 → 评测集 → 版本 → 灰度，每一步都带状态与说明，
     * 前端按步骤渲染时间轴，未打通的一步明确显示「未就绪」而不是假装成功。
     */
    public record LoopStepView(
            String step,
            String name,
            String status,
            String detail
    ) {
    }

    public record LoopView(
            String jobId,
            String traceId,
            List<LoopStepView> steps,
            boolean finished
    ) {
    }

    /** 回流样本同步评测用例的结果：created 为本次新增条数，重复同步返回 0 */
    public record EvalSyncResult(
            String jobId,
            int created
    ) {
    }
}

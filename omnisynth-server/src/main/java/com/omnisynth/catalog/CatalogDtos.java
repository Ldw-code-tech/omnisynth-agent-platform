package com.omnisynth.catalog;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 组件中心与原子库 DTO。
 */
public final class CatalogDtos {

    private CatalogDtos() {
    }

    /**
     * SKILL.md 导入请求（T-M3-02）。
     *
     * @param content   SKILL.md 全文
     * @param overwrite 已存在同别名技能时是否覆盖
     */
    public record SkillImportRequest(
            @NotBlank String content,
            Boolean overwrite
    ) {
    }

    /**
     * SKILL.md 导入结果：回传解析出的元数据与告警，
     * 便于前端「创建即预览」直接渲染，不必再请求一次详情。
     */
    public record SkillImportResult(
            String componentId,
            SkillMeta skillMeta,
            String description,
            String category,
            String version,
            List<String> warnings
    ) {
    }

    public record ComponentView(
            String id,
            String name,
            String category,
            String version,
            String description,
            List<String> dependencies,
            long calls,
            double successRate,
            String status,
            String updatedAt,
            /** 技能元数据；null 表示普通组件（存量组件全部为 null） */
            SkillMeta skillMeta
    ) {
        /** 是否技能形态，便于前端列表直接按卡片类型筛选 */
        public boolean skill() {
            return skillMeta != null && skillMeta.isSkill();
        }
    }

    public record ComponentRequest(
            @NotBlank @Size(max = 120) String name,
            @NotBlank String category,
            @Size(max = 16) String version,
            @Size(max = 500) String description,
            List<String> dependencies,
            String status,
            Long calls,
            Double successRate,
            /** 技能元数据；null 表示保持原状，避免只改描述时误清空技能配置 */
            SkillMeta skillMeta
    ) {
    }

    public record AtomView(
            String id,
            String name,
            String category,
            String engine,
            String description,
            String version,
            long calls,
            long p95,
            double successRate,
            String status,
            String updatedAt
    ) {
    }

    public record AtomRequest(
            @NotBlank @Size(max = 120) String name,
            @NotBlank String category,
            @Size(max = 80) String engine,
            @Size(max = 500) String description,
            @Size(max = 16) String version,
            String status,
            Long calls,
            Long p95,
            Double successRate
    ) {
    }

    /** 原子执行请求（T-M3-04）：入参按原子输入契约给出，缺 key 即用默认值 */
    public record AtomRunRequest(@NotBlank String atomId, java.util.Map<String, Object> input) {
    }

    /** 原子执行结果：输出体 + 真实耗时 + 使用模型，便于前端展示真实链路 */
    public record AtomRunResult(
            String atomId,
            String atomName,
            String category,
            java.util.Map<String, Object> output,
            long costMs,
            String modelRef,
            int hitCount
    ) {
    }

    /**
     * 技能执行请求（T-M3-05）：componentId 与 alias 二选一。
     *
     * @param componentId 组件 ID，页面按卡片执行时使用
     * @param alias       技能别名，对话里 @ 指定时使用
     * @param input       符合技能输入契约的入参
     */
    public record SkillRunRequest(String componentId, String alias, java.util.Map<String, Object> input) {
    }

    /** 技能执行结果视图：runtime 回传便于前端决定是展示结果还是跳执行详情 */
    public record SkillRunResultView(
            String componentId,
            String alias,
            String runtime,
            java.util.Map<String, Object> output,
            long costMs,
            String executionId,
            java.util.List<String> warnings
    ) {
        public static SkillRunResultView of(SkillExecutionService.SkillRunResult result) {
            return new SkillRunResultView(result.componentId(), result.alias(),
                    result.runtime() == null ? null : result.runtime().name(),
                    result.output(), result.costMs(), result.executionId(), result.warnings());
        }
    }

    /**
     * 技能广场卡片（T-M3-06）。
     *
     * <p>与组件卡片同口径（calls / successRate / status 取自同一组件记录），
     * 额外补技能专属字段，避免前端为了展示技能再查一次详情。</p>
     */
    public record SkillCardView(
            String componentId,
            String name,
            String alias,
            String category,
            String version,
            String description,
            String runtime,
            String runtimeTarget,
            java.util.List<String> triggers,
            int inputCount,
            int outputCount,
            long calls,
            double successRate,
            String status,
            java.util.List<String> skillDependencies,
            String updatedAt
    ) {
    }

    /** 技能广场总览：分类计数用于筛选器角标，避免前端自行聚合 */
    public record SkillSquareView(
            long total,
            java.util.Map<String, Long> categoryCounts,
            java.util.List<SkillCardView> items
    ) {
    }

    /** 技能上架扫描请求（T-M3-12）：content 为空时按组件已有元数据扫描 */
    public record SkillScanRequest(String content) {
    }

    /** 技能上下架请求（T-M3-15）：仅接受 已下架 / 待上架，上架走审批 */
    public record SkillStatusRequest(String status) {
    }

    /** 技能上架提交结果（T-M3-11）：返回审批单号，前端据此跳转审批中心 */
    public record SkillSubmitView(
            String componentId,
            String alias,
            String approvalId,
            String status
    ) {
    }

    public record StatsView(long components, long atoms, long online, long calls) {
    }
}

package com.omnisynth.square;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 广场运营 DTO（M12）。
 *
 * <p>统一用 {@code subjectType + subjectId} 定位资产，避免为智能体/工作流/技能
 * 各写一套评分评论接口。</p>
 */
public final class SquareDtos {

    private SquareDtos() {
    }

    /** 资产类型常量 */
    public static final String SUBJECT_AGENT = "AGENT";
    public static final String SUBJECT_WORKFLOW = "WORKFLOW";
    public static final String SUBJECT_SKILL = "SKILL";

    /* ============================ 评分 ============================ */

    public record RatingRequest(
            @NotBlank @Size(max = 16) String subjectType,
            @NotBlank @Size(max = 64) String subjectId,
            @Min(1) @Max(5) int score,
            @Size(max = 255) String tags) {
    }

    /** 单个资产的评分汇总，卡片与详情共用同一口径 */
    public record RatingSummary(
            String subjectType,
            String subjectId,
            double average,
            long count,
            int myScore,
            List<String> topTags) {
    }

    /* ============================ 评论 ============================ */

    public record CommentRequest(
            @NotBlank @Size(max = 16) String subjectType,
            @NotBlank @Size(max = 64) String subjectId,
            @Size(max = 64) String parentId,
            @NotBlank @Size(max = 2000) String content) {
    }

    public record CommentView(
            String id,
            String subjectType,
            String subjectId,
            String parentId,
            String owner,
            String role,
            String content,
            String replyTo,
            String status,
            LocalDateTime createdAt,
            List<CommentView> replies) {
    }

    public record CommentPage(List<CommentView> items, long total) {
    }

    /* ============================ 榜单 ============================ */

    /** 榜单条目：三榜共用，按 type 区分 */
    public record SquareRankItem(
            int rank,
            String type,
            String subjectType,
            String subjectId,
            String name,
            String domain,
            String owner,
            long calls,
            double rating,
            long ratingCount,
            long installs,
            LocalDateTime updatedAt) {
    }

    /* ============================ 场景包 ============================ */

    public record SceneItem(String type, String id, String name) {
    }

    public record ScenePackageView(
            String id,
            String name,
            String description,
            String category,
            String coverColor,
            List<SceneItem> items,
            long installs,
            String status,
            String owner,
            boolean installed,
            LocalDateTime updatedAt) {
    }

    public record ScenePackageRequest(
            @NotBlank @Size(max = 120) String name,
            @Size(max = 500) String description,
            @Size(max = 40) String category,
            @Size(max = 20) String coverColor,
            List<SceneItem> items) {
    }

    public record SceneInstallResult(String packageId, int installed, int skipped, String message) {
    }

    /* ============================ 一键复制 ============================ */

    public record CloneResult(String subjectType, String id, String name, String credit) {
    }

    /* ============================ 试用额度 ============================ */

    public record TrialQuota(
            String subjectType,
            String subjectId,
            int limitCalls,
            int usedCalls,
            long limitTokens,
            long usedTokens,
            boolean exhausted) {
    }
}

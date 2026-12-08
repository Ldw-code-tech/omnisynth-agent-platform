package com.omnisynth.feedback;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

import java.util.List;

/**
 * 反馈中心 DTO。
 */
public final class FeedbackDtos {

    private FeedbackDtos() {
    }

    public record CreateRequest(
            @NotBlank(message = "会话 ID 不能为空") String sessionId,
            @Min(value = 1, message = "评分最低 1 分")
            @Max(value = 5, message = "评分最高 5 分") int rating,
            List<String> tags,
            String comment
    ) {
    }

    public record View(
            String id,
            String sessionId,
            String agentId,
            String agentName,
            String userId,
            int rating,
            List<String> tags,
            String comment,
            String createdAt
    ) {
    }

    /** 满意度统计：平均分与好评率用于运营与智能体排序 */
    public record StatsView(
            long total,
            double averageRating,
            long positive,
            long negative,
            double positiveRate
    ) {
    }
}

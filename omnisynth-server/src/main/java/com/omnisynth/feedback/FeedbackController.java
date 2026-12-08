package com.omnisynth.feedback;

import com.omnisynth.common.ApiResult;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 反馈中心接口：会话评价与满意度统计。
 */
@RestController
@RequestMapping("/api/v1/feedback")
public class FeedbackController {

    private final FeedbackService feedbackService;

    public FeedbackController(FeedbackService feedbackService) {
        this.feedbackService = feedbackService;
    }

    @PostMapping
    public ApiResult<FeedbackDtos.View> create(@Valid @RequestBody FeedbackDtos.CreateRequest request) {
        return ApiResult.ok(feedbackService.create(request));
    }

    /** scope=mine 我的评价 / all 全部（管理员或审计） */
    @GetMapping
    public ApiResult<List<FeedbackDtos.View>> list(@RequestParam(required = false) String scope) {
        return ApiResult.ok(feedbackService.list(scope));
    }

    @GetMapping("/stats")
    public ApiResult<FeedbackDtos.StatsView> stats() {
        return ApiResult.ok(feedbackService.stats());
    }
}

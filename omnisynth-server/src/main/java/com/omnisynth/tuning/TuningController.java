package com.omnisynth.tuning;

import com.omnisynth.common.ApiResult;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 模型调优闭环接口（M13）。
 *
 * <p>/api/v1/tuning/samples 数据回流样本；/annotations 标注任务；/finetune 微调任务；
 * /loop 闭环追踪。样本、标注、微调共用一条链路，接口分资源而非分页面。</p>
 */
@RestController
@RequestMapping("/api/v1/tuning")
public class TuningController {

    private final DataFeedbackService dataFeedbackService;
    private final AnnotationService annotationService;
    private final FinetuneService finetuneService;
    private final LoopService loopService;

    public TuningController(DataFeedbackService dataFeedbackService,
                            AnnotationService annotationService,
                            FinetuneService finetuneService,
                            LoopService loopService) {
        this.dataFeedbackService = dataFeedbackService;
        this.annotationService = annotationService;
        this.finetuneService = finetuneService;
        this.loopService = loopService;
    }

    // ---------------- 数据回流 ----------------

    /** 触发回流采集：sourceType 为空表示对话 + 任务全量，重复执行幂等 */
    @PostMapping("/samples/collect")
    public ApiResult<Integer> collect(@RequestParam(required = false) String sourceType) {
        return ApiResult.ok(dataFeedbackService.collect(sourceType));
    }

    @GetMapping("/samples")
    public ApiResult<List<TuningDtos.SampleView>> samples(@RequestParam(required = false) String status,
                                                          @RequestParam(required = false) String feedbackType) {
        return ApiResult.ok(dataFeedbackService.samples(status, feedbackType));
    }

    @GetMapping("/samples/stats")
    public ApiResult<TuningDtos.SampleStatsView> sampleStats() {
        return ApiResult.ok(dataFeedbackService.stats());
    }

    /** 手动补录一条样本（运营在会话回放中发现高价值对话时使用） */
    @PostMapping("/samples")
    public ApiResult<TuningDtos.SampleView> createSample(
            @Valid @RequestBody TuningDtos.FeedbackRequest request) {
        return ApiResult.ok(dataFeedbackService.createManual(request));
    }

    @PostMapping("/samples/{id}/discard")
    public ApiResult<TuningDtos.SampleView> discard(@PathVariable String id,
                                                    @RequestParam(required = false) String reason) {
        return ApiResult.ok(dataFeedbackService.discard(id, reason));
    }

    // ---------------- 标注 ----------------

    @PostMapping("/annotations")
    public ApiResult<TuningDtos.AnnotationView> assign(
            @Valid @RequestBody TuningDtos.AssignRequest request) {
        return ApiResult.ok(annotationService.assign(request));
    }

    @GetMapping("/annotations")
    public ApiResult<List<TuningDtos.AnnotationView>> annotations(
            @RequestParam(required = false, defaultValue = "all") String scope,
            @RequestParam(required = false) String status) {
        return ApiResult.ok(annotationService.list(scope, status));
    }

    @PostMapping("/annotations/submit")
    public ApiResult<TuningDtos.AnnotationView> submit(
            @Valid @RequestBody TuningDtos.SubmitRequest request) {
        return ApiResult.ok(annotationService.submit(request));
    }

    @PostMapping("/annotations/review")
    public ApiResult<TuningDtos.AnnotationView> review(
            @Valid @RequestBody TuningDtos.ReviewRequest request) {
        return ApiResult.ok(annotationService.review(request));
    }

    // ---------------- 微调 ----------------

    /** 预置 SFT 任务模型 */
    @GetMapping("/finetune/presets")
    public ApiResult<List<TuningDtos.FinetuneView>> presets() {
        return ApiResult.ok(finetuneService.presets());
    }

    @GetMapping("/finetune")
    public ApiResult<List<TuningDtos.FinetuneView>> jobs() {
        return ApiResult.ok(finetuneService.jobs());
    }

    @PostMapping("/finetune")
    public ApiResult<TuningDtos.FinetuneView> createJob(
            @Valid @RequestBody TuningDtos.FinetuneRequest request) {
        return ApiResult.ok(finetuneService.create(request));
    }

    @PostMapping("/finetune/{id}/advance")
    public ApiResult<TuningDtos.FinetuneView> advance(@PathVariable String id,
                                                      @RequestParam String stage) {
        return ApiResult.ok(finetuneService.advance(id, stage));
    }

    /** 从训练平台同步真实进度（T-M13-04），未配置平台时明确报冲突 */
    @PostMapping("/finetune/{id}/sync")
    public ApiResult<TuningDtos.FinetuneView> sync(@PathVariable String id) {
        return ApiResult.ok(finetuneService.sync(id));
    }

    // ---------------- 闭环联动 ----------------

    @GetMapping("/loop/{jobId}")
    public ApiResult<TuningDtos.LoopView> loop(@PathVariable String jobId) {
        return ApiResult.ok(loopService.trace(jobId));
    }

    @PostMapping("/loop/{jobId}/apply")
    public ApiResult<TuningDtos.LoopStepView> apply(@PathVariable String jobId,
                                                    @RequestParam String agentId) {
        return ApiResult.ok(loopService.applyToAgent(jobId, agentId));
    }

    /** 回流样本同步为评测用例（T-M13-05 第二步），幂等：重复同步不重复建 */
    @PostMapping("/loop/{jobId}/sync-eval")
    public ApiResult<TuningDtos.EvalSyncResult> syncEval(@PathVariable String jobId) {
        return ApiResult.ok(new TuningDtos.EvalSyncResult(jobId, loopService.syncEvalCases(jobId)));
    }
}

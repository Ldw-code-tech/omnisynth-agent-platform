package com.omnisynth.square;

import com.omnisynth.common.ApiResult;
import com.omnisynth.workflow.dto.WorkflowCardDto;
import com.omnisynth.workflow.dto.WorkflowDetailDto;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 工作流广场与草稿箱接口（P2-G）。
 */
@RestController
@RequestMapping("/api/v1")
public class SquareController {

    private final SquareService squareService;
    private final SquareRatingService ratingService;
    private final SquareRankService rankService;
    private final ScenePackageService scenePackageService;
    private final SquareCloneService cloneService;
    private final SquareTrialService trialService;

    public SquareController(SquareService squareService, SquareRatingService ratingService,
                            SquareRankService rankService, ScenePackageService scenePackageService,
                            SquareCloneService cloneService, SquareTrialService trialService) {
        this.squareService = squareService;
        this.ratingService = ratingService;
        this.rankService = rankService;
        this.scenePackageService = scenePackageService;
        this.cloneService = cloneService;
        this.trialService = trialService;
    }

    /** 工作流广场检索 */
    @GetMapping("/workflow-square")
    public ApiResult<List<WorkflowCardDto>> list(@RequestParam(required = false) String kw,
                                                 @RequestParam(required = false) String domain,
                                                 @RequestParam(required = false) String status,
                                                 @RequestParam(defaultValue = "false") boolean subscribed) {
        return ApiResult.ok(squareService.list(kw, domain, status, subscribed));
    }

    /** 工作流广场详情 */
    @GetMapping("/workflow-square/{id}")
    public ApiResult<WorkflowDetailDto> detail(@PathVariable String id) {
        return ApiResult.ok(squareService.detail(id));
    }

    /** 订阅 / 取消订阅：POST 订阅，DELETE 取消 */
    @PostMapping("/workflow-square/{id}/subscribe")
    public ApiResult<Map<String, Boolean>> subscribe(@PathVariable String id) {
        return ApiResult.ok(Map.of("subscribed", squareService.toggleSubscribe(id, true)));
    }

    @DeleteMapping("/workflow-square/{id}/subscribe")
    public ApiResult<Map<String, Boolean>> unsubscribe(@PathVariable String id) {
        return ApiResult.ok(Map.of("subscribed", squareService.toggleSubscribe(id, false)));
    }

    /** 用量排行：按运行次数排序 */
    @GetMapping("/workflow-square/rankings")
    public ApiResult<List<RankingItemDto>> rankings(@RequestParam(defaultValue = "10") int limit) {
        return ApiResult.ok(squareService.rankings(limit));
    }

    /** 我的草稿 */
    @GetMapping("/drafts")
    public ApiResult<List<WorkflowCardDto>> drafts() {
        return ApiResult.ok(squareService.myDrafts());
    }

    /** 删除草稿 */
    @DeleteMapping("/drafts/{workflowId}")
    public ApiResult<Void> deleteDraft(@PathVariable String workflowId) {
        squareService.deleteDraft(workflowId);
        return ApiResult.ok();
    }

    /* ============================ M12 广场运营 ============================ */

    /** 提交评分（T-M12-02）：同一用户对同一资产重复提交按更新处理 */
    @PostMapping("/square/ratings")
    public ApiResult<SquareDtos.RatingSummary> rate(@Valid @RequestBody SquareDtos.RatingRequest request) {
        return ApiResult.ok(ratingService.rate(request));
    }

    /** 单个资产评分汇总 */
    @GetMapping("/square/ratings/{subjectType}/{subjectId}")
    public ApiResult<SquareDtos.RatingSummary> ratingSummary(@PathVariable String subjectType,
                                                             @PathVariable String subjectId) {
        return ApiResult.ok(ratingService.summary(subjectType, subjectId));
    }

    /** 批量评分汇总：卡片列表一次取全，避免 N+1 */
    @GetMapping("/square/ratings")
    public ApiResult<Map<String, SquareDtos.RatingSummary>> ratingMap(@RequestParam String subjectType) {
        return ApiResult.ok(ratingService.summaryOf(subjectType));
    }

    /** 评论列表（T-M12-02） */
    @GetMapping("/square/comments/{subjectType}/{subjectId}")
    public ApiResult<SquareDtos.CommentPage> comments(@PathVariable String subjectType,
                                                      @PathVariable String subjectId) {
        return ApiResult.ok(ratingService.comments(subjectType, subjectId));
    }

    /** 发表评论或回复 */
    @PostMapping("/square/comments")
    public ApiResult<SquareDtos.CommentView> comment(@Valid @RequestBody SquareDtos.CommentRequest request) {
        return ApiResult.ok(ratingService.comment(request));
    }

    /** 开发者官方回复 */
    @PostMapping("/square/comments/{commentId}/reply")
    public ApiResult<SquareDtos.CommentView> reply(@PathVariable String commentId,
                                                   @RequestBody Map<String, String> body) {
        return ApiResult.ok(ratingService.replyAsDeveloper(commentId, body.get("content")));
    }

    /** 隐藏评论：仅资产开发者 */
    @DeleteMapping("/square/comments/{commentId}")
    public ApiResult<Void> hideComment(@PathVariable String commentId) {
        ratingService.hideComment(commentId);
        return ApiResult.ok();
    }

    /** 广场榜单（T-M12-03）：hot / new / rating */
    @GetMapping("/square/rankings")
    public ApiResult<List<SquareDtos.SquareRankItem>> squareRankings(
            @RequestParam(defaultValue = "hot") String type,
            @RequestParam(defaultValue = "10") int limit) {
        return ApiResult.ok(rankService.rankings(type, limit));
    }

    /** 场景包列表（T-M12-04） */
    @GetMapping("/square/scenes")
    public ApiResult<List<SquareDtos.ScenePackageView>> scenes(
            @RequestParam(required = false) String category,
            @RequestParam(defaultValue = "false") boolean includeOffline) {
        return ApiResult.ok(scenePackageService.list(category, includeOffline));
    }

    /** 新建场景包 */
    @PostMapping("/square/scenes")
    public ApiResult<SquareDtos.ScenePackageView> createScene(
            @Valid @RequestBody SquareDtos.ScenePackageRequest request) {
        return ApiResult.ok(scenePackageService.create(request));
    }

    /** 更新场景包 */
    @PutMapping("/square/scenes/{id}")
    public ApiResult<SquareDtos.ScenePackageView> updateScene(@PathVariable String id,
                                                              @Valid @RequestBody SquareDtos.ScenePackageRequest request) {
        return ApiResult.ok(scenePackageService.update(id, request));
    }

    /** 场景包上架 / 下架 */
    @PostMapping("/square/scenes/{id}/status")
    public ApiResult<SquareDtos.ScenePackageView> changeSceneStatus(@PathVariable String id,
                                                                    @RequestBody Map<String, String> body) {
        return ApiResult.ok(scenePackageService.changeStatus(id, body.get("status")));
    }

    /** 删除场景包（需先下架） */
    @DeleteMapping("/square/scenes/{id}")
    public ApiResult<Void> deleteScene(@PathVariable String id) {
        scenePackageService.delete(id);
        return ApiResult.ok();
    }

    /** 一键安装场景包 */
    @PostMapping("/square/scenes/{id}/install")
    public ApiResult<SquareDtos.SceneInstallResult> installScene(@PathVariable String id) {
        return ApiResult.ok(scenePackageService.install(id));
    }

    /** 一键复制为草稿（T-M12-05） */
    @PostMapping("/square/clone/{subjectType}/{subjectId}")
    public ApiResult<SquareDtos.CloneResult> clone(@PathVariable String subjectType,
                                                   @PathVariable String subjectId) {
        return ApiResult.ok(cloneService.cloneToDraft(subjectType, subjectId));
    }

    /** 查询试用额度（T-M12-07） */
    @GetMapping("/square/trials/{subjectType}/{subjectId}")
    public ApiResult<SquareDtos.TrialQuota> trialQuota(@PathVariable String subjectType,
                                                       @PathVariable String subjectId,
                                                       @RequestParam(required = false) String appId) {
        return ApiResult.ok(trialService.quota(subjectType, subjectId, appId));
    }

    /** 消耗一次试用额度，超额时返回 409 */
    @PostMapping("/square/trials/{subjectType}/{subjectId}/consume")
    public ApiResult<SquareDtos.TrialQuota> consumeTrial(@PathVariable String subjectType,
                                                         @PathVariable String subjectId,
                                                         @RequestParam(required = false) String appId,
                                                         @RequestParam(defaultValue = "0") long tokens) {
        return ApiResult.ok(trialService.consume(subjectType, subjectId, appId, tokens));
    }
}

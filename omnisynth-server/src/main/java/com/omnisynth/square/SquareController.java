package com.omnisynth.square;

import com.omnisynth.common.ApiResult;
import com.omnisynth.workflow.dto.WorkflowCardDto;
import com.omnisynth.workflow.dto.WorkflowDetailDto;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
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

    public SquareController(SquareService squareService) {
        this.squareService = squareService;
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
}

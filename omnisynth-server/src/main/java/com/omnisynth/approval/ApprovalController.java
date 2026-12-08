package com.omnisynth.approval;

import com.omnisynth.common.ApiResult;
import com.omnisynth.common.BizException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 发布审批中心接口。
 *
 * <p>与运行期 HITL 待确认任务完全独立：本接口只处理智能体 / 工作流的上架审批。</p>
 */
@RestController
@RequestMapping("/api/v1/approvals")
public class ApprovalController {

    private final ApprovalService approvalService;

    public ApprovalController(ApprovalService approvalService) {
        this.approvalService = approvalService;
    }

    /** 审批列表：pending 待我审批 / processed 我已处理 / mine 我发起的 / all 全部 */
    @GetMapping
    public ApiResult<List<ApprovalDtos.View>> list(@RequestParam(required = false) String scope) {
        return ApiResult.ok(approvalService.list(scope));
    }

    /** 分页 + 关键词检索：审批列表数据量较大时使用 */
    @GetMapping("/page")
    public ApiResult<ApprovalDtos.PageView> page(@RequestParam(required = false) String scope,
                                                 @RequestParam(defaultValue = "1") int page,
                                                 @RequestParam(defaultValue = "10") int size,
                                                 @RequestParam(required = false) String keyword) {
        return ApiResult.ok(approvalService.page(scope, page, size, keyword));
    }

    /** 审批通过 */
    @PostMapping("/{id}/approve")
    public ApiResult<ApprovalDtos.View> approve(@PathVariable String id,
                                                @RequestBody(required = false) ApprovalDtos.DecisionRequest request) {
        return ApiResult.ok(approvalService.approve(id, request == null ? null : request.opinion()));
    }

    /** 审批驳回：意见必填 */
    @PostMapping("/{id}/reject")
    public ApiResult<ApprovalDtos.View> reject(@PathVariable String id,
                                               @RequestBody(required = false) ApprovalDtos.DecisionRequest request) {
        if (request == null) {
            throw BizException.badRequest("驳回必须填写审批意见");
        }
        return ApiResult.ok(approvalService.reject(id, request.opinion()));
    }

    /** 申请人撤回 */
    @PostMapping("/{id}/withdraw")
    public ApiResult<ApprovalDtos.View> withdraw(@PathVariable String id) {
        return ApiResult.ok(approvalService.withdraw(id));
    }
}

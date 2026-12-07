package com.omnisynth.square;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.BizException;
import com.omnisynth.workflow.dto.WorkflowCardDto;
import com.omnisynth.workflow.dto.WorkflowDetailDto;
import com.omnisynth.workflow.WorkflowService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * 工作流广场服务（P2-G）。
 *
 * <p>让工作流与智能体一样「被发现」：统一检索、详情、订阅与榜单。
 * 数据来自工作流表，订阅态实时叠加，避免把用户态写进资产表。</p>
 */
@Service
public class SquareService {

    private final WorkflowService workflowService;
    private final SubscriptionService subscriptionService;
    private final AuditService auditService;

    public SquareService(WorkflowService workflowService, SubscriptionService subscriptionService,
                         AuditService auditService) {
        this.workflowService = workflowService;
        this.subscriptionService = subscriptionService;
        this.auditService = auditService;
    }

    /** 广场检索：只展示已上线与灰度中的流程，草稿不出现在广场 */
    @Transactional(readOnly = true)
    public List<WorkflowCardDto> list(String kw, String domain, String status, boolean onlySubscribed) {
        Set<String> subscribed = subscriptionService.subscribedIds(SubscriptionService.TYPE_WORKFLOW);
        List<WorkflowCardDto> cards = new ArrayList<>();
        // 未指定状态时，默认展示对外可见的两个状态
        List<String> statuses = (status == null || status.isBlank())
                ? List.of("已上线", "灰度中")
                : List.of(status);
        for (String itemStatus : statuses) {
            for (WorkflowCardDto card : workflowService.list(itemStatus, domain, kw)) {
                if (onlySubscribed && !subscribed.contains(card.id())) {
                    continue;
                }
                cards.add(withSubscribed(card, subscribed.contains(card.id())));
            }
        }
        cards.sort(Comparator.comparingLong(WorkflowCardDto::runs).reversed());
        return cards;
    }

    /** 广场详情：附带当前用户订阅态 */
    @Transactional(readOnly = true)
    public WorkflowDetailDto detail(String id) {
        WorkflowDetailDto detail = workflowService.detail(id);
        boolean subscribed = subscriptionService.subscribedIds(SubscriptionService.TYPE_WORKFLOW).contains(id);
        return new WorkflowDetailDto(withSubscribed(detail.card(), subscribed), detail.nodes(),
                detail.edges(), detail.versions());
    }

    /** 订阅 / 取消订阅，返回最新订阅态 */
    @Transactional
    public boolean toggleSubscribe(String id, boolean subscribe) {
        // 先确认资产存在，避免订阅幽灵 ID
        WorkflowCardDto card = workflowService.toCard(workflowService.require(id));
        if (subscribe) {
            subscriptionService.subscribe(SubscriptionService.TYPE_WORKFLOW, id);
            auditService.success("订阅工作流", card.name(), "工作流", id);
            return true;
        }
        subscriptionService.unsubscribe(SubscriptionService.TYPE_WORKFLOW, id);
        auditService.success("取消订阅工作流", card.name(), "工作流", id);
        return false;
    }

    /** 用量排行：按运行次数倒序取前 N 个已上线流程 */
    @Transactional(readOnly = true)
    public List<RankingItemDto> rankings(int limit) {
        // workflowService.list 返回不可变列表，必须复制后再排序，否则会抛 UnsupportedOperationException
        List<WorkflowCardDto> cards = new ArrayList<>(workflowService.list("已上线", null, null));
        cards.sort(Comparator.comparingLong(WorkflowCardDto::runs).reversed());
        List<RankingItemDto> result = new ArrayList<>();
        int max = Math.min(Math.max(limit, 1), 50);
        for (int i = 0; i < Math.min(max, cards.size()); i++) {
            result.add(RankingItemDto.ofWorkflow(i + 1, cards.get(i)));
        }
        return result;
    }

    /** 我的草稿：状态为「草稿」且责任人为当前用户的流程 */
    @Transactional(readOnly = true)
    public List<WorkflowCardDto> myDrafts() {
        return workflowService.myDrafts();
    }

    /** 删除草稿：仅允许删除本人的草稿，防止误删他人流程 */
    @Transactional
    public void deleteDraft(String workflowId) {
        WorkflowCardDto card = workflowService.toCard(workflowService.require(workflowId));
        if (!"草稿".equals(card.status())) {
            throw BizException.conflict("仅草稿可以删除，已提交审核或已上线的流程请先下线");
        }
        workflowService.deleteDraft(workflowId);
        auditService.success("删除草稿", card.name(), "工作流", workflowId);
    }

    private WorkflowCardDto withSubscribed(WorkflowCardDto card, boolean subscribed) {
        return new WorkflowCardDto(card.id(), card.name(), card.description(), card.domain(),
                card.owner(), card.priority(), card.status(), card.version(), card.nodeCount(),
                card.edgeCount(), card.hitl(), card.runs(), card.successRate(), card.avgCostMs(),
                card.trigger(), card.updatedAt(), subscribed);
    }
}

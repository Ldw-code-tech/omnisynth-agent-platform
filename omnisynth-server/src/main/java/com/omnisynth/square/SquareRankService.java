package com.omnisynth.square;

import com.omnisynth.agent.AgentDtos;
import com.omnisynth.agent.AgentService;
import com.omnisynth.catalog.CatalogDtos;
import com.omnisynth.catalog.CatalogService;
import com.omnisynth.workflow.WorkflowService;
import com.omnisynth.workflow.dto.WorkflowCardDto;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 广场榜单服务（T-M12-03）。
 *
 * <p>三张榜（热度 / 新品 / 好评）合并智能体、工作流、技能三类资产，
 * 数据来源与详情页完全一致：调用量取各资产既有计量字段，评分取广场评分表，
 * 不做二次估算，保证榜单数字与详情页对得上。</p>
 *
 * <p>注意：这里只做聚合，不改 {@code WorkflowCardDto} 等既有 DTO，
 * 避免打断广场卡片与前端类型定义。</p>
 */
@Service
public class SquareRankService {

    /** 榜单类型 */
    public static final String RANK_HOT = "hot";
    public static final String RANK_NEW = "new";
    public static final String RANK_RATING = "rating";

    private static final DateTimeFormatter CARD_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final DateTimeFormatter CARD_FMT_SEC = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final AgentService agentService;
    private final WorkflowService workflowService;
    private final CatalogService catalogService;
    private final SquareRatingService ratingService;

    public SquareRankService(AgentService agentService, WorkflowService workflowService,
                             CatalogService catalogService, SquareRatingService ratingService) {
        this.agentService = agentService;
        this.workflowService = workflowService;
        this.catalogService = catalogService;
        this.ratingService = ratingService;
    }

    /** 榜单条目中间载体：统一三类资产的字段差异后再排序 */
    private record Candidate(String type, String subjectId, String name, String domain, String owner,
                             long calls, double rating, long ratingCount, LocalDateTime updatedAt) {
    }

    /**
     * 取榜单。
     *
     * @param type   hot=热度榜（调用量）/ new=新品榜（更新时间）/ rating=好评榜（评分）
     * @param limit  条数，1~50
     */
    @Transactional(readOnly = true)
    public List<SquareDtos.SquareRankItem> rankings(String type, int limit) {
        String kind = type == null || type.isBlank() ? RANK_HOT : type.trim().toLowerCase();
        int max = Math.min(Math.max(limit, 1), 50);
        List<Candidate> candidates = collect();
        Comparator<Candidate> comparator = switch (kind) {
            case RANK_NEW -> Comparator.comparing(Candidate::updatedAt,
                    Comparator.nullsLast(Comparator.reverseOrder()));
            case RANK_RATING -> Comparator.comparingDouble(Candidate::rating).reversed()
                    .thenComparing(Comparator.comparingLong(Candidate::ratingCount).reversed());
            default -> Comparator.comparingLong(Candidate::calls).reversed();
        };
        List<SquareDtos.SquareRankItem> result = new ArrayList<>();
        List<Candidate> sorted = candidates.stream().sorted(comparator).limit(max).toList();
        for (int i = 0; i < sorted.size(); i++) {
            Candidate item = sorted.get(i);
            result.add(new SquareDtos.SquareRankItem(i + 1, kind, item.type(), item.subjectId(),
                    item.name(), item.domain(), item.owner(), item.calls(), item.rating(),
                    item.ratingCount(), 0, item.updatedAt()));
        }
        return result;
    }

    /** 合并三类资产：只取对外可见状态，草稿与待审核不参与榜单 */
    private List<Candidate> collect() {
        List<Candidate> list = new ArrayList<>();

        Map<String, SquareDtos.RatingSummary> agentRatings = ratingService.summaryOf(SquareDtos.SUBJECT_AGENT);
        for (AgentDtos.AgentView agent : agentService.list("已上线", null, null, null)) {
            SquareDtos.RatingSummary rating = agentRatings.get(agent.id());
            list.add(new Candidate(SquareDtos.SUBJECT_AGENT, agent.id(), agent.name(), agent.domain(),
                    agent.owner(), agent.calls(), rating == null ? 0 : rating.average(),
                    rating == null ? 0 : rating.count(), parseTime(agent.updatedAt())));
        }

        Map<String, SquareDtos.RatingSummary> workflowRatings = ratingService.summaryOf(SquareDtos.SUBJECT_WORKFLOW);
        for (WorkflowCardDto card : workflowService.list("已上线", null, null)) {
            SquareDtos.RatingSummary rating = workflowRatings.get(card.id());
            list.add(new Candidate(SquareDtos.SUBJECT_WORKFLOW, card.id(), card.name(), card.domain(),
                    card.owner(), card.runs(), rating == null ? 0 : rating.average(),
                    rating == null ? 0 : rating.count(), parseTime(card.updatedAt())));
        }

        Map<String, SquareDtos.RatingSummary> skillRatings = ratingService.summaryOf(SquareDtos.SUBJECT_SKILL);
        for (CatalogDtos.SkillCardView skill : catalogService.listSkills(null, null).items()) {
            SquareDtos.RatingSummary rating = skillRatings.get(skill.componentId());
            list.add(new Candidate(SquareDtos.SUBJECT_SKILL, skill.componentId(), skill.name(), skill.category(),
                    null, skill.calls(), rating == null ? 0 : rating.average(),
                    rating == null ? 0 : rating.count(), parseTime(skill.updatedAt())));
        }
        return list;
    }

    /** 卡片时间是「yyyy-MM-dd HH:mm」字符串，解析失败时置空由排序兜底 */
    private LocalDateTime parseTime(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.parse(text, text.length() > 16 ? CARD_FMT_SEC : CARD_FMT);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** 批量评分口径透出：供运营页一次拿到三类资产的评分字典 */
    @Transactional(readOnly = true)
    public Map<String, Map<String, SquareDtos.RatingSummary>> ratingsAll() {
        Map<String, Map<String, SquareDtos.RatingSummary>> result = new HashMap<>();
        result.put(SquareDtos.SUBJECT_AGENT, ratingService.summaryOf(SquareDtos.SUBJECT_AGENT));
        result.put(SquareDtos.SUBJECT_WORKFLOW, ratingService.summaryOf(SquareDtos.SUBJECT_WORKFLOW));
        result.put(SquareDtos.SUBJECT_SKILL, ratingService.summaryOf(SquareDtos.SUBJECT_SKILL));
        return result;
    }
}

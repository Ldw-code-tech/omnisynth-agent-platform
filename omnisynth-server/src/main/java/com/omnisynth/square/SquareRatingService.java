package com.omnisynth.square;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.governance.SensitiveWordFilter;
import com.omnisynth.notification.NotificationService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 广场评分与评论服务（T-M12-02）。
 *
 * <p>评分评论是用户产生的内容，单独存放于 {@code os_square_rating / os_square_comment}，
 * 通过 {@code subjectType + subjectId} 与资产关联，不为智能体 / 工作流 / 技能各建一套表。</p>
 *
 * <p>合规闸：评论正文提交前走 {@link SensitiveWordFilter#requireClean}，
 * 命中「拦截」级词条直接 403，与聊天入口同一词库、同一口径。</p>
 */
@Service
public class SquareRatingService {

    private static final int MAX_TAGS = 6;

    private final SquareRatingRepository ratingRepository;
    private final SquareCommentRepository commentRepository;
    private final SquareSubjectResolver subjectResolver;
    private final SensitiveWordFilter sensitiveWordFilter;
    private final NotificationService notificationService;
    private final AuditService auditService;

    public SquareRatingService(SquareRatingRepository ratingRepository,
                               SquareCommentRepository commentRepository,
                               SquareSubjectResolver subjectResolver,
                               SensitiveWordFilter sensitiveWordFilter,
                               NotificationService notificationService,
                               AuditService auditService) {
        this.ratingRepository = ratingRepository;
        this.commentRepository = commentRepository;
        this.subjectResolver = subjectResolver;
        this.sensitiveWordFilter = sensitiveWordFilter;
        this.notificationService = notificationService;
        this.auditService = auditService;
    }

    /* ============================ 评分 ============================ */

    /**
     * 提交评分：同一用户对同一资产只保留一条，重复提交按更新处理。
     *
     * <p>评分前必须确认资产存在，避免给幽灵 ID 打星导致榜单出现空条目。</p>
     */
    @Transactional
    public SquareDtos.RatingSummary rate(SquareDtos.RatingRequest request) {
        String type = subjectResolver.normalizeType(request.subjectType());
        SquareSubjectResolver.SubjectInfo info = subjectResolver.require(type, request.subjectId());
        String owner = ActorContext.get();
        // 标签同样是用户内容，一并过敏感词闸
        sensitiveWordFilter.requireClean(request.tags());

        SquareRatingEntity entity = ratingRepository
                .findBySubjectTypeAndSubjectIdAndOwner(type, request.subjectId(), owner)
                .orElseGet(() -> {
                    SquareRatingEntity created = new SquareRatingEntity();
                    created.setId(Ids.next("rat"));
                    created.setSubjectType(type);
                    created.setSubjectId(request.subjectId());
                    created.setOwner(owner);
                    created.setCreatedAt(LocalDateTime.now());
                    return created;
                });
        entity.setScore(request.score());
        entity.setTags(normalizeTags(request.tags()));
        entity.setUpdatedAt(LocalDateTime.now());
        ratingRepository.save(entity);

        auditService.success("广场评分", info.name(), type, request.score() + " 星");
        return summary(type, request.subjectId());
    }

    /** 单个资产的评分汇总；未评分时平均分为 0、数量为 0，前端显示「暂无评分」 */
    @Transactional(readOnly = true)
    public SquareDtos.RatingSummary summary(String subjectType, String subjectId) {
        String type = subjectResolver.normalizeType(subjectType);
        List<SquareRatingEntity> rows = ratingRepository.findBySubjectTypeAndSubjectId(type, subjectId);
        if (rows.isEmpty()) {
            return new SquareDtos.RatingSummary(type, subjectId, 0, 0, 0, List.of());
        }
        double average = rows.stream().mapToInt(SquareRatingEntity::getScore).average().orElse(0);
        int myScore = rows.stream()
                .filter(row -> ActorContext.get().equals(row.getOwner()))
                .findFirst().map(SquareRatingEntity::getScore).orElse(0);
        return new SquareDtos.RatingSummary(type, subjectId, round(average), rows.size(), myScore,
                topTags(rows));
    }

    /**
     * 批量评分汇总：卡片列表一次取全量，避免逐卡片查询。
     *
     * <p>返回结果为 {@code subjectId -> RatingSummary}，调用方按 ID 取用。</p>
     */
    @Transactional(readOnly = true)
    public Map<String, SquareDtos.RatingSummary> summaryOf(String subjectType) {
        String type = subjectResolver.normalizeType(subjectType);
        String actor = ActorContext.get();
        Map<String, List<SquareRatingEntity>> grouped = ratingRepository.findBySubjectType(type).stream()
                .collect(Collectors.groupingBy(SquareRatingEntity::getSubjectId, LinkedHashMap::new,
                        Collectors.toList()));
        Map<String, SquareDtos.RatingSummary> result = new HashMap<>();
        grouped.forEach((subjectId, rows) -> {
            double average = rows.stream().mapToInt(SquareRatingEntity::getScore).average().orElse(0);
            int myScore = rows.stream().filter(row -> actor.equals(row.getOwner()))
                    .findFirst().map(SquareRatingEntity::getScore).orElse(0);
            result.put(subjectId, new SquareDtos.RatingSummary(type, subjectId, round(average),
                    rows.size(), myScore, topTags(rows)));
        });
        return result;
    }

    /** 好评关键词：按出现次数倒序取前 3，只统计 4 星及以上的评价 */
    private List<String> topTags(List<SquareRatingEntity> rows) {
        Map<String, Long> counter = new HashMap<>();
        for (SquareRatingEntity row : rows) {
            if (row.getScore() < 4 || row.getTags() == null || row.getTags().isBlank()) {
                continue;
            }
            for (String tag : row.getTags().split(",")) {
                String clean = tag.trim();
                if (!clean.isEmpty()) {
                    counter.merge(clean, 1L, Long::sum);
                }
            }
        }
        return counter.entrySet().stream()
                .sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                .limit(3)
                .map(Map.Entry::getKey)
                .toList();
    }

    private String normalizeTags(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        List<String> tags = new ArrayList<>();
        for (String tag : raw.split(",")) {
            String clean = tag.trim();
            if (!clean.isEmpty() && tags.size() < MAX_TAGS) {
                tags.add(clean);
            }
        }
        return tags.isEmpty() ? null : String.join(",", tags);
    }

    private double round(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    /* ============================ 评论 ============================ */

    /** 评论分页：只返回「显示」状态的主楼与回复，两级结构一次组装 */
    @Transactional(readOnly = true)
    public SquareDtos.CommentPage comments(String subjectType, String subjectId) {
        String type = subjectResolver.normalizeType(subjectType);
        List<SquareCommentEntity> all = commentRepository
                .findBySubjectTypeAndSubjectIdAndStatusOrderByCreatedAtDesc(type, subjectId,
                        SquareCommentEntity.STATUS_VISIBLE);
        Map<String, List<SquareCommentEntity>> replies = new LinkedHashMap<>();
        List<SquareCommentEntity> roots = new ArrayList<>();
        for (SquareCommentEntity item : all) {
            if (item.getParentId() == null || item.getParentId().isBlank()) {
                roots.add(item);
            } else {
                replies.computeIfAbsent(item.getParentId(), key -> new ArrayList<>()).add(item);
            }
        }
        List<SquareDtos.CommentView> items = roots.stream()
                .map(root -> toView(root, replies.getOrDefault(root.getId(), List.of())))
                .toList();
        return new SquareDtos.CommentPage(items, all.size());
    }

    /** 发表评论或回复：敏感词命中直接 403，提示词附命中词 */
    @Transactional
    public SquareDtos.CommentView comment(SquareDtos.CommentRequest request) {
        String type = subjectResolver.normalizeType(request.subjectType());
        SquareSubjectResolver.SubjectInfo info = subjectResolver.require(type, request.subjectId());
        String content = request.content().trim();
        sensitiveWordFilter.requireClean(content);

        SquareCommentEntity entity = new SquareCommentEntity();
        entity.setId(Ids.next("cmt"));
        entity.setSubjectType(type);
        entity.setSubjectId(request.subjectId());
        entity.setOwner(ActorContext.get());
        entity.setContent(content);
        entity.setRole(SquareCommentEntity.ROLE_USER);
        entity.setStatus(SquareCommentEntity.STATUS_VISIBLE);
        entity.setCreatedAt(LocalDateTime.now());
        applyParent(entity, request.parentId(), type, request.subjectId());
        commentRepository.save(entity);

        // 通知被回复人；资产责任人收到新评论提醒，开发者可在详情页直接回复
        if (entity.getReplyTo() != null && !entity.getReplyTo().equals(entity.getOwner())) {
            notificationService.notify(entity.getReplyTo(), "你的评论收到了回复",
                    "「" + info.name() + "」详情页有新的回复", "广场", type, request.subjectId());
        }
        auditService.success("广场评论", info.name(), type, content.length() + " 字");
        return toView(entity, List.of());
    }

    /**
     * 开发者回复（T-M12-02）：只有资产责任人可以以「开发者」身份回复。
     *
     * <p>回复挂在主楼之下，{@code replyTo} 记录被回复人，前端据此显示官方标识。</p>
     */
    @Transactional
    public SquareDtos.CommentView replyAsDeveloper(String commentId, String content) {
        SquareCommentEntity target = commentRepository.findById(commentId)
                .orElseThrow(() -> BizException.notFound("评论不存在：" + commentId));
        String owner = subjectResolver.ownerOf(target.getSubjectType(), target.getSubjectId());
        if (owner == null || !owner.equals(ActorContext.get())) {
            throw new BizException(403, "只有该资产的开发者可以官方回复");
        }
        String text = content == null ? "" : content.trim();
        if (text.isEmpty()) {
            throw BizException.badRequest("回复内容不能为空");
        }
        sensitiveWordFilter.requireClean(text);

        SquareCommentEntity entity = new SquareCommentEntity();
        entity.setId(Ids.next("cmt"));
        entity.setSubjectType(target.getSubjectType());
        entity.setSubjectId(target.getSubjectId());
        // 回复一律挂主楼，保持两级结构
        entity.setParentId(target.getParentId() == null ? target.getId() : target.getParentId());
        entity.setOwner(ActorContext.get());
        entity.setRole(SquareCommentEntity.ROLE_DEVELOPER);
        entity.setContent(text);
        entity.setReplyTo(target.getOwner());
        entity.setStatus(SquareCommentEntity.STATUS_VISIBLE);
        entity.setCreatedAt(LocalDateTime.now());
        commentRepository.save(entity);

        if (target.getOwner() != null && !target.getOwner().equals(entity.getOwner())) {
            notificationService.notify(target.getOwner(), "开发者回复了你的评论",
                    text.length() > 60 ? text.substring(0, 60) + "…" : text,
                    "广场", target.getSubjectType(), target.getSubjectId());
        }
        auditService.success("开发者回复评论", target.getSubjectId(), target.getSubjectType(), commentId);
        return toView(entity, List.of());
    }

    /** 隐藏评论：资产责任人可隐藏不当内容，隐藏后前台不再展示（数据保留可追溯） */
    @Transactional
    public void hideComment(String commentId) {
        SquareCommentEntity target = commentRepository.findById(commentId)
                .orElseThrow(() -> BizException.notFound("评论不存在：" + commentId));
        String owner = subjectResolver.ownerOf(target.getSubjectType(), target.getSubjectId());
        if (owner == null || !owner.equals(ActorContext.get())) {
            throw new BizException(403, "只有该资产的开发者可以隐藏评论");
        }
        target.setStatus(SquareCommentEntity.STATUS_HIDDEN);
        commentRepository.save(target);
        auditService.success("隐藏评论", target.getSubjectId(), target.getSubjectType(), commentId);
    }

    /** 校验父评论归属同一资产，防止跨资产挂楼 */
    private void applyParent(SquareCommentEntity entity, String parentId, String type, String subjectId) {
        if (parentId == null || parentId.isBlank()) {
            return;
        }
        SquareCommentEntity parent = commentRepository.findById(parentId)
                .orElseThrow(() -> BizException.notFound("父评论不存在：" + parentId));
        if (!type.equals(parent.getSubjectType()) || !subjectId.equals(parent.getSubjectId())) {
            throw BizException.badRequest("父评论不属于同一资产");
        }
        entity.setParentId(parent.getParentId() == null ? parent.getId() : parent.getParentId());
        entity.setReplyTo(parent.getOwner());
    }

    private SquareDtos.CommentView toView(SquareCommentEntity entity, List<SquareCommentEntity> replies) {
        return new SquareDtos.CommentView(entity.getId(), entity.getSubjectType(), entity.getSubjectId(),
                entity.getParentId(), entity.getOwner(), entity.getRole(), entity.getContent(),
                entity.getReplyTo(), entity.getStatus(), entity.getCreatedAt(),
                replies.stream().map(reply -> toView(reply, List.of())).toList());
    }

    /** 供其他服务判断某用户是否为资产开发者 */
    public boolean isDeveloper(String subjectType, String subjectId, String actor) {
        String owner = subjectResolver.ownerOf(subjectType, subjectId);
        return owner != null && owner.equals(actor);
    }
}

package com.omnisynth.square;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.governance.SensitiveWordFilter;
import com.omnisynth.notification.NotificationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 广场评分与评论服务单测（T-M12-02）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SquareRatingServiceTest {

    @Mock
    private SquareRatingRepository ratingRepository;
    @Mock
    private SquareCommentRepository commentRepository;
    @Mock
    private SquareSubjectResolver subjectResolver;
    @Mock
    private SensitiveWordFilter sensitiveWordFilter;
    @Mock
    private NotificationService notificationService;
    @Mock
    private AuditService auditService;

    @InjectMocks
    private SquareRatingService service;

    @BeforeEach
    void setUp() {
        ActorContext.set("张三");
        when(subjectResolver.normalizeType(anyString())).thenAnswer(inv -> inv.getArgument(0));
        when(subjectResolver.require(anyString(), anyString()))
                .thenReturn(new SquareSubjectResolver.SubjectInfo("AGENT", "a1", "合同助手", "法务", "李四"));
    }

    @AfterEach
    void tearDown() {
        ActorContext.clear();
    }

    private SquareRatingEntity rating(String owner, int score, String tags) {
        SquareRatingEntity entity = new SquareRatingEntity();
        entity.setId("rat-" + owner);
        entity.setSubjectType("AGENT");
        entity.setSubjectId("a1");
        entity.setOwner(owner);
        entity.setScore(score);
        entity.setTags(tags);
        entity.setCreatedAt(LocalDateTime.now());
        return entity;
    }

    @Test
    void rateShouldCreateWhenFirstTime() {
        when(ratingRepository.findBySubjectTypeAndSubjectIdAndOwner("AGENT", "a1", "张三"))
                .thenReturn(Optional.empty());
        when(ratingRepository.findBySubjectTypeAndSubjectId("AGENT", "a1"))
                .thenReturn(List.of(rating("张三", 5, "专业,高效")));

        SquareDtos.RatingSummary summary = service.rate(
                new SquareDtos.RatingRequest("AGENT", "a1", 5, "专业,高效"));

        assertEquals(5.0, summary.average());
        assertEquals(1, summary.count());
        assertEquals(5, summary.myScore());
        // 同分词频相同时顺序不保证，按集合比较
        assertEquals(java.util.Set.of("专业", "高效"), new java.util.HashSet<>(summary.topTags()));
        verify(ratingRepository).save(any(SquareRatingEntity.class));
        verify(auditService).success(eq("广场评分"), eq("合同助手"), eq("AGENT"), anyString());
    }

    @Test
    void rateShouldBlockSensitiveTags() {
        org.mockito.Mockito.doThrow(new BizException(403, "包含敏感词"))
                .when(sensitiveWordFilter).requireClean("违规词");

        assertThrows(BizException.class,
                () -> service.rate(new SquareDtos.RatingRequest("AGENT", "a1", 5, "违规词")));
        verify(ratingRepository, never()).save(any());
    }

    @Test
    void summaryShouldReturnEmptyWhenNoRating() {
        when(ratingRepository.findBySubjectTypeAndSubjectId("AGENT", "a1")).thenReturn(List.of());

        SquareDtos.RatingSummary summary = service.summary("AGENT", "a1");

        assertEquals(0, summary.count());
        assertEquals(0, summary.average());
        assertTrue(summary.topTags().isEmpty());
    }

    @Test
    void summaryShouldAverageAndIgnoreLowScoreTags() {
        when(ratingRepository.findBySubjectTypeAndSubjectId("AGENT", "a1"))
                .thenReturn(List.of(rating("张三", 5, "专业"), rating("王五", 4, "专业,好用"),
                        rating("赵六", 2, "难用")));

        SquareDtos.RatingSummary summary = service.summary("AGENT", "a1");

        assertEquals(3.7, summary.average());
        assertEquals(3, summary.count());
        assertEquals(List.of("专业", "好用"), summary.topTags());
    }

    @Test
    void commentShouldRejectCrossSubjectParent() {
        SquareCommentEntity parent = new SquareCommentEntity();
        parent.setId("c0");
        parent.setSubjectType("WORKFLOW");
        parent.setSubjectId("w1");
        parent.setOwner("王五");
        when(commentRepository.findById("c0")).thenReturn(Optional.of(parent));

        assertThrows(BizException.class, () -> service.comment(
                new SquareDtos.CommentRequest("AGENT", "a1", "c0", "追评")));
        verify(commentRepository, never()).save(any());
    }

    @Test
    void commentShouldNotifyRepliedOwner() {
        SquareCommentEntity parent = new SquareCommentEntity();
        parent.setId("c0");
        parent.setSubjectType("AGENT");
        parent.setSubjectId("a1");
        parent.setOwner("王五");
        when(commentRepository.findById("c0")).thenReturn(Optional.of(parent));

        SquareDtos.CommentView view = service.comment(
                new SquareDtos.CommentRequest("AGENT", "a1", "c0", "同问"));

        assertEquals("c0", view.parentId());
        assertEquals("王五", view.replyTo());
        verify(notificationService).notify(eq("王五"), anyString(), anyString(), eq("广场"), eq("AGENT"), eq("a1"));
    }

    @Test
    void commentsShouldBuildTwoLevelTree() {
        SquareCommentEntity root = new SquareCommentEntity();
        root.setId("c1");
        root.setSubjectType("AGENT");
        root.setSubjectId("a1");
        root.setOwner("王五");
        root.setContent("主楼");
        root.setStatus(SquareCommentEntity.STATUS_VISIBLE);
        SquareCommentEntity reply = new SquareCommentEntity();
        reply.setId("c2");
        reply.setParentId("c1");
        reply.setSubjectType("AGENT");
        reply.setSubjectId("a1");
        reply.setOwner("李四");
        reply.setRole(SquareCommentEntity.ROLE_DEVELOPER);
        reply.setContent("官方回复");
        reply.setStatus(SquareCommentEntity.STATUS_VISIBLE);
        when(commentRepository.findBySubjectTypeAndSubjectIdAndStatusOrderByCreatedAtDesc("AGENT", "a1", "显示"))
                .thenReturn(List.of(reply, root));

        SquareDtos.CommentPage page = service.comments("AGENT", "a1");

        assertEquals(2, page.total());
        assertEquals(1, page.items().size());
        assertEquals(1, page.items().get(0).replies().size());
        assertEquals(SquareCommentEntity.ROLE_DEVELOPER, page.items().get(0).replies().get(0).role());
    }

    @Test
    void replyAsDeveloperShouldRejectNonOwner() {
        SquareCommentEntity target = new SquareCommentEntity();
        target.setId("c1");
        target.setSubjectType("AGENT");
        target.setSubjectId("a1");
        target.setOwner("王五");
        when(commentRepository.findById("c1")).thenReturn(Optional.of(target));
        when(subjectResolver.ownerOf("AGENT", "a1")).thenReturn("李四");

        BizException error = assertThrows(BizException.class,
                () -> service.replyAsDeveloper("c1", "收到"));

        assertEquals(403, error.getCode());
    }

    @Test
    void replyAsDeveloperShouldSucceedForOwner() {
        SquareCommentEntity target = new SquareCommentEntity();
        target.setId("c1");
        target.setSubjectType("AGENT");
        target.setSubjectId("a1");
        target.setOwner("王五");
        when(commentRepository.findById("c1")).thenReturn(Optional.of(target));
        when(subjectResolver.ownerOf("AGENT", "a1")).thenReturn("张三");

        SquareDtos.CommentView view = service.replyAsDeveloper("c1", "已修复，感谢反馈");

        assertEquals(SquareCommentEntity.ROLE_DEVELOPER, view.role());
        assertEquals("王五", view.replyTo());
        assertNotNull(view.id());
        verify(notificationService).notify(eq("王五"), anyString(), anyString(), eq("广场"), eq("AGENT"), eq("a1"));
    }

    @Test
    void hideCommentShouldRequireDeveloper() {
        SquareCommentEntity target = new SquareCommentEntity();
        target.setId("c1");
        target.setSubjectType("AGENT");
        target.setSubjectId("a1");
        when(commentRepository.findById("c1")).thenReturn(Optional.of(target));
        when(subjectResolver.ownerOf("AGENT", "a1")).thenReturn("李四");

        assertThrows(BizException.class, () -> service.hideComment("c1"));
    }

    @Test
    void hideCommentShouldMarkHidden() {
        SquareCommentEntity target = new SquareCommentEntity();
        target.setId("c1");
        target.setSubjectType("AGENT");
        target.setSubjectId("a1");
        when(commentRepository.findById("c1")).thenReturn(Optional.of(target));
        when(subjectResolver.ownerOf("AGENT", "a1")).thenReturn("张三");

        service.hideComment("c1");

        assertEquals(SquareCommentEntity.STATUS_HIDDEN, target.getStatus());
        verify(commentRepository).save(target);
    }
}

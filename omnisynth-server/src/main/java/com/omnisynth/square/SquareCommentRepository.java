package com.omnisynth.square;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * 广场评论仓储。
 */
public interface SquareCommentRepository extends JpaRepository<SquareCommentEntity, String> {

    List<SquareCommentEntity> findBySubjectTypeAndSubjectIdOrderByCreatedAtDesc(String subjectType, String subjectId);

    List<SquareCommentEntity> findBySubjectTypeAndSubjectIdAndStatusOrderByCreatedAtDesc(String subjectType,
                                                                                         String subjectId,
                                                                                         String status);

    List<SquareCommentEntity> findByParentIdOrderByCreatedAtAsc(String parentId);

    long countBySubjectTypeAndSubjectIdAndStatus(String subjectType, String subjectId, String status);
}

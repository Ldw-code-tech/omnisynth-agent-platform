package com.omnisynth.square;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 广场评分仓储。
 */
public interface SquareRatingRepository extends JpaRepository<SquareRatingEntity, String> {

    List<SquareRatingEntity> findBySubjectTypeAndSubjectId(String subjectType, String subjectId);

    List<SquareRatingEntity> findBySubjectType(String subjectType);

    Optional<SquareRatingEntity> findBySubjectTypeAndSubjectIdAndOwner(String subjectType, String subjectId,
                                                                       String owner);

    long countBySubjectTypeAndSubjectId(String subjectType, String subjectId);
}

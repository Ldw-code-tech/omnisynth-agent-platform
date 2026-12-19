package com.omnisynth.square;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/**
 * 试用额度用量仓储。
 */
public interface SquareTrialRepository extends JpaRepository<SquareTrialEntity, String> {

    Optional<SquareTrialEntity> findBySubjectTypeAndSubjectIdAndOwner(String subjectType, String subjectId,
                                                                      String owner);
}

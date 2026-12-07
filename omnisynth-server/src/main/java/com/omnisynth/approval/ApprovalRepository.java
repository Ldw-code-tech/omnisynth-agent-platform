package com.omnisynth.approval;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 发布审批单仓储。
 */
public interface ApprovalRepository extends JpaRepository<ApprovalEntity, String> {

    List<ApprovalEntity> findByStatusOrderByCreatedAtDesc(String status);

    List<ApprovalEntity> findByReviewerOrderByReviewedAtDesc(String reviewer);

    List<ApprovalEntity> findByApplicantOrderByCreatedAtDesc(String applicant);

    List<ApprovalEntity> findAllByOrderByCreatedAtDesc();

    Optional<ApprovalEntity> findFirstByTargetTypeAndTargetIdAndStatusOrderByCreatedAtDesc(
            String targetType, String targetId, String status);

    boolean existsByTargetTypeAndTargetIdAndStatus(String targetType, String targetId, String status);
}

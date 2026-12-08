package com.omnisynth.feedback;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface FeedbackRepository extends JpaRepository<FeedbackEntity, String> {

    List<FeedbackEntity> findAllByOrderByCreatedAtDesc();

    List<FeedbackEntity> findByUserIdOrderByCreatedAtDesc(String userId);

    List<FeedbackEntity> findByAgentIdOrderByCreatedAtDesc(String agentId);
}

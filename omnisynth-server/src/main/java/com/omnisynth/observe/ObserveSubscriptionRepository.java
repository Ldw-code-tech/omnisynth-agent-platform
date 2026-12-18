package com.omnisynth.observe;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/** 可观测告警订阅仓储（T-M10-05） */
public interface ObserveSubscriptionRepository extends JpaRepository<ObserveSubscriptionEntity, String> {

    List<ObserveSubscriptionEntity> findByTopic(String topic);

    Optional<ObserveSubscriptionEntity> findByUserIdAndTopic(String userId, String topic);

    List<ObserveSubscriptionEntity> findByUserId(String userId);
}

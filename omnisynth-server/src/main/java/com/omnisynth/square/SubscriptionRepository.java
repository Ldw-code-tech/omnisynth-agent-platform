package com.omnisynth.square;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 订阅关系仓储。
 */
public interface SubscriptionRepository extends JpaRepository<SubscriptionEntity, String> {

    List<SubscriptionEntity> findByOwnerAndTargetType(String owner, String targetType);

    Optional<SubscriptionEntity> findByOwnerAndTargetTypeAndTargetId(String owner, String targetType, String targetId);

    /** 某个资产的全部订阅者，用于上架 / 更新后的主动推送（T-M12-06） */
    List<SubscriptionEntity> findByTargetTypeAndTargetId(String targetType, String targetId);
}

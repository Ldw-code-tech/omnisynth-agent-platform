package com.omnisynth.square;

import com.omnisynth.common.ActorContext;
import com.omnisynth.common.Ids;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 订阅服务。
 *
 * <p>订阅态需要参与卡片渲染，因此提供「批量读取当前用户订阅集合」的方法，
 * 避免逐卡片查询造成 N+1。</p>
 */
@Service
public class SubscriptionService {

    public static final String TYPE_WORKFLOW = "WORKFLOW";
    public static final String TYPE_AGENT = "AGENT";

    private final SubscriptionRepository repository;

    public SubscriptionService(SubscriptionRepository repository) {
        this.repository = repository;
    }

    /** 当前用户在某类资产上的订阅 ID 集合 */
    @Transactional(readOnly = true)
    public Set<String> subscribedIds(String targetType) {
        return repository.findByOwnerAndTargetType(ActorContext.get(), targetType)
                .stream().map(SubscriptionEntity::getTargetId).collect(Collectors.toSet());
    }

    /** 订阅（幂等：已订阅直接返回） */
    @Transactional
    public boolean subscribe(String targetType, String targetId) {
        String owner = ActorContext.get();
        if (repository.findByOwnerAndTargetTypeAndTargetId(owner, targetType, targetId).isPresent()) {
            return true;
        }
        SubscriptionEntity entity = new SubscriptionEntity();
        entity.setId(Ids.next("sub"));
        entity.setOwner(owner);
        entity.setTargetType(targetType);
        entity.setTargetId(targetId);
        entity.setCreatedAt(LocalDateTime.now());
        repository.save(entity);
        return true;
    }

    /** 取消订阅 */
    @Transactional
    public boolean unsubscribe(String targetType, String targetId) {
        repository.findByOwnerAndTargetTypeAndTargetId(ActorContext.get(), targetType, targetId)
                .ifPresent(repository::delete);
        return false;
    }

    /** 当前用户的订阅列表（按类型过滤） */
    @Transactional(readOnly = true)
    public List<SubscriptionEntity> mySubscriptions(String targetType) {
        return repository.findByOwnerAndTargetType(ActorContext.get(), targetType);
    }
}

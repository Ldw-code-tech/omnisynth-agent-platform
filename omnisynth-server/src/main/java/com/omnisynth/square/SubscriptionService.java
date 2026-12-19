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
    private final com.omnisynth.notification.NotificationService notificationService;

    public SubscriptionService(SubscriptionRepository repository,
                               com.omnisynth.notification.NotificationService notificationService) {
        this.repository = repository;
        this.notificationService = notificationService;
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

    /**
     * 向某个资产的订阅者推送通知（T-M12-06）。
     *
     * <p>订阅对象状态变化（上架、更新）时 100% 触发；推送者本人跳过，
     * 避免开发者自己操作后收到自己的通知。</p>
     *
     * @return 实际推送人数，便于调用方写审计与前端回显
     */
    @Transactional
    public int notifySubscribers(String targetType, String targetId, String title, String content) {
        String actor = ActorContext.get();
        int sent = 0;
        for (SubscriptionEntity subscription : repository.findByTargetTypeAndTargetId(targetType, targetId)) {
            if (subscription.getOwner() == null || subscription.getOwner().equals(actor)) {
                continue;
            }
            notificationService.notify(subscription.getOwner(), title, content,
                    "广场", targetType, targetId);
            sent++;
        }
        return sent;
    }
}

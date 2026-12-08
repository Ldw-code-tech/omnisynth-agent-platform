package com.omnisynth.notification;

import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 站内通知服务。
 */
@Service
public class NotificationService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final NotificationRepository repository;

    public NotificationService(NotificationRepository repository) {
        this.repository = repository;
    }

    /** 写入一条通知；收件人为空时忽略，避免脏数据 */
    @Transactional
    public void notify(String userId, String title, String content, String type,
                       String linkType, String linkId) {
        if (userId == null || userId.isBlank()) {
            return;
        }
        NotificationEntity entity = new NotificationEntity();
        entity.setId(Ids.next("ntf"));
        entity.setUserId(userId);
        entity.setTitle(title);
        entity.setContent(content);
        entity.setType(type == null || type.isBlank() ? "系统" : type);
        entity.setLinkType(linkType);
        entity.setLinkId(linkId);
        entity.setRead(false);
        entity.setCreatedAt(LocalDateTime.now());
        repository.save(entity);
    }

    @Transactional(readOnly = true)
    public List<View> listMine() {
        return repository.findTop100ByUserIdOrderByCreatedAtDesc(ActorContext.get())
                .stream().map(this::toView).toList();
    }

    @Transactional(readOnly = true)
    public long unreadCount() {
        return repository.countByUserIdAndReadFalse(ActorContext.get());
    }

    @Transactional
    public void markRead(String id) {
        NotificationEntity entity = repository.findById(id)
                .orElseThrow(() -> BizException.notFound("通知不存在：" + id));
        if (!entity.getUserId().equals(ActorContext.get())) {
            throw new BizException(403, "只能操作自己的通知");
        }
        entity.setRead(true);
        repository.save(entity);
    }

    @Transactional
    public int markAllRead() {
        List<NotificationEntity> rows = repository
                .findByUserIdAndReadFalseOrderByCreatedAtDesc(ActorContext.get());
        rows.forEach(row -> row.setRead(true));
        repository.saveAll(rows);
        return rows.size();
    }

    private View toView(NotificationEntity entity) {
        return new View(entity.getId(), entity.getTitle(), entity.getContent(), entity.getType(),
                entity.getLinkType(), entity.getLinkId(), entity.isRead(),
                entity.getCreatedAt() == null ? "" : entity.getCreatedAt().format(TIME_FMT));
    }

    public record View(String id, String title, String content, String type,
                       String linkType, String linkId, boolean read, String createdAt) {
    }
}

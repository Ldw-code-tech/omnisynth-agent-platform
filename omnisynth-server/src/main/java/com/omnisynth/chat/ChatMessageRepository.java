package com.omnisynth.chat;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * 会话消息仓储。
 */
public interface ChatMessageRepository extends JpaRepository<ChatMessageEntity, String> {

    List<ChatMessageEntity> findBySessionIdOrderByCreatedAtAsc(String sessionId);

    void deleteBySessionId(String sessionId);
}

package com.omnisynth.chat;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * 会话仓储。
 */
public interface ChatSessionRepository extends JpaRepository<ChatSessionEntity, String> {

    List<ChatSessionEntity> findByOwnerOrderByUpdatedAtDesc(String owner);
}

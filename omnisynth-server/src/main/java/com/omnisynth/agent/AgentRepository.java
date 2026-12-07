package com.omnisynth.agent;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * 智能体仓储。
 */
public interface AgentRepository extends JpaRepository<AgentEntity, String> {

    List<AgentEntity> findAllByOrderByUpdatedAtDesc();

    boolean existsByName(String name);

    List<AgentEntity> findByStatusOrderByUpdatedAtDesc(String status);
}

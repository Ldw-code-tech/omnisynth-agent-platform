package com.omnisynth.agent;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 智能体收藏仓储。
 */
public interface AgentFavoriteRepository extends JpaRepository<AgentFavoriteEntity, String> {

    List<AgentFavoriteEntity> findByOwner(String owner);

    Optional<AgentFavoriteEntity> findByOwnerAndAgentId(String owner, String agentId);

    boolean existsByOwnerAndAgentId(String owner, String agentId);

    void deleteByOwnerAndAgentId(String owner, String agentId);

    /** 删除某智能体的全部收藏关系，用于智能体删除时级联清理 */
    void deleteByAgentId(String agentId);
}

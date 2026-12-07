package com.omnisynth.agent;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 智能体收藏关系。
 *
 * <p>同一用户对同一智能体只能收藏一次，唯一约束兜底并发重复写入。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_agent_favorite", uniqueConstraints = {
        @UniqueConstraint(name = "uk_agent_fav_owner_agent", columnNames = {"owner", "agentId"})})
public class AgentFavoriteEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 40)
    private String owner;

    @Column(nullable = false, length = 64)
    private String agentId;

    private LocalDateTime createdAt;
}

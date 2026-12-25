package com.omnisynth.knowledge;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 知识库收藏（T-KB-18）。
 *
 * <p>按 (kbId, userId) 唯一：同一用户对同一知识库只保留一条收藏记录，
 * 切换收藏即插入或删除；记录只对当前登录用户生效，不影响他人。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_knowledge_favorite", uniqueConstraints = {
        @UniqueConstraint(name = "uk_kb_favorite", columnNames = {"kbId", "userId"})
})
public class KnowledgeFavoriteEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 64)
    private String kbId;

    /** 用户标识：操作人姓名或用户 ID */
    @Column(nullable = false, length = 100)
    private String userId;

    private LocalDateTime createdAt;
}

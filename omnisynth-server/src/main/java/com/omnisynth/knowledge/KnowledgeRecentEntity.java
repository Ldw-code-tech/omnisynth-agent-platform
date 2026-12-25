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
 * 知识库最近访问（T-KB-18）。
 *
 * <p>打开文档管理、详情或检索测试时记录一次访问；按 (kbId, userId) 唯一，
 * 重复访问只刷新 visitedAt，「最近」筛选按访问时间倒序展示。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_knowledge_recent", uniqueConstraints = {
        @UniqueConstraint(name = "uk_kb_recent", columnNames = {"kbId", "userId"})
})
public class KnowledgeRecentEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 64)
    private String kbId;

    /** 用户标识：操作人姓名或用户 ID */
    @Column(nullable = false, length = 100)
    private String userId;

    private LocalDateTime visitedAt;
}

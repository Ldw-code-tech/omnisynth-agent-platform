package com.omnisynth.square;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 广场评分（T-M12-02）。
 *
 * <p>同一用户对同一资产只保留一条记录，重复提交按更新处理；
 * subjectType 取 AGENT / WORKFLOW / SKILL，统一由 subjectId 定位资产。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_square_rating")
public class SquareRatingEntity {

    @Id
    @Column(length = 64, nullable = false)
    private String id;

    @Column(name = "subject_type", length = 16, nullable = false)
    private String subjectType;

    @Column(name = "subject_id", length = 64, nullable = false)
    private String subjectId;

    @Column(length = 40, nullable = false)
    private String owner;

    /** 1~5 星 */
    @Column(nullable = false)
    private int score = 5;

    /** 评价标签，逗号分隔，用于「好评关键词」聚合 */
    @Column(length = 255)
    private String tags;

    @Column(name = "tenant_id", length = 40, nullable = false)
    private String tenantId = "t-1";

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}

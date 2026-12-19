package com.omnisynth.square;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 试用额度用量（T-M12-07）。
 *
 * <p>按「用户 × 资产」累计试用次数与消耗 Token；额度上限来自应用配置
 * （{@code DevAppEntity.trialCalls / trialTokens}），用量与配置分离，
 * 避免每次试用都写资产表。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_square_trial")
public class SquareTrialEntity {

    @Id
    @Column(length = 64, nullable = false)
    private String id;

    @Column(name = "subject_type", length = 16, nullable = false)
    private String subjectType;

    @Column(name = "subject_id", length = 64, nullable = false)
    private String subjectId;

    @Column(length = 40, nullable = false)
    private String owner;

    @Column(name = "used_count", nullable = false)
    private int usedCount;

    @Column(name = "used_tokens", nullable = false)
    private long usedTokens;

    @Column(name = "tenant_id", length = 40, nullable = false)
    private String tenantId = "t-1";

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}

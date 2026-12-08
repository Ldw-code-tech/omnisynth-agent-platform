package com.omnisynth.system;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 租户。
 *
 * <p>平台级多租户的基础单元，记录套餐、席位、调用量与到期时间。
 * 用户通过 {@code tenantId} 归属租户，工作流、知识库、智能体等资产按租户隔离。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_tenant")
public class TenantEntity {

    @Id
    @Column(length = 40)
    private String id;

    @Column(nullable = false, length = 120)
    private String name;

    /** 标准版 / 专业版 / 旗舰版 */
    @Column(length = 20)
    private String plan = "标准版";

    private int seats;

    private int usedSeats;

    private long calls;

    /** 调用配额：0 表示按席位自动估算（席位 × 10000）；默认值兼容存量表补列 */
    @Column(nullable = false, columnDefinition = "bigint default 0")
    private long callQuota;

    /** 正常 / 即将到期 / 已停用 */
    @Column(nullable = false, length = 12)
    private String status = "正常";

    private LocalDate expireAt;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}

package com.omnisynth.knowledge;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 知识库租户级配额（T-KB-08）。
 *
 * <p>存储与文档数量在上传前校验；检索按日计数限流，跨天自动清零。
 * 上限为 0 统一表示「不限量」，避免未配置租户被误拦截。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_kb_quota")
public class KnowledgeQuotaEntity {

    /** 租户 ID：一个租户一条配额 */
    @Id
    @Column(length = 64)
    private String tenantId;

    /** 存储上限（字节），0 表示不限 */
    private long storageBytes;

    /** 文档数量上限，0 表示不限 */
    private int docCount;

    /** 每日检索次数上限，0 表示不限 */
    private int retrievePerDay;

    /** 检索计数所属日期 */
    private LocalDate retrieveDate;

    /** 当日已用检索次数 */
    private int retrieveUsed;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}

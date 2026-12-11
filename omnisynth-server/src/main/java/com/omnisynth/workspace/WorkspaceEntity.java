package com.omnisynth.workspace;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 工作空间目录（M1 / T-M1-07）。
 *
 * <p>每个用户或项目一个工作空间，按租户隔离。工作空间只是「逻辑目录」，
 * 文件实体由存储后端承载（MinIO 或本地文件系统），因此沙箱回收、容器重建
 * 都不会影响工作空间数据（T-M1-05 验收：回收后数据零丢失）。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_workspace")
public class WorkspaceEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 40)
    private String tenantId;

    @Column(nullable = false, length = 40)
    private String userId;

    /**
     * 归属维度：USER 个人空间 / PROJECT 项目空间 / TASK 任务空间 / AGENT 智能体空间。
     * 项目空间用于多用户协作（一期团队项目复用），任务空间用于单次任务产物隔离。
     */
    @Column(nullable = false, length = 10)
    private String scope = "USER";

    /** 归属对象 ID：scope=USER 时等于 userId，PROJECT/TASK/AGENT 时是对应实体 ID */
    @Column(length = 64)
    private String ownerId;

    @Column(nullable = false, length = 120)
    private String name;

    /** 存储后端：MINIO / LOCAL，冗余记录便于迁移时识别 */
    @Column(nullable = false, length = 10)
    private String storageBackend = "LOCAL";

    /** 存储前缀：对象存储的 objectKey 根（tenant/workspaceId），本地为目录相对路径 */
    @Column(length = 200)
    private String storagePrefix;

    /** 配额（MB） */
    @Column(nullable = false)
    private int quotaMb = 10240;

    /** 已用容量（MB） */
    @Column(nullable = false)
    private int usedMb = 0;

    @Column(nullable = false)
    private int fileCount = 0;

    /** 默认空间标记：用户未指定工作空间时自动落此空间 */
    @Column(nullable = false)
    private boolean isDefault = false;

    @Column(nullable = false)
    private boolean deleted = false;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    /** 剩余配额（MB），小于 0 视为超配额 */
    public int remainingMb() {
        return quotaMb - usedMb;
    }
}

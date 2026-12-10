package com.omnisynth.mcp;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * MCP 工具导入任务（工具导入功能）。
 *
 * <p>一次「粘贴仓库链接 → 解析 → 确认入库」对应一条导入任务记录，
 * 保留解析来源、解析方式（大模型 / 启发式）与导入结果，全程可追溯。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_mcp_import_job", indexes = {
        @Index(name = "idx_mcp_import_tenant", columnList = "tenant_id"),
        @Index(name = "idx_mcp_import_status", columnList = "status")
})
public class McpImportJobEntity {

    @Id
    @Column(length = 64)
    private String id;

    /** 原始仓库链接（github / gitee / 其他 http 地址） */
    @Column(nullable = false, length = 500)
    private String repoUrl;

    /** 仓库类型：github / gitee / gitlab / other */
    @Column(length = 20)
    private String repoType;

    /** 仓库所有者（解析自链接） */
    @Column(length = 120)
    private String owner;

    /** 仓库名（解析自链接） */
    @Column(length = 120)
    private String repo;

    /** 分支 / 标签 */
    @Column(length = 120)
    private String branch;

    /** 任务状态：解析中 / 解析成功 / 解析失败 / 已导入 / 导入失败 */
    @Column(nullable = false, length = 20)
    private String status = "解析中";

    /** 解析方式：大模型 / 启发式 */
    @Column(length = 20)
    private String parseMode;

    /** 解析摘要（大模型 summary 或启发式说明） */
    @Column(length = 500)
    private String summary;

    /** 解析出的候选工具清单（JSON 文本） */
    @Column(columnDefinition = "TEXT")
    private String resultJson;

    /** 解析 / 导入失败原因 */
    @Column(length = 500)
    private String error;

    /** 分析过的文件数 */
    @Column(nullable = false)
    private int filesAnalyzed;

    /** 导入后的网关服务 ID */
    @Column(length = 64)
    private String importedServiceId;

    /** 实际导入的工具数 */
    @Column(nullable = false)
    private int importedToolCount;

    /** 操作人 */
    @Column(length = 40)
    private String ownerActor;

    /** 租户隔离 */
    @Column(length = 40)
    private String tenantId;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;
}

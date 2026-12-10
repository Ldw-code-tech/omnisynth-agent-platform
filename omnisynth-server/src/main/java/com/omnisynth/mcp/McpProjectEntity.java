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
 * MCP Server 构建器项目。
 *
 * <p>一个项目对应一个待生成的 MCP Server：保存工具定义（toolsJson）、
 * 语言模板、传输协议与注册状态。凭证不落库，生成的脚手架只写
 * secretRef 占位符。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_mcp_project", indexes = {
        @Index(name = "idx_mcp_project_tenant", columnList = "tenant_id"),
        @Index(name = "idx_mcp_project_status", columnList = "status")
})
public class McpProjectEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 120)
    private String name;

    /** MCP Server 名称，用于生成代码中的 server.name 与包名 */
    @Column(nullable = false, length = 120)
    private String serverName;

    /** TypeScript / Python */
    @Column(nullable = false, length = 20)
    private String language = "TypeScript";

    /** stdio / Streamable HTTP */
    @Column(nullable = false, length = 20)
    private String transport = "stdio";

    @Column(length = 300)
    private String description;

    /** List&lt;ToolDefinition&gt; 的 JSON 字符串 */
    @Column(columnDefinition = "TEXT")
    private String toolsJson = "[]";

    /** 草稿 / 已评审 / 已生成 / 已注册 */
    @Column(nullable = false, length = 20)
    private String status = "草稿";

    /** 一键注册后关联的网关服务 ID */
    @Column(length = 64)
    private String registeredServiceId;

    @Column(length = 40)
    private String owner;

    @Column(length = 40)
    private String tenantId = "t-1";

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}

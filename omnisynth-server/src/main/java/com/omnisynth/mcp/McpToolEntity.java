package com.omnisynth.mcp;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * MCP 工具定义（P2-C）。
 *
 * <p>工具是网关调用的最小单位，例如 send_text_message、query_todo。
 * 入参 Schema 与示例参数用于调试台预填，不参与调用校验，
 * 真实环境应由工具服务端校验。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_mcp_tool", indexes = @Index(name = "idx_mcp_tool_service", columnList = "serviceId"))
public class McpToolEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 64)
    private String serviceId;

    @Column(nullable = false, length = 80)
    private String name;

    @Column(length = 300)
    private String description;

    /** 展示用方法：GET / POST */
    @Column(length = 8)
    private String method = "POST";

    /** 入参 Schema（JSON 文本），用于文档与调试台提示 */
    @Column(columnDefinition = "TEXT")
    private String inputSchema;

    /** 示例参数（JSON 文本），调试台默认填充 */
    @Column(columnDefinition = "TEXT")
    private String sampleJson;

    /** 是否启用：停用后网关拒绝调用 */
    @Column(nullable = false)
    private boolean enabled = true;
}

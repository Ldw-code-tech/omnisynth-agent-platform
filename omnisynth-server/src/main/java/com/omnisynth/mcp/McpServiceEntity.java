package com.omnisynth.mcp;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * MCP 服务注册信息（P2-C）。
 *
 * <p>一个 MCP 服务对应一套企业系统能力，例如企业微信、会议系统、OA。
 * 网关通过 {@link #transport} 决定调用方式，通过 {@link #secretRef} 解析凭证：
 * 凭证本身不落库，只保存「环境变量名」等引用。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_mcp_service")
public class McpServiceEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 120)
    private String name;

    /** 服务编码：工作流 tool 节点用它引用，例如 meeting.getReceiptStatus 中的 meeting */
    @Column(nullable = false, length = 60)
    private String code;

    /** 所属企业系统 */
    @Column(length = 60)
    private String system;

    /** 传输协议：Streamable HTTP / SSE / stdio */
    @Column(nullable = false, length = 20)
    private String transport = "Streamable HTTP";

    /** 调用端点：真实环境为 tools/call 地址；mock:// 前缀表示使用内置演示响应 */
    @Column(length = 300)
    private String endpoint;

    /** 鉴权方式：OAuth2 / API Key / mTLS */
    @Column(nullable = false, length = 12)
    private String auth = "API Key";

    /** 凭证引用：env:变量名 / prop:系统属性名，禁止保存明文密钥 */
    @Column(length = 120)
    private String secretRef;

    /** 状态：已上架 / 调试中 / 已下架 */
    @Column(nullable = false, length = 10)
    private String status = "调试中";

    @Column(length = 40)
    private String owner;

    @Column(length = 300)
    private String description;

    /** 工具数量：注册与种子数据写入时维护，列表直接展示 */
    private int toolCount;

    /** 累计调用量 */
    private long calls;

    /** 成功率（百分比），按 EWMA 平滑更新 */
    private double successRate;

    /** P95 延迟（毫秒），演示环境按 EWMA 近似 */
    private long p95;

    @Column(length = 40)
    private String tenantId = "t-1";

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}

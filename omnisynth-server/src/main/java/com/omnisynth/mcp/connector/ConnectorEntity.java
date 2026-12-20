package com.omnisynth.mcp.connector;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 应用连接器目录（M8 / T-M8-06）。
 *
 * <p>连接器是面向企业的「一键接入」入口：用户在目录里点连接，
 * 走 OAuth2 或 API Key 完成授权后，平台自动把该连接器的工具
 * 注册进 MCP 网关的同一张工具表，此后工作流与任务智能体
 * 通过既有网关调用，不存在第二套调用通道。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_connector", indexes = {
        @Index(name = "uk_connector_code", columnList = "tenantId,code", unique = true),
        @Index(name = "idx_connector_category", columnList = "category,status")
})
public class ConnectorEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(name = "tenant_id", nullable = false, length = 40)
    private String tenantId = "t-1";

    /** 目录唯一编码：wecom / wechat_mp / baidu_pan */
    @Column(nullable = false, length = 60)
    private String code;

    @Column(nullable = false, length = 120)
    private String name;

    /** 分类：办公 / 内容 / 存储 / 数据 */
    @Column(length = 40)
    private String category;

    @Column(length = 120)
    private String vendor;

    @Column(length = 600)
    private String description;

    /** 卡片图标文字：两字以内，前端按色块渲染 */
    @Column(length = 20)
    private String logoText;

    /** 授权方式：oauth2 / apikey / none */
    @Column(nullable = false, length = 16)
    private String authType = "oauth2";

    @Column(length = 400)
    private String authorizeUrl;

    @Column(length = 400)
    private String tokenUrl;

    @Column(length = 300)
    private String defaultScopes;

    /** 内置预置连接器不允许删除 */
    @Column(nullable = false)
    private boolean builtin;

    /** 状态：已上架 / 调试中 / 已下架 */
    @Column(nullable = false, length = 10)
    private String status = "调试中";

    /** 授权成功后自动注册的 MCP 服务 ID（与手工 MCP 工具同一注册表） */
    @Column(length = 64)
    private String serviceId;

    /** 工具清单模板：每行「工具名|说明|HTTP方法」 */
    @Column(columnDefinition = "TEXT")
    private String toolTemplate;

    /** 安全扫描结果：通过 / 警告 / 高风险 */
    @Column(length = 10)
    private String scanResult;

    @Column(length = 600)
    private String scanDetail;

    private int scopesCount;

    @Column(length = 64)
    private String owner;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}

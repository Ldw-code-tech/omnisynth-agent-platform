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
 * 连接器授权记录（M8 / T-M8-01）。
 *
 * <p>凭证安全口径：token、refresh_token、API Key 一律以
 * {@code aes:} 前缀的加密引用落库（复用 {@code LocalSecretProvider.encryptRef}），
 * 接口响应只回传末 4 位掩码，明文不出服务端。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_connector_auth", indexes = {
        @Index(name = "idx_connector_auth_connector", columnList = "connectorId,status"),
        @Index(name = "idx_connector_auth_owner", columnList = "tenantId,owner,scopeType")
})
public class ConnectorAuthEntity {

    public static final String STATUS_NONE = "未授权";
    public static final String STATUS_PENDING = "授权中";
    public static final String STATUS_OK = "已授权";
    public static final String STATUS_EXPIRED = "已失效";
    public static final String STATUS_REVOKED = "已撤销";

    @Id
    @Column(length = 64)
    private String id;

    @Column(name = "tenant_id", nullable = false, length = 40)
    private String tenantId = "t-1";

    @Column(nullable = false, length = 64)
    private String connectorId;

    /** 授权人 */
    @Column(length = 64)
    private String owner;

    /** 绑定范围：user 全局 / session 会话级 / task 任务级（T-M8-07 启用开关按此维度隔离） */
    @Column(nullable = false, length = 16)
    private String scopeType = "user";

    @Column(length = 64)
    private String scopeId;

    /** 授权方式：oauth2 / apikey */
    @Column(nullable = false, length = 16)
    private String authType = "apikey";

    /** API Key 加密引用 */
    @Column(length = 600)
    private String secretRef;

    /** 授权状态 */
    @Column(nullable = false, length = 16)
    private String status = STATUS_NONE;

    /** OAuth2 一次性 state，防 CSRF */
    @Column(length = 120)
    private String oauthState;

    /** access_token 加密引用 */
    @Column(length = 600)
    private String tokenRef;

    /** refresh_token 加密引用 */
    @Column(length = 600)
    private String refreshRef;

    private LocalDateTime expiresAt;

    /** 授权范围与账号标识 */
    @Column(length = 300)
    private String grantScope;

    @Column(length = 120)
    private String accountLabel;

    @Column(length = 300)
    private String lastError;

    /** 启用开关：关闭后该连接器工具不被任务/工作流调用 */
    @Column(nullable = false)
    private boolean enabled = true;

    private LocalDateTime authorizedAt;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}

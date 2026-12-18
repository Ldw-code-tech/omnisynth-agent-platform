package com.omnisynth.developer;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 发布渠道（T-M11-01）：把开发者应用以 iframe 或 JS SDK 形态嵌入外部站点。
 *
 * <p><b>与既有表的关系</b>：渠道不持有自己的密钥，鉴权复用所属应用的
 * {@link AppKeyEntity}；调用量复用 {@link DevUsageEntity}（appId = 所属应用，
 * keyId = {@code channel:<渠道 ID>}），因此「渠道调用统计」与开发者账单口径天然一致，
 * 不存在第二套计量表。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_publish_channel")
public class PublishChannelEntity {

    @Id
    @Column(length = 64)
    private String id;

    /** 所属开发者应用 */
    @Column(nullable = false, length = 64)
    private String appId;

    @Column(nullable = false, length = 120)
    private String name;

    /** 嵌入形态：embed（iframe）/ widget（JS 对话窗） */
    @Column(nullable = false, length = 16)
    private String mode = "embed";

    /** 渠道绑定的智能体，为空表示由调用方在初始化时指定 */
    @Column(length = 64)
    private String agentId;

    /** 允许加载的域名，逗号分隔；为空表示不限制（仅沙箱推荐） */
    @Column(columnDefinition = "TEXT")
    private String allowedDomains;

    @Column(length = 20)
    private String themeColor = "#165DFF";

    @Column(length = 120)
    private String title;

    @Column(length = 500)
    private String greeting;

    /** 启用 / 停用 */
    @Column(nullable = false, length = 10)
    private String status = "启用";

    private long calls;

    @Column(nullable = false, length = 40)
    private String owner;

    @Column(nullable = false, length = 40)
    private String tenantId = "t-1";

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}

-- M11 发布渠道扩展（T-M11-01）：iframe 嵌入与 JS SDK 的渠道配置表。
-- 渠道挂在开发者应用下，复用 os_app_key 中的密钥做 AppKey 鉴权，
-- 调用量复用 os_dev_usage（appId = 所属应用，keyId = channel:<渠道 ID>），不新建并行计量表。

CREATE TABLE IF NOT EXISTS os_publish_channel (
    id               VARCHAR(64)  NOT NULL,
    app_id           VARCHAR(64)  NOT NULL,
    name             VARCHAR(120) NOT NULL,
    mode             VARCHAR(16)  NOT NULL DEFAULT 'embed',
    agent_id         VARCHAR(64),
    allowed_domains  TEXT,
    theme_color      VARCHAR(20)  DEFAULT '#165DFF',
    title            VARCHAR(120),
    greeting         VARCHAR(500),
    status           VARCHAR(10)  NOT NULL DEFAULT '启用',
    calls            BIGINT       NOT NULL DEFAULT 0,
    owner            VARCHAR(40)  NOT NULL,
    tenant_id        VARCHAR(40)  NOT NULL DEFAULT 't-1',
    created_at       DATETIME,
    updated_at       DATETIME,
    PRIMARY KEY (id)
);

CREATE INDEX idx_publish_channel_app ON os_publish_channel (app_id);
CREATE INDEX idx_publish_channel_owner ON os_publish_channel (owner);

-- 应用连接器授权记录（M8 / T-M8-01）
-- 一行 = 某用户对某连接器的授权状态；凭证只存加密引用，绝不存明文
CREATE TABLE IF NOT EXISTS os_connector_auth (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(40) NOT NULL DEFAULT 't-1',
    connector_id VARCHAR(64) NOT NULL,
    -- 授权主体：授权人与绑定范围（user / session / task）
    owner VARCHAR(64),
    scope_type VARCHAR(16) NOT NULL DEFAULT 'user',
    scope_id VARCHAR(64),
    -- 授权方式：oauth2 / apikey
    auth_type VARCHAR(16) NOT NULL DEFAULT 'apikey',
    -- 凭证加密引用：aes: 前缀密文，禁止明文落库
    secret_ref VARCHAR(600),
    -- 授权状态：未授权 / 授权中 / 已授权 / 已失效 / 已撤销
    status VARCHAR(16) NOT NULL DEFAULT '未授权',
    -- OAuth2 状态：
    -- state 为一次性随机串（防 CSRF），仅在授权中有效
    oauth_state VARCHAR(120),
    -- 授权码 / access_token / refresh_token 均以加密引用形式保存
    token_ref VARCHAR(600),
    refresh_ref VARCHAR(600),
    expires_at DATETIME NULL,
    -- 授权范围与账号标识（如企业微信 corpid / 百度网盘 uk）
    grant_scope VARCHAR(300),
    account_label VARCHAR(120),
    -- 失败原因：授权失败时回填，便于排查
    last_error VARCHAR(300),
    enabled TINYINT(1) NOT NULL DEFAULT 1,
    authorized_at DATETIME NULL,
    created_at DATETIME NULL,
    updated_at DATETIME NULL,
    PRIMARY KEY (id)
);
CREATE INDEX idx_connector_auth_connector ON os_connector_auth (connector_id, status);
CREATE INDEX idx_connector_auth_owner ON os_connector_auth (tenant_id, owner, scope_type);

-- 连接器目录（M8 / T-M8-06）：与 MCP 服务同一注册表口径，用独立表承载目录元数据
CREATE TABLE IF NOT EXISTS os_connector (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(40) NOT NULL DEFAULT 't-1',
    -- 目录唯一编码：wecom / wechat_mp / baidu_pan 等
    code VARCHAR(60) NOT NULL,
    name VARCHAR(120) NOT NULL,
    -- 分类：办公 / 内容 / 存储 / 数据
    category VARCHAR(40),
    vendor VARCHAR(120),
    description VARCHAR(600),
    logo_text VARCHAR(20),
    -- 授权方式：oauth2 / apikey / none
    auth_type VARCHAR(16) NOT NULL DEFAULT 'oauth2',
    -- OAuth2 配置（非敏感部分）：授权地址 / token 地址 / scope / 回调
    authorize_url VARCHAR(400),
    token_url VARCHAR(400),
    default_scopes VARCHAR(300),
    -- 是否内置预置连接器：内置项不允许删除
    builtin TINYINT(1) NOT NULL DEFAULT 0,
    -- 状态：已上架 / 调试中 / 已下架
    status VARCHAR(10) NOT NULL DEFAULT '调试中',
    -- 授权成功后自动注册的 MCP 服务 ID（T-M8-04 同一注册表）
    service_id VARCHAR(64),
    -- 工具清单模板：每行「工具名|说明|HTTP方法」
    tool_template TEXT,
    -- 安全扫描结果：通过 / 警告 / 高风险
    scan_result VARCHAR(10),
    scan_detail VARCHAR(600),
    scopes_count INT NOT NULL DEFAULT 0,
    owner VARCHAR(64),
    created_at DATETIME NULL,
    updated_at DATETIME NULL,
    PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_connector_code ON os_connector (tenant_id, code);
CREATE INDEX idx_connector_category ON os_connector (category, status);

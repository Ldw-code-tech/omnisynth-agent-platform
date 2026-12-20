-- ==== 平台生产化加固 · SSO 角色映射与降级状态（M16 / T-M16-05、T-M16-14） ====
-- 为什么单独建两张表而不是加列：
--   1) os_sso_role_mapping 是「IdP 组/角色 → 平台角色」的对照字典，一个 IdP 可映射多条，
--      与 os_role 是多对一关系，放进 os_role 会造成同一角色被多方写、且无法表达「未映射」；
--      平台角色始终回查 os_role，本表只做映射，不复制角色定义（不产生并行数据源）。
--   2) os_sso_login_log 记录每次 SSO/LDAP 登录的通道、映射结果与降级情况，
--      用于「未映射按最小权限，首次登录可审批开通」的追溯，也用于设置页展示最近状态。
--
-- 存量平滑：两张表为空时，SSO 未启用（一期默认），本地账号密码登录行为完全不变。
--
-- 兼容性：MySQL8 与 H2(MySQL 模式) 通用语法，不使用 JSON 列与方言函数；长文本 TEXT，时间 DATETIME。

-- IdP 角色/组 → 平台角色映射
CREATE TABLE IF NOT EXISTS os_sso_role_mapping (
    id VARCHAR(64) NOT NULL,
    -- 身份源协议：oidc / saml / ldap，* 表示对所有协议生效
    protocol VARCHAR(16) NOT NULL DEFAULT '*',
    -- IdP 侧角色名或组名（大小写不敏感匹配，统一按小写比对）
    idp_group VARCHAR(200) NOT NULL,
    -- 平台角色 key，必须存在于 os_role.role_key
    role_key VARCHAR(30) NOT NULL,
    tenant_id VARCHAR(40) NOT NULL DEFAULT 't-1',
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    description VARCHAR(300),
    created_at DATETIME NULL,
    updated_at DATETIME NULL,
    PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_sso_role_mapping ON os_sso_role_mapping (protocol, idp_group, role_key);

-- SSO / LDAP 登录流水：通道、映射结果、降级标注
CREATE TABLE IF NOT EXISTS os_sso_login_log (
    id VARCHAR(64) NOT NULL,
    protocol VARCHAR(16) NOT NULL,
    account VARCHAR(120),
    -- 平台账号是否已开通：已开通 / 未开通 / 已停用
    account_status VARCHAR(20),
    -- IdP 下发的组/角色原文，逗号分隔，便于排查映射未命中
    idp_groups VARCHAR(1000),
    -- 实际生效的平台角色；未映射时记录默认最小权限角色
    mapped_role VARCHAR(30),
    -- 是否走了降级链路（IdP 不可达回落本地认证等）
    degraded BOOLEAN NOT NULL DEFAULT FALSE,
    degrade_reason VARCHAR(300),
    success BOOLEAN NOT NULL DEFAULT FALSE,
    detail VARCHAR(500),
    tenant_id VARCHAR(40) NOT NULL DEFAULT 't-1',
    created_at DATETIME NULL,
    PRIMARY KEY (id)
);
CREATE INDEX idx_sso_login_created ON os_sso_login_log (created_at);
CREATE INDEX idx_sso_login_account ON os_sso_login_log (account);

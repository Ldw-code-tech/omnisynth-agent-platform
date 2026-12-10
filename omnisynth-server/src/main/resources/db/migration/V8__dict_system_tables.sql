-- =====================================================================
-- V8__dict_system_tables.sql
-- 用途：补齐「实体存在、迁移脚本缺失」的 12 张表，并全量核对 V1~V7 已建表
--       与实体字段后补列。
--
-- 一、新建 12 张表（与实体字段逐一对应：列名遵循 Spring 默认命名
--     camelCase→snake_case，实体显式 @Column(name=...) 的以显式名为准）：
--     os_dict_type / os_dict_item   —— 系统管理 · 字典（DictType/DictItem）
--     os_system_setting             —— 平台系统设置（单行配置）
--     os_menu_config                —— 租户菜单配置
--     os_department                 —— 部门目录
--     os_notification               —— 站内通知
--     os_chat_feedback              —— 智能体反馈
--     os_component / os_atom        —— 组件与原子能力目录
--     os_dev_app / os_app_key / os_dev_usage —— 开发者中心
--
-- 二、既有表补列（ALTER TABLE ... ADD COLUMN，见文件末尾）：
--     V1/V2 表缺列：os_user(phone/avatar)、os_tenant(call_quota)、
--     os_agent(versions_json/versions_snapshot_json)、os_workflow(versions_snapshot_json)、
--     os_chat_session(tenant_id)、os_audit(tenant_id)、
--     os_llm_model(token_quota/tokens_used/tokens_in/tokens_out)；
--     V3/V4/V5 表列名用了驼峰（如 targetType），而实体字段按 Spring 默认命名
--     映射为 snake_case（target_type），JPA 运行时只访问 snake_case 列，等价缺列：
--     os_approval、os_mcp_project、os_mcp_import_job 三表补齐实体映射列。
--     驼峰遗留列按约定不删除、不改 V3/V4/V5 脚本，仅在交付说明中报告。
--
-- 三、兼容性（MySQL 8 与 H2 MySQL 模式）：
--     - 布尔列用 TINYINT(1) NOT NULL DEFAULT 0/1，不用 b'1' 位字面量（H2 不支持）；
--     - MySQL 8 不支持 ADD COLUMN IF NOT EXISTS，故 ALTER 按 V2/V7 既有写法
--       使用 ADD COLUMN，且每条 ALTER 只补一列（V2/V7 的多列逗号写法 H2 不支持）；
--     - 建表统一 CREATE TABLE IF NOT EXISTS ... ENGINE = InnoDB
--       DEFAULT CHARSET = utf8mb4，主键/唯一约束/索引写在建表语句内（同 V6）。
-- =====================================================================

-- ---------------------------------------------------------------------
-- 系统管理 · 字典类型（DictTypeEntity）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS os_dict_type (
    id VARCHAR(40) NOT NULL,
    code VARCHAR(60) NOT NULL,
    name VARCHAR(60) NOT NULL,
    description VARCHAR(200),
    status VARCHAR(10) NOT NULL,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_dict_type_code (code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- ---------------------------------------------------------------------
-- 系统管理 · 字典项（DictItemEntity，type_code/item_label/item_value 为显式列名）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS os_dict_item (
    id VARCHAR(40) NOT NULL,
    type_code VARCHAR(60) NOT NULL,
    item_label VARCHAR(60) NOT NULL,
    item_value VARCHAR(60) NOT NULL,
    sort_order INT NOT NULL DEFAULT 0,
    status VARCHAR(10) NOT NULL,
    description VARCHAR(200),
    created_at DATETIME(6),
    updated_at DATETIME(6),
    tenant_id VARCHAR(40),
    PRIMARY KEY (id),
    UNIQUE KEY uk_dict_item_type_value (type_code, item_value),
    KEY idx_dict_item_type (type_code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- ---------------------------------------------------------------------
-- 平台系统设置（SystemSettingEntity，单行表，固定主键 "global"）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS os_system_setting (
    id VARCHAR(20) NOT NULL,
    platform_name VARCHAR(40) NOT NULL,
    platform_subtitle VARCHAR(60),
    logo TEXT,
    login_slogan VARCHAR(200),
    footer_text VARCHAR(120),
    beian_no VARCHAR(60),
    contact_email VARCHAR(80),
    updated_at DATETIME(6),
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- ---------------------------------------------------------------------
-- 租户菜单配置（MenuConfigEntity，tenant_id + menu_key 唯一）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS os_menu_config (
    id VARCHAR(40) NOT NULL,
    tenant_id VARCHAR(40) NOT NULL,
    menu_key VARCHAR(60) NOT NULL,
    parent_key VARCHAR(60),
    title VARCHAR(60) NOT NULL,
    path VARCHAR(160),
    icon VARCHAR(40),
    module VARCHAR(30),
    hidden TINYINT(1) NOT NULL DEFAULT 0,
    deleted TINYINT(1) NOT NULL DEFAULT 0,
    custom TINYINT(1) NOT NULL DEFAULT 0,
    sort_order INT NOT NULL DEFAULT 0,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_menu_config_tenant_key (tenant_id, menu_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- ---------------------------------------------------------------------
-- 部门目录（DepartmentEntity）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS os_department (
    id VARCHAR(40) NOT NULL,
    name VARCHAR(80) NOT NULL,
    parent_id VARCHAR(40),
    sort INT NOT NULL DEFAULT 0,
    created_at DATETIME(6),
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- ---------------------------------------------------------------------
-- 站内通知（NotificationEntity，read 为保留字加反引号，同 V1 time 写法）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS os_notification (
    id VARCHAR(64) NOT NULL,
    user_id VARCHAR(40) NOT NULL,
    title VARCHAR(120) NOT NULL,
    content VARCHAR(500),
    type VARCHAR(20),
    `read` TINYINT(1) NOT NULL DEFAULT 0,
    link_type VARCHAR(20),
    link_id VARCHAR(64),
    created_at DATETIME(6),
    tenant_id VARCHAR(40),
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- ---------------------------------------------------------------------
-- 智能体反馈（FeedbackEntity）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS os_chat_feedback (
    id VARCHAR(64) NOT NULL,
    session_id VARCHAR(64) NOT NULL,
    user_id VARCHAR(40) NOT NULL,
    agent_id VARCHAR(64),
    agent_name VARCHAR(120),
    rating INT NOT NULL DEFAULT 0,
    comment VARCHAR(500),
    tags_json TEXT,
    created_at DATETIME(6),
    tenant_id VARCHAR(40),
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- ---------------------------------------------------------------------
-- 组件目录（ComponentEntity）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS os_component (
    id VARCHAR(64) NOT NULL,
    name VARCHAR(120) NOT NULL,
    category VARCHAR(20) NOT NULL,
    version VARCHAR(16) NOT NULL,
    description VARCHAR(500),
    dependencies_json TEXT,
    calls BIGINT NOT NULL DEFAULT 0,
    success_rate DOUBLE NOT NULL DEFAULT 0,
    status VARCHAR(10) NOT NULL,
    updated_at DATETIME(6),
    tenant_id VARCHAR(40),
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- ---------------------------------------------------------------------
-- 原子能力目录（AtomEntity）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS os_atom (
    id VARCHAR(64) NOT NULL,
    name VARCHAR(120) NOT NULL,
    category VARCHAR(20) NOT NULL,
    version VARCHAR(16) NOT NULL,
    description VARCHAR(500),
    engine VARCHAR(80),
    calls BIGINT NOT NULL DEFAULT 0,
    success_rate DOUBLE NOT NULL DEFAULT 0,
    p95 BIGINT NOT NULL DEFAULT 0,
    status VARCHAR(10) NOT NULL,
    updated_at DATETIME(6),
    tenant_id VARCHAR(40),
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- ---------------------------------------------------------------------
-- 开发者应用（DevAppEntity）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS os_dev_app (
    id VARCHAR(64) NOT NULL,
    name VARCHAR(120) NOT NULL,
    description VARCHAR(500),
    owner VARCHAR(40) NOT NULL,
    environment VARCHAR(10) NOT NULL,
    endpoint VARCHAR(300),
    status VARCHAR(10) NOT NULL,
    calls BIGINT NOT NULL DEFAULT 0,
    call_quota BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    tenant_id VARCHAR(40),
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- ---------------------------------------------------------------------
-- 应用密钥（AppKeyEntity）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS os_app_key (
    id VARCHAR(64) NOT NULL,
    app_id VARCHAR(64) NOT NULL,
    name VARCHAR(60) NOT NULL,
    prefix VARCHAR(40) NOT NULL,
    secret_hash VARCHAR(128) NOT NULL,
    environment VARCHAR(10) NOT NULL,
    status VARCHAR(10) NOT NULL,
    call_quota BIGINT NOT NULL DEFAULT 0,
    calls BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(6),
    last_used_at DATETIME(6),
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- ---------------------------------------------------------------------
-- 开发者用量（DevUsageEntity）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS os_dev_usage (
    id VARCHAR(96) NOT NULL,
    app_id VARCHAR(64) NOT NULL,
    key_id VARCHAR(64),
    period VARCHAR(10) NOT NULL,
    calls BIGINT NOT NULL DEFAULT 0,
    tokens BIGINT NOT NULL DEFAULT 0,
    updated_at DATETIME(6),
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- =====================================================================
-- 既有表补列（核对 V1~V7 后发现实体有字段、建表脚本缺列）
-- 每条 ALTER 只补一列，兼容 MySQL 8 与 H2 MySQL 模式
-- =====================================================================

-- ---- V1__baseline.sql 缺列 ----

-- UserEntity：phone / avatar
ALTER TABLE os_user ADD COLUMN phone VARCHAR(20);
ALTER TABLE os_user ADD COLUMN avatar TEXT;

-- TenantEntity：call_quota（实体 columnDefinition "bigint default 0"）
ALTER TABLE os_tenant ADD COLUMN call_quota BIGINT NOT NULL DEFAULT 0;

-- AgentEntity：版本队列与快照（versions_json/versions_snapshot_json）
ALTER TABLE os_agent ADD COLUMN versions_json TEXT;
ALTER TABLE os_agent ADD COLUMN versions_snapshot_json TEXT;

-- WorkflowEntity：版本快照（versions_snapshot_json）
ALTER TABLE os_workflow ADD COLUMN versions_snapshot_json TEXT;

-- ChatSessionEntity：tenant_id
ALTER TABLE os_chat_session ADD COLUMN tenant_id VARCHAR(40);

-- AuditEntity：tenant_id
ALTER TABLE os_audit ADD COLUMN tenant_id VARCHAR(40);

-- LlmModelEntity：token_quota / tokens_used / tokens_in / tokens_out
-- （实体 columnDefinition "bigint default 0"）
ALTER TABLE os_llm_model ADD COLUMN token_quota BIGINT NOT NULL DEFAULT 0;
ALTER TABLE os_llm_model ADD COLUMN tokens_used BIGINT NOT NULL DEFAULT 0;
ALTER TABLE os_llm_model ADD COLUMN tokens_in BIGINT NOT NULL DEFAULT 0;
ALTER TABLE os_llm_model ADD COLUMN tokens_out BIGINT NOT NULL DEFAULT 0;

-- ---- V3__approval_center.sql 缺列 ----
-- 说明：V3 用驼峰列名建表（targetType 等），实体字段按 Spring 默认命名映射为
-- snake_case，JPA 查询/写入只访问 snake_case 列，故补建实体映射列；
-- 驼峰遗留列（targetType/targetId/targetName/targetVersion/reviewedAt/
-- snapshotJson/createdAt/tenantId）按约定保留，仅报告不处理。

ALTER TABLE os_approval ADD COLUMN target_type VARCHAR(20) NOT NULL DEFAULT '';
ALTER TABLE os_approval ADD COLUMN target_id VARCHAR(64) NOT NULL DEFAULT '';
ALTER TABLE os_approval ADD COLUMN target_name VARCHAR(120) NOT NULL DEFAULT '';
ALTER TABLE os_approval ADD COLUMN target_version VARCHAR(40);
ALTER TABLE os_approval ADD COLUMN reviewed_at DATETIME(6);
ALTER TABLE os_approval ADD COLUMN snapshot_json TEXT;
ALTER TABLE os_approval ADD COLUMN created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6);
ALTER TABLE os_approval ADD COLUMN tenant_id VARCHAR(40);

-- ---- V4__mcp_server_builder.sql 缺列 ----
-- 驼峰遗留列（serverName/toolsJson/registeredServiceId/createdAt/updatedAt/tenantId）
-- 同上，保留并仅报告。

ALTER TABLE os_mcp_project ADD COLUMN server_name VARCHAR(120) NOT NULL DEFAULT '';
ALTER TABLE os_mcp_project ADD COLUMN tools_json TEXT;
ALTER TABLE os_mcp_project ADD COLUMN registered_service_id VARCHAR(64);
ALTER TABLE os_mcp_project ADD COLUMN created_at DATETIME(6);
ALTER TABLE os_mcp_project ADD COLUMN updated_at DATETIME(6);
ALTER TABLE os_mcp_project ADD COLUMN tenant_id VARCHAR(40);

-- ---- V5__mcp_tool_import.sql 缺列 ----
-- 驼峰遗留列（repoUrl/repoType/parseMode/filesAnalyzed/importedServiceId/
-- importedToolCount/ownerActor/resultJson/createdAt/updatedAt/tenantId）
-- 同上，保留并仅报告。

ALTER TABLE os_mcp_import_job ADD COLUMN repo_url VARCHAR(500) NOT NULL DEFAULT '';
ALTER TABLE os_mcp_import_job ADD COLUMN repo_type VARCHAR(20);
ALTER TABLE os_mcp_import_job ADD COLUMN owner_actor VARCHAR(40);
ALTER TABLE os_mcp_import_job ADD COLUMN parse_mode VARCHAR(20);
ALTER TABLE os_mcp_import_job ADD COLUMN files_analyzed INT NOT NULL DEFAULT 0;
ALTER TABLE os_mcp_import_job ADD COLUMN imported_service_id VARCHAR(64);
ALTER TABLE os_mcp_import_job ADD COLUMN imported_tool_count INT NOT NULL DEFAULT 0;
ALTER TABLE os_mcp_import_job ADD COLUMN result_json TEXT;
ALTER TABLE os_mcp_import_job ADD COLUMN created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6);
ALTER TABLE os_mcp_import_job ADD COLUMN updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6);
ALTER TABLE os_mcp_import_job ADD COLUMN tenant_id VARCHAR(40);

-- ---- V2__model_custom_endpoint.sql / V6__dispatch_center.sql / V7__agent_category.sql ----
-- 经逐列核对，V2 补列、V6 六张表、V7 补列与实体字段完全一致，无需补列。

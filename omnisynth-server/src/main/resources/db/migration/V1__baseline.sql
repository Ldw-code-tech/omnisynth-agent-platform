-- =============================================================================
-- 万象智合 OmniSynth · 生产基线（MySQL 8）
-- -----------------------------------------------------------------------------
-- 说明：
--   1. 本脚本是生产环境唯一建表入口，由 Flyway 在应用启动时执行；
--   2. 全部语句使用 IF NOT EXISTS，兼容已有库平滑纳管；
--   3. 已存在的库通过 baseline-on-migrate 建立版本基线，不会重复破坏数据；
--   4. 字符集统一 utf8mb4，主键使用业务可读 ID。
-- =============================================================================

-- ---------------------------- 账号与权限 -------------------------------------
CREATE TABLE IF NOT EXISTS os_user (
    id            VARCHAR(40)  NOT NULL,
    name          VARCHAR(40)  NOT NULL,
    account       VARCHAR(60)  NOT NULL,
    password_hash VARCHAR(128) NOT NULL,
    salt          VARCHAR(64)  NOT NULL,
    role_key      VARCHAR(30)  NOT NULL,
    department    VARCHAR(60),
    status        VARCHAR(10)  NOT NULL DEFAULT '启用',
    tenant_id     VARCHAR(40),
    last_login    DATETIME(6),
    created_at    DATETIME(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_account (account)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS os_role (
    role_key         VARCHAR(30)  NOT NULL,
    name             VARCHAR(60)  NOT NULL,
    description      VARCHAR(300),
    usage_json       TEXT,
    manage_json      TEXT,
    modules_json     TEXT,
    permissions_json TEXT,
    builtin          BIT(1)       NOT NULL DEFAULT b'1',
    PRIMARY KEY (role_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS os_permission (
    permission_key VARCHAR(80) NOT NULL,
    name           VARCHAR(80) NOT NULL,
    type           VARCHAR(8)  NOT NULL,
    module         VARCHAR(60),
    description    VARCHAR(200),
    sort           INT         NOT NULL DEFAULT 0,
    PRIMARY KEY (permission_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS os_tenant (
    id         VARCHAR(40)  NOT NULL,
    name       VARCHAR(120) NOT NULL,
    plan       VARCHAR(20),
    seats      INT          NOT NULL DEFAULT 0,
    used_seats INT          NOT NULL DEFAULT 0,
    calls      BIGINT       NOT NULL DEFAULT 0,
    status     VARCHAR(12)  NOT NULL DEFAULT '正常',
    expire_at  DATE,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- ---------------------------- 智能体与工作流 ---------------------------------
CREATE TABLE IF NOT EXISTS os_agent (
    id                VARCHAR(64)  NOT NULL,
    name              VARCHAR(120) NOT NULL,
    domain            VARCHAR(80),
    group_name        VARCHAR(80),
    form              VARCHAR(30),
    owner             VARCHAR(40),
    priority          VARCHAR(4),
    status            VARCHAR(16)  NOT NULL DEFAULT '草稿',
    version           VARCHAR(16)  NOT NULL DEFAULT 'v0.1',
    description       VARCHAR(500),
    hitl              BIT(1)       NOT NULL DEFAULT b'0',
    calls             BIGINT       NOT NULL DEFAULT 0,
    success_rate      DOUBLE       NOT NULL DEFAULT 0,
    satisfaction      DOUBLE       NOT NULL DEFAULT 0,
    inputs_json       TEXT,
    capabilities_json TEXT,
    workflow_id       VARCHAR(64),
    visible_to_json   TEXT,
    usage_scopes_json TEXT,
    manage_scopes_json TEXT,
    prompt            TEXT,
    model_id          VARCHAR(120),
    tools_json        TEXT,
    knowledge_ids_json TEXT,
    tenant_id         VARCHAR(40),
    created_at        DATETIME(6),
    updated_at        DATETIME(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_agent_name (name)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS os_agent_favorite (
    id         VARCHAR(64) NOT NULL,
    owner      VARCHAR(40) NOT NULL,
    agent_id   VARCHAR(64) NOT NULL,
    created_at DATETIME(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_agent_fav_owner_agent (owner, agent_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS os_workflow (
    id            VARCHAR(64)  NOT NULL,
    name          VARCHAR(120) NOT NULL,
    description   VARCHAR(500),
    domain        VARCHAR(80),
    owner         VARCHAR(40),
    priority      VARCHAR(4),
    status        VARCHAR(16)  NOT NULL DEFAULT '草稿',
    version       VARCHAR(16)  NOT NULL DEFAULT 'v0.1',
    nodes_json    TEXT,
    edges_json    TEXT,
    versions_json TEXT,
    runs          BIGINT       NOT NULL DEFAULT 0,
    success_rate  DOUBLE       NOT NULL DEFAULT 0,
    avg_cost_ms   BIGINT       NOT NULL DEFAULT 0,
    trigger_type  VARCHAR(20),
    hitl          BIT(1)       NOT NULL DEFAULT b'0',
    tenant_id     VARCHAR(40),
    created_at    DATETIME(6),
    updated_at    DATETIME(6),
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- ---------------------------- 运行引擎 ---------------------------------------
CREATE TABLE IF NOT EXISTS os_execution (
    id                 VARCHAR(64)  NOT NULL,
    workflow_id        VARCHAR(64)  NOT NULL,
    workflow_name      VARCHAR(120) NOT NULL,
    status             VARCHAR(20)  NOT NULL DEFAULT 'RUNNING',
    trigger_type       VARCHAR(20),
    initiator          VARCHAR(40),
    input_json         TEXT,
    output_json        TEXT,
    dsl_json           TEXT,
    current_node_id    VARCHAR(16),
    current_node_label VARCHAR(120),
    hitl_node_id       VARCHAR(64),
    hitl_approved      BIT(1),
    hitl_opinion       VARCHAR(300),
    error_message      VARCHAR(500),
    total_nodes        INT          NOT NULL DEFAULT 0,
    finished_nodes     INT          NOT NULL DEFAULT 0,
    started_at         DATETIME(6)  NOT NULL,
    finished_at        DATETIME(6),
    duration_ms        BIGINT       NOT NULL DEFAULT 0,
    tenant_id          VARCHAR(40),
    PRIMARY KEY (id),
    KEY idx_execution_workflow (workflow_id),
    KEY idx_execution_status (status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS os_execution_node (
    id            VARCHAR(64)  NOT NULL,
    execution_id  VARCHAR(64)  NOT NULL,
    node_id       VARCHAR(64)  NOT NULL,
    node_type     VARCHAR(20),
    node_label    VARCHAR(120),
    seq           INT          NOT NULL DEFAULT 0,
    status        VARCHAR(12)  NOT NULL DEFAULT 'PENDING',
    started_at    DATETIME(6),
    finished_at   DATETIME(6),
    duration_ms   BIGINT       NOT NULL DEFAULT 0,
    retry_count   INT          NOT NULL DEFAULT 0,
    output_json   TEXT,
    error_message VARCHAR(500),
    PRIMARY KEY (id),
    KEY idx_exec_node_execution (execution_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS os_hitl_task (
    id            VARCHAR(64)  NOT NULL,
    execution_id  VARCHAR(64)  NOT NULL,
    node_id       VARCHAR(64)  NOT NULL,
    title         VARCHAR(160) NOT NULL,
    agent_name    VARCHAR(120),
    workflow_name VARCHAR(120),
    risk          VARCHAR(4),
    applicant     VARCHAR(40),
    created_at    DATETIME(6)  NOT NULL,
    deadline      DATETIME(6),
    payload       TEXT,
    status        VARCHAR(12)  NOT NULL DEFAULT '待确认',
    opinion       VARCHAR(300),
    decided_by    VARCHAR(40),
    decided_at    DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_hitl_execution (execution_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- ---------------------------- 知识库 -----------------------------------------
CREATE TABLE IF NOT EXISTS os_knowledge_base (
    id              VARCHAR(64)  NOT NULL,
    name            VARCHAR(120) NOT NULL,
    description     VARCHAR(500),
    owner           VARCHAR(40),
    department      VARCHAR(60),
    visibility      VARCHAR(8)   NOT NULL DEFAULT '内部',
    retrieval       VARCHAR(16)  NOT NULL DEFAULT '混合检索',
    embedding_model VARCHAR(80),
    docs            INT          NOT NULL DEFAULT 0,
    chunks          INT          NOT NULL DEFAULT 0,
    vectorized      BIT(1)       NOT NULL DEFAULT b'0',
    bound_agents    INT          NOT NULL DEFAULT 0,
    hit_rate        DOUBLE       NOT NULL DEFAULT 0,
    status          VARCHAR(8)   NOT NULL DEFAULT '启用',
    tenant_id       VARCHAR(40),
    created_at      DATETIME(6),
    updated_at      DATETIME(6),
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS os_knowledge_doc (
    id            VARCHAR(64)  NOT NULL,
    kb_id         VARCHAR(64)  NOT NULL,
    file_name     VARCHAR(200) NOT NULL,
    file_type     VARCHAR(20),
    size_bytes    BIGINT       NOT NULL DEFAULT 0,
    status        VARCHAR(12)  NOT NULL DEFAULT '已完成',
    chunks        INT          NOT NULL DEFAULT 0,
    error_message VARCHAR(300),
    uploaded_at   DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_kb_doc_kb (kb_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS os_knowledge_chunk (
    id        VARCHAR(64) NOT NULL,
    kb_id     VARCHAR(64) NOT NULL,
    doc_id    VARCHAR(64) NOT NULL,
    doc_name  VARCHAR(200),
    seq       INT         NOT NULL DEFAULT 0,
    content   TEXT,
    keywords  TEXT,
    embedding TEXT,
    PRIMARY KEY (id),
    KEY idx_kb_chunk_kb (kb_id),
    KEY idx_kb_chunk_doc (doc_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- ---------------------------- MCP 网关与模型 ---------------------------------
CREATE TABLE IF NOT EXISTS os_mcp_service (
    id              VARCHAR(64)  NOT NULL,
    name            VARCHAR(120) NOT NULL,
    code            VARCHAR(60)  NOT NULL,
    system_name     VARCHAR(60),
    transport       VARCHAR(20)  NOT NULL DEFAULT 'Streamable HTTP',
    endpoint        VARCHAR(300),
    auth            VARCHAR(12)  NOT NULL DEFAULT 'API Key',
    secret_ref      VARCHAR(120),
    status          VARCHAR(10)  NOT NULL DEFAULT '调试中',
    owner           VARCHAR(40),
    description     VARCHAR(300),
    tool_count      INT          NOT NULL DEFAULT 0,
    calls           BIGINT       NOT NULL DEFAULT 0,
    success_rate    DOUBLE       NOT NULL DEFAULT 0,
    p95             BIGINT       NOT NULL DEFAULT 0,
    health_status   VARCHAR(8),
    last_health_at  DATETIME(6),
    health_latency  BIGINT       NOT NULL DEFAULT 0,
    tenant_id       VARCHAR(40),
    created_at      DATETIME(6),
    updated_at      DATETIME(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_mcp_service_code (code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS os_mcp_tool (
    id           VARCHAR(64) NOT NULL,
    service_id   VARCHAR(64) NOT NULL,
    name         VARCHAR(80) NOT NULL,
    description  VARCHAR(300),
    method       VARCHAR(8),
    input_schema TEXT,
    sample_json  TEXT,
    enabled      BIT(1)      NOT NULL DEFAULT b'1',
    PRIMARY KEY (id),
    KEY idx_mcp_tool_service (service_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS os_llm_model (
    id                VARCHAR(64)  NOT NULL,
    provider          VARCHAR(60),
    name              VARCHAR(120) NOT NULL,
    model_id          VARCHAR(120),
    context_window    VARCHAR(20),
    capabilities      VARCHAR(200),
    price_in          DOUBLE       NOT NULL DEFAULT 0,
    price_out         DOUBLE       NOT NULL DEFAULT 0,
    status            VARCHAR(10)  NOT NULL DEFAULT '启用',
    private_deploy    BIT(1)       NOT NULL DEFAULT b'0',
    compliance        VARCHAR(16),
    calls_today       BIGINT       NOT NULL DEFAULT 0,
    avg_latency       BIGINT       NOT NULL DEFAULT 0,
    priority          INT          NOT NULL DEFAULT 10,
    fallback_model_id VARCHAR(120),
    tenant_id         VARCHAR(40),
    created_at        DATETIME(6),
    updated_at        DATETIME(6),
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- ---------------------------- 审计 / 订阅 / 治理 -----------------------------
CREATE TABLE IF NOT EXISTS os_audit (
    id            VARCHAR(64)  NOT NULL,
    `time`        DATETIME(6)  NOT NULL,
    actor         VARCHAR(40)  NOT NULL,
    action        VARCHAR(80)  NOT NULL,
    resource      VARCHAR(160),
    resource_type VARCHAR(20),
    result        VARCHAR(10),
    ip            VARCHAR(40),
    detail        VARCHAR(500),
    PRIMARY KEY (id),
    KEY idx_audit_time (`time`),
    KEY idx_audit_actor (actor)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS os_subscription (
    id          VARCHAR(64) NOT NULL,
    owner       VARCHAR(40) NOT NULL,
    target_type VARCHAR(12) NOT NULL,
    target_id   VARCHAR(64) NOT NULL,
    created_at  DATETIME(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_sub_owner_target (owner, target_type, target_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS os_sensitive_word (
    id          VARCHAR(64)  NOT NULL,
    word        VARCHAR(120) NOT NULL,
    category    VARCHAR(20),
    level       VARCHAR(4),
    action      VARCHAR(8),
    replacement VARCHAR(40),
    status      VARCHAR(8)   NOT NULL DEFAULT '启用',
    created_at  DATETIME(6),
    updated_at  DATETIME(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_sensitive_word (word)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS os_data_policy (
    id         VARCHAR(64)  NOT NULL,
    name       VARCHAR(120) NOT NULL,
    level      VARCHAR(8)   NOT NULL DEFAULT '内部',
    scope      VARCHAR(20),
    rule_text  TEXT,
    enabled    BIT(1)       NOT NULL DEFAULT b'1',
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS os_risk_event (
    id         VARCHAR(64)  NOT NULL,
    title      VARCHAR(160) NOT NULL,
    level      VARCHAR(4)   NOT NULL DEFAULT '中',
    type       VARCHAR(20),
    target     VARCHAR(160),
    detail     TEXT,
    status     VARCHAR(8)   NOT NULL DEFAULT '待处置',
    reporter   VARCHAR(40),
    handler    VARCHAR(40),
    resolution VARCHAR(300),
    created_at DATETIME(6),
    handled_at DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_risk_status (status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- ---------------------------- 会话与运营 -------------------------------------
CREATE TABLE IF NOT EXISTS os_chat_session (
    id         VARCHAR(64)  NOT NULL,
    agent_id   VARCHAR(64),
    agent_name VARCHAR(120),
    title      VARCHAR(160) NOT NULL,
    status     VARCHAR(8)   NOT NULL DEFAULT '进行中',
    owner      VARCHAR(40)  NOT NULL,
    model_id   VARCHAR(120),
    kb_ids_json TEXT,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_chat_owner (owner)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS os_chat_message (
    id         VARCHAR(64) NOT NULL,
    session_id VARCHAR(64) NOT NULL,
    role       VARCHAR(12) NOT NULL,
    content    TEXT,
    tokens     INT         NOT NULL DEFAULT 0,
    latency_ms BIGINT      NOT NULL DEFAULT 0,
    created_at DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_chat_msg_session (session_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS os_announcement (
    id           VARCHAR(64)  NOT NULL,
    title        VARCHAR(160) NOT NULL,
    type         VARCHAR(20),
    publisher    VARCHAR(40),
    content      TEXT,
    published_at DATETIME(6)  NOT NULL,
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

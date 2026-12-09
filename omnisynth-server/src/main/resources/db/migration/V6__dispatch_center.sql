-- =============================================================================
-- 智能体调度中心：项目 / 成员 / 智能体池 / 任务 / 事件流 / 工作流节点绑定
-- -----------------------------------------------------------------------------
-- 设计说明：
--   1. 调度侧只保存 agent_id 外键，提示词、模型、工具、知识库仍从 os_agent 读取；
--   2. 项目是协作与任务隔离边界，所有表强制 tenant_id 过滤；
--   3. 任务事件只追加不修改，群聊沟通、委派、状态流转统一沉淀为事件流；
--   4. 索引直接写在 CREATE TABLE 内，保证 MySQL 与 H2 MySQL 模式均可平滑升级。
-- =============================================================================

-- 调度项目：借鉴 DS-Bot room.goal，目标含 objective / acceptance / constraints / stages
CREATE TABLE IF NOT EXISTS os_dispatch_project (
    id            VARCHAR(64)  NOT NULL,
    tenant_id     VARCHAR(40)  NOT NULL,
    name          VARCHAR(120) NOT NULL,
    description   VARCHAR(500),
    owner_id      VARCHAR(40)  NOT NULL,
    goal_json     TEXT,
    goal_version  INT          NOT NULL DEFAULT 1,
    status        VARCHAR(20)  NOT NULL DEFAULT 'active',
    created_at    DATETIME(6)  NOT NULL,
    updated_at    DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_dispatch_project_tenant (tenant_id),
    KEY idx_dispatch_project_owner (tenant_id, owner_id),
    KEY idx_dispatch_project_status (tenant_id, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- 项目组成员：owner / member / observer
CREATE TABLE IF NOT EXISTS os_dispatch_project_member (
    id            VARCHAR(64)  NOT NULL,
    tenant_id     VARCHAR(40)  NOT NULL,
    project_id    VARCHAR(64)  NOT NULL,
    user_id       VARCHAR(40)  NOT NULL,
    role          VARCHAR(20)  NOT NULL DEFAULT 'member',
    created_at    DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_dispatch_member (tenant_id, project_id, user_id),
    KEY idx_dispatch_member_project (tenant_id, project_id),
    KEY idx_dispatch_member_user (tenant_id, user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- 项目智能体池：从广场选入的已上线智能体 + 角色职责 + IP 形象编码
CREATE TABLE IF NOT EXISTS os_dispatch_project_agent (
    id             VARCHAR(64)  NOT NULL,
    tenant_id      VARCHAR(40)  NOT NULL,
    project_id     VARCHAR(64)  NOT NULL,
    agent_id       VARCHAR(64)  NOT NULL,
    role_name      VARCHAR(80)  NOT NULL,
    responsibility VARCHAR(500),
    status         VARCHAR(20)  NOT NULL DEFAULT 'active',
    avatar_series  VARCHAR(40)  NOT NULL DEFAULT 'polar',
    avatar_shape   VARCHAR(40)  NOT NULL DEFAULT 'penguin',
    avatar_palette VARCHAR(40),
    avatar_seed    INT          NOT NULL DEFAULT 0,
    avatar_hash    VARCHAR(64),
    created_at     DATETIME(6)  NOT NULL,
    updated_at     DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_dispatch_project_agent (tenant_id, project_id, agent_id),
    KEY idx_dispatch_pa_project (tenant_id, project_id),
    KEY idx_dispatch_pa_status (tenant_id, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- 调度任务：mode=ROLE（角色分工 + 依赖）或 DAG（工作流节点级调度）
CREATE TABLE IF NOT EXISTS os_dispatch_task (
    id             VARCHAR(64)  NOT NULL,
    tenant_id      VARCHAR(40)  NOT NULL,
    project_id     VARCHAR(64)  NOT NULL,
    parent_id      VARCHAR(64),
    title          VARCHAR(200) NOT NULL,
    payload_json   TEXT,
    mode           VARCHAR(10)  NOT NULL DEFAULT 'ROLE',
    assignee_type  VARCHAR(10)  NOT NULL DEFAULT 'AGENT',
    assignee_id    VARCHAR(64),
    role_code      VARCHAR(80),
    depends_on_json TEXT,
    status         VARCHAR(20)  NOT NULL DEFAULT 'backlog',
    workflow_id    VARCHAR(64),
    execution_id   VARCHAR(64),
    node_id        VARCHAR(64),
    accept_json    TEXT,
    created_by     VARCHAR(40)  NOT NULL,
    created_at     DATETIME(6)  NOT NULL,
    updated_at     DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_dispatch_task_project (tenant_id, project_id),
    KEY idx_dispatch_task_status (tenant_id, status),
    KEY idx_dispatch_task_execution (tenant_id, execution_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- 任务事件流：只追加不改，沟通 / 委派 / 流转 / 执行结果统一留痕
CREATE TABLE IF NOT EXISTS os_dispatch_task_event (
    id            VARCHAR(64)  NOT NULL,
    tenant_id     VARCHAR(40)  NOT NULL,
    project_id    VARCHAR(64)  NOT NULL,
    task_id       VARCHAR(64)  NOT NULL,
    type          VARCHAR(20)  NOT NULL,
    actor_type    VARCHAR(10)  NOT NULL,
    actor_id      VARCHAR(64),
    content       TEXT,
    evidence_json TEXT,
    visibility    VARCHAR(20)  NOT NULL DEFAULT 'GROUP',
    created_at    DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_dispatch_event_task (tenant_id, task_id, created_at),
    KEY idx_dispatch_event_project (tenant_id, project_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- 工作流节点绑定：DAG 模式下把节点映射到项目智能体
CREATE TABLE IF NOT EXISTS os_dispatch_node_binding (
    id             VARCHAR(64)  NOT NULL,
    tenant_id      VARCHAR(40)  NOT NULL,
    project_id     VARCHAR(64)  NOT NULL,
    task_id        VARCHAR(64),
    workflow_id    VARCHAR(64)  NOT NULL,
    node_id        VARCHAR(64)  NOT NULL,
    agent_id       VARCHAR(64)  NOT NULL,
    role_code      VARCHAR(80),
    input_map_json TEXT,
    output_map_json TEXT,
    order_no       INT          NOT NULL DEFAULT 0,
    created_at     DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_dispatch_binding_project (tenant_id, project_id, workflow_id),
    KEY idx_dispatch_binding_task (tenant_id, task_id),
    KEY idx_dispatch_binding_node (tenant_id, workflow_id, node_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- =============================================================================
-- T-M14-01：多智能体自主委派（借鉴 DS-Bot 群聊协议）
-- -----------------------------------------------------------------------------
-- 设计说明：
--   1. os_dispatch_run 描述「一次多智能体运行」，一个任务可多次运行（重跑 / 恢复）；
--      mode=GROUP（群内自由分工）或 SUPERVISOR（主控 Agent 动态派活）；
--   2. os_dispatch_delegation 是一次 run 内的委派边台账，只追加不修改；
--      batch_no 用于批次栅栏：同一批次全部完成后才唤醒上游汇总；
--   3. tokens 必须 NOT NULL DEFAULT 0，避免 SUM 聚合返回 NULL（v2.17.3 的教训）；
--   4. 不建物理外键，agent_id 有效性在服务层按项目智能体池校验；
--   5. 事件仍写 os_dispatch_task_event，不引入第二套沟通表。
-- =============================================================================

-- 多智能体运行：一个任务可多次运行，支持取消 / 恢复
CREATE TABLE IF NOT EXISTS os_dispatch_run (
    id            VARCHAR(64)  NOT NULL,
    tenant_id     VARCHAR(40)  NOT NULL,
    project_id    VARCHAR(64)  NOT NULL,
    task_id       VARCHAR(64)  NOT NULL,
    mode          VARCHAR(16)  NOT NULL DEFAULT 'GROUP',
    root_agent_id VARCHAR(64),
    status        VARCHAR(16)  NOT NULL DEFAULT 'RUNNING',
    batch_seq     INT          NOT NULL DEFAULT 0,
    stall_count   INT          NOT NULL DEFAULT 0,
    digest        VARCHAR(64),
    max_depth     INT          NOT NULL DEFAULT 3,
    max_agents    INT          NOT NULL DEFAULT 8,
    summary       TEXT,
    created_by    VARCHAR(40),
    created_at    DATETIME(6)  NOT NULL,
    updated_at    DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_dispatch_run_task (tenant_id, task_id, created_at),
    KEY idx_dispatch_run_status (tenant_id, status),
    KEY idx_dispatch_run_project (tenant_id, project_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- 委派台账：run 内每一次 agent → agent 的派活
CREATE TABLE IF NOT EXISTS os_dispatch_delegation (
    id            VARCHAR(64)  NOT NULL,
    tenant_id     VARCHAR(40)  NOT NULL,
    run_id        VARCHAR(64)  NOT NULL,
    task_id       VARCHAR(64)  NOT NULL,
    batch_no      INT          NOT NULL DEFAULT 0,
    depth         INT          NOT NULL DEFAULT 0,
    from_agent_id VARCHAR(64)  NOT NULL,
    to_agent_id   VARCHAR(64)  NOT NULL,
    payload_json  TEXT,
    status        VARCHAR(16)  NOT NULL DEFAULT 'PENDING',
    result_text   TEXT,
    tokens        INT          NOT NULL DEFAULT 0,
    error_message VARCHAR(500),
    created_at    DATETIME(6)  NOT NULL,
    finished_at   DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_dispatch_delegation_run (tenant_id, run_id, batch_no),
    KEY idx_dispatch_delegation_status (tenant_id, run_id, status),
    KEY idx_dispatch_delegation_to (tenant_id, to_agent_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

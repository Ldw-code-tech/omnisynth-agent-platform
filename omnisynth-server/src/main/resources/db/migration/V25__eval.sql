-- ==== 评测运营体系 · 用例与结果（M9 / T-M9-01） ====
-- 为什么新建而非复用：
--   1) 评测用例是「对智能体行为的期望断言」：输入 + 期望输出 + 评分标准 + 权重。
--      它既不是 MCP Builder 的评估集（os 里那份是生成物，随项目重新生成会整体变化），
--      也不是调优回流样本（os_tuning_sample 存的是真实发生过的输入输出，没有期望与评分规则）。
--      因此用例独立成表，并保留 source_type/source_id 反向定位到 MCP 项目，做到「导入不另造入口」。
--   2) 评测结果是「某次评测运行中某条用例的判定明细」，需要与智能体版本对账
--      （agent_id + agent_version + case_id），一个版本可反复回归，历史不可覆盖。
--      写进用例表会让「用例定义」与「运行记录」纠缠，无法做版本对比与门禁复盘。
--
-- 数据一体：结果表只存 agentId/agentVersion 与运行快照摘要（评委模型、耗时、成本），
-- 不复制智能体配置；智能体提示词/模型始终以 os_agent 为准。
--
-- 兼容性：全部使用 MySQL8 与 H2(MySQL 模式) 通用语法，不使用 JSON 列与方言函数；
--         长文本统一 TEXT，时间统一 DATETIME。

-- 评测用例：一条记录 = 一个可重复执行的断言
CREATE TABLE IF NOT EXISTS os_eval_case (
    id VARCHAR(64) NOT NULL,
    suite_id VARCHAR(64),
    name VARCHAR(200) NOT NULL,
    agent_id VARCHAR(64),
    category VARCHAR(40),
    input_text TEXT,
    expect_text TEXT,
    scoring VARCHAR(16) NOT NULL DEFAULT '包含',
    weight INT NOT NULL DEFAULT 1,
    difficulty VARCHAR(16),
    source_type VARCHAR(24) NOT NULL DEFAULT 'manual',
    source_id VARCHAR(64),
    status VARCHAR(16) NOT NULL DEFAULT '启用',
    dedup_key VARCHAR(64) NOT NULL,
    owner VARCHAR(40),
    tenant_id VARCHAR(40) NOT NULL DEFAULT 't-1',
    created_at DATETIME NULL,
    updated_at DATETIME NULL,
    PRIMARY KEY (id)
);
CREATE INDEX idx_eval_case_agent ON os_eval_case (agent_id);
CREATE INDEX idx_eval_case_status ON os_eval_case (status);
CREATE INDEX idx_eval_case_suite ON os_eval_case (suite_id);
-- 同一来源同一题面只导入一次：导入动作可重复执行（幂等）
CREATE UNIQUE INDEX uk_eval_case_dedup ON os_eval_case (dedup_key);

-- 评测结果：一条记录 = 某次运行中某条用例的判定明细
CREATE TABLE IF NOT EXISTS os_eval_result (
    id VARCHAR(64) NOT NULL,
    run_id VARCHAR(64) NOT NULL,
    case_id VARCHAR(64) NOT NULL,
    case_name VARCHAR(200),
    agent_id VARCHAR(64),
    agent_version VARCHAR(32),
    passed INT NOT NULL DEFAULT 0,
    score INT NOT NULL DEFAULT 0,
    actual_text TEXT,
    reason VARCHAR(500),
    scorer VARCHAR(16),
    judge_model VARCHAR(80),
    degraded INT NOT NULL DEFAULT 0,
    latency_ms INT NOT NULL DEFAULT 0,
    tokens INT NOT NULL DEFAULT 0,
    cost DECIMAL(12, 6) NOT NULL DEFAULT 0,
    fail_reason VARCHAR(500),
    run_type VARCHAR(16) NOT NULL DEFAULT '回归',
    owner VARCHAR(40),
    tenant_id VARCHAR(40) NOT NULL DEFAULT 't-1',
    created_at DATETIME NULL,
    updated_at DATETIME NULL,
    PRIMARY KEY (id)
);
-- 按运行、智能体、版本三种口径检索：看板与门禁都依赖这三个索引
CREATE INDEX idx_eval_result_run ON os_eval_result (run_id);
CREATE INDEX idx_eval_result_agent ON os_eval_result (agent_id, agent_version);
CREATE INDEX idx_eval_result_created ON os_eval_result (created_at);

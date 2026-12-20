-- ==== 模型调优闭环 · 数据回流（M13 / T-M13-01） ====
-- 为什么新建而非复用：
--   1) 回流样本是「对话/任务执行结果的快照」，一条样本 = 一段输入 + 期望输出 +
--      来源定位（session/message/execution）。它既不是会话消息（os_chat_message 只属于
--      某个会话，且随会话删除而失联），也不是评价（os_chat_feedback 只有 1-5 分），
--      写进任何一方都会让「训练语料」与「用户内容」纠缠在一起；
--   2) 标注任务是「人对样本的判断」，一个样本可被多次分配与驳回，必须独立成表才能
--      保留每次质检结果；样本表只存当前状态与被采纳的最终答案；
--   3) 微调任务是「一次训练请求的运行记录」，与样本是 N:N，靠 sample_scope 快照
--      圈定范围，避免任务重跑时语料漂移。
--
-- 为什么不复用 os_chat_feedback：评价语义只有满意度（rating/tags/comment），
-- 没有「点赞 / 采纳 / 纠错」三种回流信号的区分，也没有纠错后的正确输出字段。
-- 因此样本表通过 source_feedback_id 反向引用评价，评价本身不做结构变更（数据一体）。
--
-- 兼容性：全部使用 MySQL8 与 H2(MySQL 模式) 通用语法，不使用 JSON 列与方言函数；
--         长文本统一 TEXT，时间统一 DATETIME。

-- 回流样本：一条记录 = 一次可训练的用户反馈事件
CREATE TABLE IF NOT EXISTS os_tuning_sample (
    id VARCHAR(64) NOT NULL,
    source_type VARCHAR(16) NOT NULL,
    source_id VARCHAR(64),
    source_feedback_id VARCHAR(64),
    session_id VARCHAR(64),
    agent_id VARCHAR(64),
    feedback_type VARCHAR(16) NOT NULL,
    input_text TEXT,
    output_text TEXT,
    expect_text TEXT,
    quality_score INT NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL DEFAULT '待标注',
    dedup_key VARCHAR(64) NOT NULL,
    scene VARCHAR(40),
    owner VARCHAR(40),
    tenant_id VARCHAR(40) NOT NULL DEFAULT 't-1',
    created_at DATETIME NULL,
    updated_at DATETIME NULL,
    PRIMARY KEY (id)
);
CREATE INDEX idx_tuning_sample_status ON os_tuning_sample (status);
CREATE INDEX idx_tuning_sample_agent ON os_tuning_sample (agent_id);
CREATE INDEX idx_tuning_sample_type ON os_tuning_sample (feedback_type);
-- 同一来源同一信号只回流一次，重复回流在入库前即被唯一键拦下
CREATE UNIQUE INDEX uk_tuning_sample_dedup ON os_tuning_sample (dedup_key);

-- 标注任务：分配给人，提交后进入质检，驳回回到「标注中」可重标
CREATE TABLE IF NOT EXISTS os_tuning_annotation (
    id VARCHAR(64) NOT NULL,
    sample_id VARCHAR(64) NOT NULL,
    assignee VARCHAR(40),
    assigned_by VARCHAR(40),
    result_text TEXT,
    judge VARCHAR(16),
    status VARCHAR(16) NOT NULL DEFAULT '待分配',
    reviewer VARCHAR(40),
    review_comment VARCHAR(500),
    reject_count INT NOT NULL DEFAULT 0,
    deadline DATETIME NULL,
    owner VARCHAR(40),
    tenant_id VARCHAR(40) NOT NULL DEFAULT 't-1',
    created_at DATETIME NULL,
    updated_at DATETIME NULL,
    PRIMARY KEY (id)
);
CREATE INDEX idx_tuning_annotation_sample ON os_tuning_annotation (sample_id);
CREATE INDEX idx_tuning_annotation_assignee ON os_tuning_annotation (assignee);
CREATE INDEX idx_tuning_annotation_status ON os_tuning_annotation (status);

-- 微调任务：SFT 训练请求，平台未配置时降级为提示词优化建议（不写伪训练结果）
CREATE TABLE IF NOT EXISTS os_tuning_finetune_job (
    id VARCHAR(64) NOT NULL,
    name VARCHAR(120) NOT NULL,
    base_model VARCHAR(80),
    sample_scope VARCHAR(40),
    sample_count INT NOT NULL DEFAULT 0,
    provider VARCHAR(40),
    provider_job_id VARCHAR(120),
    stage VARCHAR(16) NOT NULL DEFAULT '草稿',
    training_params TEXT,
    metrics TEXT,
    suggestion TEXT,
    chart_json TEXT,
    failure_reason VARCHAR(500),
    owner VARCHAR(40),
    tenant_id VARCHAR(40) NOT NULL DEFAULT 't-1',
    created_at DATETIME NULL,
    updated_at DATETIME NULL,
    PRIMARY KEY (id)
);
CREATE INDEX idx_tuning_job_stage ON os_tuning_finetune_job (stage);
CREATE INDEX idx_tuning_job_owner ON os_tuning_finetune_job (owner);

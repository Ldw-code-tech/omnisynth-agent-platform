-- =============================================================================
-- T-M7-03：定时调度中心
-- -----------------------------------------------------------------------------
-- 设计说明：
--   1. 严格遵守二期「数据一体」约束：不新建并行任务表，而是在既有 os_dispatch_task
--      上追加调度字段，手动任务与定时任务共用同一张表、同一套状态机；
--   2. 存量任务 schedule_type 为 NULL，语义即「手动任务」，无需数据迁移；
--   3. 定时触发后的执行记录仍写 os_dispatch_task_event 与 omni_execution，
--      不引入第二套执行表；
--   4. 索引内联在 CREATE TABLE / ADD COLUMN 之后统一创建，兼容 MySQL 8 与 H2。
-- =============================================================================

-- 调度类型：CRON / INTERVAL / ONCE，NULL 表示手动任务（存量数据即为手动）
ALTER TABLE os_dispatch_task ADD COLUMN schedule_type VARCHAR(16);

-- Cron 表达式（schedule_type=CRON 时使用），如 0 0 9 * * ?
ALTER TABLE os_dispatch_task ADD COLUMN cron_expression VARCHAR(120);

-- 固定间隔：单位秒（schedule_type=INTERVAL 时使用）
ALTER TABLE os_dispatch_task ADD COLUMN interval_seconds BIGINT;

-- 一次性执行时间（schedule_type=ONCE 时使用）
ALTER TABLE os_dispatch_task ADD COLUMN run_at DATETIME(6);

-- 调度开关：仅显式 true 时注册到 Quartz，NULL/false 视为未启用
ALTER TABLE os_dispatch_task ADD COLUMN schedule_enabled BOOLEAN DEFAULT FALSE;

-- 下次执行时间（由 Quartz 回写，供列表页展示）
ALTER TABLE os_dispatch_task ADD COLUMN next_fire_at DATETIME(6);

-- 最近一次触发时间
ALTER TABLE os_dispatch_task ADD COLUMN last_fire_at DATETIME(6);

-- 连续失败次数，用于指数退避与超上限停机
ALTER TABLE os_dispatch_task ADD COLUMN retry_count INT NOT NULL DEFAULT 0;

-- 绑定的运行时目标：WORKFLOW / SKILL / AGENT（复用既有 workflowId / skillId / assigneeId）
ALTER TABLE os_dispatch_task ADD COLUMN target_type VARCHAR(16) DEFAULT 'AGENT';

-- 绑定的技能 ID（target_type=SKILL 时使用，指向 os_component）
ALTER TABLE os_dispatch_task ADD COLUMN skill_id VARCHAR(64);

-- 目标工作空间 ID：调度产物与手动执行落在同一工作空间
ALTER TABLE os_dispatch_task ADD COLUMN workspace_id VARCHAR(64);

-- 时区，默认跟随平台（Asia/Shanghai）
ALTER TABLE os_dispatch_task ADD COLUMN schedule_zone VARCHAR(64) DEFAULT 'Asia/Shanghai';

CREATE INDEX idx_dispatch_task_schedule ON os_dispatch_task (tenant_id, schedule_enabled, schedule_type);

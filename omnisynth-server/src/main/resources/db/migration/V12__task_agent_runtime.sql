-- =====================================================================
-- V12__task_agent_runtime.sql
-- 用途：二期批次二 · M2 通用任务智能体运行时（T-M2-01）
--
-- 一、刚性约束（任务清单 T-M2-01 验收口径）：
--     「沿用 ExecutionEntity / ExecutionNodeEntity，禁止新执行表」。
--     因此本脚本不新建任何执行表，只对一期既有的两张执行表做「扩展列 ALTER」，
--     让同一套执行数据同时承载「工作流执行」与「自主任务执行」两种形态。
--
-- 二、扩展设计（exec_mode 区分两种执行形态）：
--     os_execution.exec_mode = WORKFLOW（默认，一期工作流执行）
--                            / TASK（二期自主任务：Planner 拆解 → 逐步执行）
--     任务形态下额外需要的字段（计划、预算、分支、断点等）全部以扩展列承载：
--       plan_json          —— Planner 产出的结构化步骤计划（含依赖关系）
--       plan_status        —— 计划状态机：DRAFT 草稿 / CONFIRMED 已确认 / EXECUTING 执行中
--       goal               —— 任务目标（用户自然语言输入）
--       budget_json        —— 控制闸配置：最大步数 / Token 预算 / 超时时长
--       used_tokens        —— 已消耗 Token（累计，每次模型调用后回写）
--       parent_execution_id—— 派生分支的父任务（T-M2-12 lineage 追溯）
--       branch_from_seq    —— 从父任务第几步派生（断点 / 分支重跑定位）
--       resume_seq         —— 断点续跑起始序号（T-M2-13）
--       workspace_id       —— 任务专属工作空间（产物归档落点，T-M2-10）
--       stop_reason        —— 触顶/中断结论（T-M2-07 要求「触顶有明确结论，不静默中断」）
--     节点侧扩展（os_execution_node）：
--       step_type          —— 步骤类型：model / tool / knowledge / hitl / deliver
--       step_input_json    —— 该步输入（供前端步骤流展示）
--       step_depends_on    —— 依赖的上游节点 ID（逗号分隔，Planner 计划依赖）
--       phase              —— 所属阶段名（同阶段步骤可整体重跑，T-M2-11）
--       degrade_json       —— 降级方案执行记录（T-M2-09 重试→降级→人工）
--       artifacts_json     —— 该步产物清单（工作空间路径，T-M2-10）
--
-- 三、兼容性：
--     MySQL 8 与 H2(MySQL 模式) 均支持 ADD COLUMN IF NOT EXISTS；
--     每句只加一列，便于失败重跑；不建物理外键，跨表校验在服务层完成。
-- =====================================================================

-- ---------------------------------------------------------------------
-- os_execution 扩展：执行形态 + 任务运行时字段
-- ---------------------------------------------------------------------
ALTER TABLE os_execution ADD COLUMN IF NOT EXISTS exec_mode VARCHAR(12) NOT NULL DEFAULT 'WORKFLOW';
ALTER TABLE os_execution ADD COLUMN IF NOT EXISTS goal TEXT;
ALTER TABLE os_execution ADD COLUMN IF NOT EXISTS plan_json TEXT;
ALTER TABLE os_execution ADD COLUMN IF NOT EXISTS plan_status VARCHAR(16) NOT NULL DEFAULT 'DRAFT';
ALTER TABLE os_execution ADD COLUMN IF NOT EXISTS budget_json TEXT;
ALTER TABLE os_execution ADD COLUMN IF NOT EXISTS used_tokens BIGINT NOT NULL DEFAULT 0;
ALTER TABLE os_execution ADD COLUMN IF NOT EXISTS parent_execution_id VARCHAR(64);
ALTER TABLE os_execution ADD COLUMN IF NOT EXISTS branch_from_seq INT NOT NULL DEFAULT 0;
ALTER TABLE os_execution ADD COLUMN IF NOT EXISTS resume_seq INT NOT NULL DEFAULT 0;
ALTER TABLE os_execution ADD COLUMN IF NOT EXISTS workspace_id VARCHAR(64);
ALTER TABLE os_execution ADD COLUMN IF NOT EXISTS stop_reason VARCHAR(300);

-- 任务列表查询索引：按执行形态 + 发起人 + 开始时间倒序（我的任务页主查询）
CREATE INDEX IF NOT EXISTS idx_execution_mode_tenant ON os_execution (exec_mode, tenant_id);
CREATE INDEX IF NOT EXISTS idx_execution_parent ON os_execution (parent_execution_id);

-- ---------------------------------------------------------------------
-- os_execution_node 扩展：每个 step = 一个执行节点（任务清单验收口径）
-- ---------------------------------------------------------------------
ALTER TABLE os_execution_node ADD COLUMN IF NOT EXISTS step_type VARCHAR(20);
ALTER TABLE os_execution_node ADD COLUMN IF NOT EXISTS step_input_json TEXT;
ALTER TABLE os_execution_node ADD COLUMN IF NOT EXISTS step_depends_on VARCHAR(500);
ALTER TABLE os_execution_node ADD COLUMN IF NOT EXISTS phase VARCHAR(120);
ALTER TABLE os_execution_node ADD COLUMN IF NOT EXISTS degrade_json TEXT;
ALTER TABLE os_execution_node ADD COLUMN IF NOT EXISTS artifacts_json TEXT;

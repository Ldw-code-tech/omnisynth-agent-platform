-- =====================================================================
-- V20__execution_trace_meta.sql
-- 用途：二期批次五 · M10 全链路可观测与成本归因（T-M10-01、T-M10-04）
--
-- 一、刚性约束（任务清单 T-M10-01 验收口径）：
--     「ExecutionNodeEntity 加 traceMeta，存量节点平滑兼容（数据一体验收）」。
--     因此本脚本不新建 trace 表，只在既有 os_execution_node 上扩展列：
--     同一行节点数据既承载执行状态，也承载该步骤的调用明细。
--
-- 二、存量兼容：
--     所有新增列均为 NULL 允许，存量节点读出来只是 traceMeta 为空，
--     前端按「无 trace 数据」降级展示，不做任何回填与数据搬迁。
--
-- 三、成本归因（T-M10-04）：
--     节点级 token 落到本表用于 trace 视图展示；
--     跨节点汇总的用量按租户/用户/智能体/任务维度写入 os_dev_usage，
--     两者是「明细」与「汇总」的关系，汇总口径唯一，不重复计量。
--     本脚本给 os_dev_usage 补归因维度列，指标列沿用既有 calls / tokens。
--
-- 四、兼容 MySQL8 与 H2 MySQL 模式（同 V8/V12 约束）：
--     逐列单条 ALTER，JSON 类字段一律 TEXT，不使用方言专有类型。
-- =====================================================================

-- ---------- 一、执行节点 trace 明细 ----------

-- 调用类型：model 模型 / tool 工具 / skill 技能 / knowledge 知识 / deliver 交付
ALTER TABLE os_execution_node ADD COLUMN trace_type VARCHAR(20) NULL;

-- 本次调用命中的模型名或工具名/技能别名，便于按目标聚合耗时
ALTER TABLE os_execution_node ADD COLUMN trace_target VARCHAR(120) NULL;

-- 输入 tokens（模型调用）
ALTER TABLE os_execution_node ADD COLUMN prompt_tokens BIGINT NULL;

-- 输出 tokens（模型调用）
ALTER TABLE os_execution_node ADD COLUMN completion_tokens BIGINT NULL;

-- 该节点归因到的租户 / 用户 / 智能体，供成本汇总时按维度聚合
ALTER TABLE os_execution_node ADD COLUMN trace_tenant_id VARCHAR(40) NULL;
ALTER TABLE os_execution_node ADD COLUMN trace_user_id VARCHAR(64) NULL;
ALTER TABLE os_execution_node ADD COLUMN trace_agent_id VARCHAR(64) NULL;

-- trace 汇总 JSON：入参出参摘要、失败原因、调用链 traceId 等
-- 结构化字段单独建列，其余非结构化内容统一放这里，避免列数失控
ALTER TABLE os_execution_node ADD COLUMN trace_meta_json TEXT NULL;

CREATE INDEX idx_exec_node_trace_type ON os_execution_node (trace_type);
CREATE INDEX idx_exec_node_trace_tenant ON os_execution_node (trace_tenant_id);

-- ---------- 二、用量归因维度扩展 ----------

-- 归因维度：tenant 租户 / user 用户 / agent 智能体 / task 任务 / app 应用
ALTER TABLE os_dev_usage ADD COLUMN dimension VARCHAR(16) NULL;

-- 归因对象 ID：与 dimension 配合定位（如 dimension=task 时为任务 ID）
ALTER TABLE os_dev_usage ADD COLUMN dimension_id VARCHAR(64) NULL;

-- 归因发生的业务主体（智能体 ID / 用户 ID），便于反查
ALTER TABLE os_dev_usage ADD COLUMN agent_id VARCHAR(64) NULL;
ALTER TABLE os_dev_usage ADD COLUMN user_id VARCHAR(64) NULL;

CREATE INDEX idx_dev_usage_dimension ON os_dev_usage (dimension, dimension_id);

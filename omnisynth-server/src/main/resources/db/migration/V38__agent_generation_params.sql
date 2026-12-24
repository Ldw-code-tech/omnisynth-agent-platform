-- =============================================================================
-- 智能体级生成参数
-- -----------------------------------------------------------------------------
-- 背景：
--   工作台的 Temperature / Top P / 最大 Token / 频率惩罚此前只在前端界面上，
--   刷新即丢，也无法跟着版本走。要让它成为智能体的真实配置，必须落库。
-- 处理：
--   在智能体上记录这四个参数，全部可空：为空表示走平台默认值，
--   存量数据与不传这些字段的调用方都不受影响。
-- =============================================================================

ALTER TABLE os_agent ADD COLUMN temperature DOUBLE;

ALTER TABLE os_agent ADD COLUMN top_p DOUBLE;

ALTER TABLE os_agent ADD COLUMN max_tokens INT;

ALTER TABLE os_agent ADD COLUMN frequency_penalty DOUBLE;

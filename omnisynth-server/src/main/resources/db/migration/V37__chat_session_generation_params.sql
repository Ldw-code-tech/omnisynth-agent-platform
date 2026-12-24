-- =============================================================================
-- 会话级生成参数
-- -----------------------------------------------------------------------------
-- 背景：
--   工作台「生成参数」（Temperature / Top P / 最大 Token / 频率惩罚）此前只在前端
--   界面上存在，从未下发给模型，调参对试运行结果毫无影响。
-- 处理：
--   在会话上记录这四个参数，建会话时写入，之后每条消息都按这份参数调用模型。
--   全部可空：为空表示走平台默认值，存量会话与旧调用方不受影响。
-- =============================================================================

ALTER TABLE os_chat_session ADD COLUMN temperature DOUBLE;

ALTER TABLE os_chat_session ADD COLUMN top_p DOUBLE;

ALTER TABLE os_chat_session ADD COLUMN max_tokens INT;

ALTER TABLE os_chat_session ADD COLUMN frequency_penalty DOUBLE;

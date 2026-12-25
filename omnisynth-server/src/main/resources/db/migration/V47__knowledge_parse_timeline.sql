-- ============================================================
-- 文档解析时间线（T-KB-15）
--
--   os_knowledge_doc.stage_log_json  各阶段起止时间与耗时（受理 / 解析 / 切分 / 向量化 / 完成）
--   os_knowledge_doc.last_stage_at   最近一次阶段更新时间，用于判定「疑似卡住」（处理中超过 20 分钟无进展）
--
-- 历史文档两列均为空，前端按「无阶段明细」展示，不影响既有解析链路。
-- ============================================================

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_doc' AND COLUMN_NAME = 'stage_log_json') = 0, 'ALTER TABLE `os_knowledge_doc` ADD COLUMN `stage_log_json` LONGTEXT NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_doc' AND COLUMN_NAME = 'last_stage_at') = 0, 'ALTER TABLE `os_knowledge_doc` ADD COLUMN `last_stage_at` DATETIME(6) NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

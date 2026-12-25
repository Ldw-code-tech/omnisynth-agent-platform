-- ============================================================
-- 知识库任务取消（T-KB-16）
--
--   os_knowledge_task.cancel_requested  取消标记：处理中任务置 1，Worker 在阶段检查点退出
--   os_knowledge_task.cancelled_at      取消时间
--
-- 任务状态新增取值「已取消」：待执行任务直接置已取消，处理中任务由 Worker 在检查点收敛为已取消。
-- 列宽（VARCHAR(16)）足以容纳「已取消」，无需改列类型。
-- ============================================================

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_task' AND COLUMN_NAME = 'cancel_requested') = 0, 'ALTER TABLE `os_knowledge_task` ADD COLUMN `cancel_requested` TINYINT(1) NOT NULL DEFAULT 0', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_task' AND COLUMN_NAME = 'cancelled_at') = 0, 'ALTER TABLE `os_knowledge_task` ADD COLUMN `cancelled_at` DATETIME(6) NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

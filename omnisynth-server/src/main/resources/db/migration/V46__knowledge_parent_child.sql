-- ============================================================
-- 知识库父子块与 pgvector 后端（T-KB-14）
--
--   父子块（small-to-big）：入库时额外生成 parent 切片（不向量化），
--   子块记录 parent_id；检索命中子块时返回父块完整上下文。
--   pgvector 后端无需改表：向量存于 PostgreSQL（pgvector 扩展），
--   MySQL 仍为切片事实源，切换后端不影响主数据。
-- ============================================================

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_chunk' AND COLUMN_NAME = 'parent_id') = 0, 'ALTER TABLE `os_knowledge_chunk` ADD COLUMN `parent_id` VARCHAR(64) NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_base' AND COLUMN_NAME = 'parent_child') = 0, 'ALTER TABLE `os_knowledge_base` ADD COLUMN `parent_child` TINYINT(1) NOT NULL DEFAULT 0', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_chunk' AND INDEX_NAME = 'idx_kb_chunk_parent') = 0, 'ALTER TABLE `os_knowledge_chunk` ADD INDEX `idx_kb_chunk_parent` (`parent_id`)', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

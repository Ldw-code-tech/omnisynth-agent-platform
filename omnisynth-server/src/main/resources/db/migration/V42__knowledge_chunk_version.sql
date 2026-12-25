-- ============================================================
-- 知识切片编辑与版本快照（T-KB-07）
--
-- 对标 WeKnora：分块可编辑、每次编辑生成新版本、支持回滚、
-- 并发编辑冲突提示（expectedVersion 乐观锁）、索引更新失败保留编辑内容。
--
--   os_knowledge_chunk.version_no        切片当前版本号（初始 1），同时作为乐观锁依据
--   os_knowledge_chunk_version           每次编辑/回滚后的内容快照（只增不改，回滚生成新版本）
-- ============================================================

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_chunk' AND COLUMN_NAME = 'version_no') = 0, 'ALTER TABLE `os_knowledge_chunk` ADD COLUMN `version_no` INT NOT NULL DEFAULT 1', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

CREATE TABLE IF NOT EXISTS `os_knowledge_chunk_version` (
  `id` VARCHAR(64) NOT NULL COMMENT '版本快照主键',
  `chunk_id` VARCHAR(64) NOT NULL COMMENT '所属切片 ID',
  `version_no` INT NOT NULL COMMENT '版本号：与切片 version_no 对应，只增不改',
  `content` LONGTEXT NOT NULL COMMENT '该版本的切片正文',
  `editor` VARCHAR(100) NULL COMMENT '编辑人；为空表示初始版本（系统切分产出）',
  `created_at` DATETIME(6) NULL COMMENT '该版本生成时间',
  PRIMARY KEY (`id`),
  KEY `idx_kb_chunk_version_chunk` (`chunk_id`, `version_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='知识切片版本快照（T-KB-07）';

-- ============================================================
-- 知识库 M17 扩展字段补齐（T-KB-01 / T-KB-02）
--
-- 背景：V1__baseline.sql 中 os_knowledge_* 三张表仍是一期结构，
-- M17 在实体上新增的列从未写过迁移脚本。生产环境配置为
-- ddl-auto: none + Flyway 管理表结构，缺列会直接查询失败。
-- 生产库核查结果：base / doc 两表已有 M17 列（历史手工补齐），
-- 但 os_knowledge_chunk 仍是 8 列，全部检索增强字段都缺失。
--
-- 同时把 KnowledgeChunkEntity 上原本标注 @Transient 的检索增强
-- 字段落库（T-KB-02）：这些字段此前只活在内存里，进程重启后
-- 页码、标题路径、字符偏移、BM25 词频、向量同步状态全部丢失。
--
-- 幂等性：MySQL 8.0 不支持 ADD COLUMN IF NOT EXISTS，Flyway 也不
-- 支持 DELIMITER 语法，因此这里用「SET @ddl = IF(列不存在, DDL, DO 0)
-- + PREPARE/EXECUTE」的写法，逐条判断后再执行，脚本可重复运行。
-- ============================================================

-- ---------------------------- os_knowledge_base ----------------------------
-- 切分策略与窗口（T-M17-09）
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_base' AND COLUMN_NAME = 'chunk_strategy') = 0, 'ALTER TABLE `os_knowledge_base` ADD COLUMN `chunk_strategy` VARCHAR(20) NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_base' AND COLUMN_NAME = 'chunk_size') = 0, 'ALTER TABLE `os_knowledge_base` ADD COLUMN `chunk_size` INT NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_base' AND COLUMN_NAME = 'chunk_overlap') = 0, 'ALTER TABLE `os_knowledge_base` ADD COLUMN `chunk_overlap` INT NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 向量后端与集合（T-M17-11 / T-M17-16）
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_base' AND COLUMN_NAME = 'vector_backend') = 0, 'ALTER TABLE `os_knowledge_base` ADD COLUMN `vector_backend` VARCHAR(20) NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_base' AND COLUMN_NAME = 'vector_collection') = 0, 'ALTER TABLE `os_knowledge_base` ADD COLUMN `vector_collection` VARCHAR(120) NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 密级与授权白名单（T-M17-20）
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_base' AND COLUMN_NAME = 'secret_level') = 0, 'ALTER TABLE `os_knowledge_base` ADD COLUMN `secret_level` VARCHAR(12) NULL DEFAULT ''普通''', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_base' AND COLUMN_NAME = 'allowed_departments') = 0, 'ALTER TABLE `os_knowledge_base` ADD COLUMN `allowed_departments` VARCHAR(500) NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_base' AND COLUMN_NAME = 'allowed_roles') = 0, 'ALTER TABLE `os_knowledge_base` ADD COLUMN `allowed_roles` VARCHAR(200) NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 检索统计（T-M17-24）
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_base' AND COLUMN_NAME = 'last_retrieved_at') = 0, 'ALTER TABLE `os_knowledge_base` ADD COLUMN `last_retrieved_at` DATETIME(6) NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_base' AND COLUMN_NAME = 'retrieve_count') = 0, 'ALTER TABLE `os_knowledge_base` ADD COLUMN `retrieve_count` BIGINT NOT NULL DEFAULT 0', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_base' AND COLUMN_NAME = 'hit_count') = 0, 'ALTER TABLE `os_knowledge_base` ADD COLUMN `hit_count` BIGINT NOT NULL DEFAULT 0', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ---------------------------- os_knowledge_doc ----------------------------
-- 来源追溯（T-M17-01）：决定重试能否回到原始位置取数
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_doc' AND COLUMN_NAME = 'source_type') = 0, 'ALTER TABLE `os_knowledge_doc` ADD COLUMN `source_type` VARCHAR(20) NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_doc' AND COLUMN_NAME = 'source_uri') = 0, 'ALTER TABLE `os_knowledge_doc` ADD COLUMN `source_uri` VARCHAR(500) NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_doc' AND COLUMN_NAME = 'source_code') = 0, 'ALTER TABLE `os_knowledge_doc` ADD COLUMN `source_code` VARCHAR(40) NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 异步解析进度与耗时
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_doc' AND COLUMN_NAME = 'progress') = 0, 'ALTER TABLE `os_knowledge_doc` ADD COLUMN `progress` INT NOT NULL DEFAULT 0', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_doc' AND COLUMN_NAME = 'parse_cost_ms') = 0, 'ALTER TABLE `os_knowledge_doc` ADD COLUMN `parse_cost_ms` BIGINT NOT NULL DEFAULT 0', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 版本与切分配置快照（T-M17-14）
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_doc' AND COLUMN_NAME = 'version_no') = 0, 'ALTER TABLE `os_knowledge_doc` ADD COLUMN `version_no` INT NOT NULL DEFAULT 1', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_doc' AND COLUMN_NAME = 'chunk_strategy') = 0, 'ALTER TABLE `os_knowledge_doc` ADD COLUMN `chunk_strategy` VARCHAR(20) NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_doc' AND COLUMN_NAME = 'chunk_size') = 0, 'ALTER TABLE `os_knowledge_doc` ADD COLUMN `chunk_size` INT NOT NULL DEFAULT 0', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_doc' AND COLUMN_NAME = 'chunk_overlap') = 0, 'ALTER TABLE `os_knowledge_doc` ADD COLUMN `chunk_overlap` INT NOT NULL DEFAULT 0', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_doc' AND COLUMN_NAME = 'embedding_model') = 0, 'ALTER TABLE `os_knowledge_doc` ADD COLUMN `embedding_model` VARCHAR(80) NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 僵尸任务判定依据（T-KB-03 依赖）
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_doc' AND COLUMN_NAME = 'parsed_at') = 0, 'ALTER TABLE `os_knowledge_doc` ADD COLUMN `parsed_at` DATETIME(6) NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 重试支撑（T-KB-04）：原文件留存路径与内容哈希
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_doc' AND COLUMN_NAME = 'source_path') = 0, 'ALTER TABLE `os_knowledge_doc` ADD COLUMN `source_path` VARCHAR(500) NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_doc' AND COLUMN_NAME = 'content_hash') = 0, 'ALTER TABLE `os_knowledge_doc` ADD COLUMN `content_hash` VARCHAR(64) NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 表格块留存（T-KB-05）：解析阶段抽出的表格结构，供异步切分时表格策略使用
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_doc' AND COLUMN_NAME = 'tables_json') = 0, 'ALTER TABLE `os_knowledge_doc` ADD COLUMN `tables_json` TEXT NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ---------------------------- os_knowledge_chunk ----------------------------
-- 生产库该表此前只有 8 列，以下为 T-KB-02 全量补齐
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_chunk' AND COLUMN_NAME = 'vector_id') = 0, 'ALTER TABLE `os_knowledge_chunk` ADD COLUMN `vector_id` VARCHAR(64) NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_chunk' AND COLUMN_NAME = 'vector_collection') = 0, 'ALTER TABLE `os_knowledge_chunk` ADD COLUMN `vector_collection` VARCHAR(120) NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_chunk' AND COLUMN_NAME = 'vector_synced') = 0, 'ALTER TABLE `os_knowledge_chunk` ADD COLUMN `vector_synced` BIT(1) NOT NULL DEFAULT b''0''', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_chunk' AND COLUMN_NAME = 'embedding_dim') = 0, 'ALTER TABLE `os_knowledge_chunk` ADD COLUMN `embedding_dim` INT NOT NULL DEFAULT 0', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_chunk' AND COLUMN_NAME = 'term_count') = 0, 'ALTER TABLE `os_knowledge_chunk` ADD COLUMN `term_count` INT NOT NULL DEFAULT 0', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_chunk' AND COLUMN_NAME = 'term_freq_json') = 0, 'ALTER TABLE `os_knowledge_chunk` ADD COLUMN `term_freq_json` TEXT NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_chunk' AND COLUMN_NAME = 'page_from') = 0, 'ALTER TABLE `os_knowledge_chunk` ADD COLUMN `page_from` INT NOT NULL DEFAULT 0', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_chunk' AND COLUMN_NAME = 'page_to') = 0, 'ALTER TABLE `os_knowledge_chunk` ADD COLUMN `page_to` INT NOT NULL DEFAULT 0', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_chunk' AND COLUMN_NAME = 'heading_path') = 0, 'ALTER TABLE `os_knowledge_chunk` ADD COLUMN `heading_path` VARCHAR(500) NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_chunk' AND COLUMN_NAME = 'char_start') = 0, 'ALTER TABLE `os_knowledge_chunk` ADD COLUMN `char_start` INT NOT NULL DEFAULT 0', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_chunk' AND COLUMN_NAME = 'char_end') = 0, 'ALTER TABLE `os_knowledge_chunk` ADD COLUMN `char_end` INT NOT NULL DEFAULT 0', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_chunk' AND COLUMN_NAME = 'embedding_model') = 0, 'ALTER TABLE `os_knowledge_chunk` ADD COLUMN `embedding_model` VARCHAR(80) NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 切片类型（T-KB-05）：text / table，表格策略据此识别
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_chunk' AND COLUMN_NAME = 'chunk_type') = 0, 'ALTER TABLE `os_knowledge_chunk` ADD COLUMN `chunk_type` VARCHAR(20) NOT NULL DEFAULT ''text''', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ---------------------------- 索引 ----------------------------
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_doc' AND INDEX_NAME = 'idx_kb_doc_status') = 0, 'ALTER TABLE `os_knowledge_doc` ADD INDEX `idx_kb_doc_status` (`kb_id`, `status`)', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_doc' AND INDEX_NAME = 'idx_kb_doc_parsed') = 0, 'ALTER TABLE `os_knowledge_doc` ADD INDEX `idx_kb_doc_parsed` (`status`, `parsed_at`)', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_chunk' AND INDEX_NAME = 'idx_kb_chunk_synced') = 0, 'ALTER TABLE `os_knowledge_chunk` ADD INDEX `idx_kb_chunk_synced` (`vector_synced`)', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_doc' AND INDEX_NAME = 'idx_kb_doc_hash') = 0, 'ALTER TABLE `os_knowledge_doc` ADD INDEX `idx_kb_doc_hash` (`kb_id`, `content_hash`)', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

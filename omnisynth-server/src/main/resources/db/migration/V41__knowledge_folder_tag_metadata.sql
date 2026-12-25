-- ============================================================
-- 知识库治理能力：文件夹树 + 标签 + 自定义元数据（T-KB-06）
--
-- 对标 WeKnora 的知识治理主干：
--   os_knowledge_folder  知识库内文件夹树（path 存「/一级/二级/三级」便于展示与移动）
--   os_knowledge_tag     租户级标签字典（名称 + 颜色）
--   os_knowledge_doc_tag 文档与标签的多对多关联（一篇可打多个标签）
--   os_knowledge_doc 补 folder_id（所属文件夹，NULL 表示根目录）与
--   metadata_json（自定义元数据，最多 20 项，如部门/密级/版本号）
-- ============================================================

CREATE TABLE IF NOT EXISTS `os_knowledge_folder` (
  `id` VARCHAR(64) NOT NULL COMMENT '文件夹主键',
  `kb_id` VARCHAR(64) NOT NULL COMMENT '所属知识库 ID',
  `parent_id` VARCHAR(64) NULL COMMENT '父文件夹 ID，NULL 表示根目录',
  `path` VARCHAR(500) NOT NULL COMMENT '完整路径：/一级/二级/三级',
  `name` VARCHAR(200) NOT NULL COMMENT '文件夹名称',
  `sort_no` INT NOT NULL DEFAULT 0 COMMENT '同级排序号，越小越靠前',
  `created_at` DATETIME(6) NULL COMMENT '创建时间',
  `updated_at` DATETIME(6) NULL COMMENT '最近更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_kb_folder_kb` (`kb_id`),
  KEY `idx_kb_folder_parent` (`parent_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='知识库文件夹树（T-KB-06）';

CREATE TABLE IF NOT EXISTS `os_knowledge_tag` (
  `id` VARCHAR(64) NOT NULL COMMENT '标签主键',
  `tenant_id` VARCHAR(64) NULL COMMENT '所属租户 ID',
  `name` VARCHAR(100) NOT NULL COMMENT '标签名称（租户内唯一）',
  `color` VARCHAR(20) NULL COMMENT '标签颜色（十六进制）',
  `created_at` DATETIME(6) NULL COMMENT '创建时间',
  `updated_at` DATETIME(6) NULL COMMENT '最近更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_kb_tag_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='知识库标签字典（T-KB-06）';

CREATE TABLE IF NOT EXISTS `os_knowledge_doc_tag` (
  `id` VARCHAR(64) NOT NULL COMMENT '关联主键',
  `doc_id` VARCHAR(64) NOT NULL COMMENT '文档 ID',
  `tag_id` VARCHAR(64) NOT NULL COMMENT '标签 ID',
  `created_at` DATETIME(6) NULL COMMENT '打标时间',
  PRIMARY KEY (`id`),
  KEY `idx_kb_doc_tag_doc` (`doc_id`),
  KEY `idx_kb_doc_tag_tag` (`tag_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='知识库文档-标签关联（T-KB-06）';

-- ---------------------------- os_knowledge_doc 补列 ----------------------------
-- 所属文件夹：NULL 表示根目录
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_doc' AND COLUMN_NAME = 'folder_id') = 0, 'ALTER TABLE `os_knowledge_doc` ADD COLUMN `folder_id` VARCHAR(64) NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 自定义元数据：JSON 对象字符串（如 {"部门":"研发部","密级":"内部","版本号":"v1.2"}）
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_doc' AND COLUMN_NAME = 'metadata_json') = 0, 'ALTER TABLE `os_knowledge_doc` ADD COLUMN `metadata_json` TEXT NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 按文件夹筛选文档的索引
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_doc' AND INDEX_NAME = 'idx_kb_doc_folder') = 0, 'ALTER TABLE `os_knowledge_doc` ADD INDEX `idx_kb_doc_folder` (`kb_id`, `folder_id`)', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

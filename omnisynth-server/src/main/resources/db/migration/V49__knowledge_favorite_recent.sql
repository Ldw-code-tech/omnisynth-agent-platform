-- ============================================================
-- 知识库收藏与最近访问（T-KB-18）
--
--   os_knowledge_favorite  (kb_id, user_id) 唯一：当前用户收藏的知识库
--   os_knowledge_recent    (kb_id, user_id) 唯一：当前用户最近访问记录，visited_at 倒序
--
-- 收藏与最近记录按用户隔离，不影响他人；不改变未传参时的默认列表行为。
-- ============================================================

CREATE TABLE IF NOT EXISTS `os_knowledge_favorite` (
  `id` VARCHAR(64) NOT NULL COMMENT '主键',
  `kb_id` VARCHAR(64) NOT NULL COMMENT '知识库 ID',
  `user_id` VARCHAR(100) NOT NULL COMMENT '用户标识（操作人姓名或 ID）',
  `created_at` DATETIME(6) NULL COMMENT '收藏时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_kb_favorite` (`kb_id`, `user_id`),
  KEY `idx_kb_favorite_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='知识库收藏（T-KB-18）';

CREATE TABLE IF NOT EXISTS `os_knowledge_recent` (
  `id` VARCHAR(64) NOT NULL COMMENT '主键',
  `kb_id` VARCHAR(64) NOT NULL COMMENT '知识库 ID',
  `user_id` VARCHAR(100) NOT NULL COMMENT '用户标识（操作人姓名或 ID）',
  `visited_at` DATETIME(6) NULL COMMENT '最近访问时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_kb_recent` (`kb_id`, `user_id`),
  KEY `idx_kb_recent_user` (`user_id`, `visited_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='知识库最近访问（T-KB-18）';

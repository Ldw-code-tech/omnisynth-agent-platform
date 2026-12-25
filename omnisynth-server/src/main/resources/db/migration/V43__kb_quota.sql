-- ============================================================
-- 知识库租户级存储配额与检索限流（T-KB-08）
--
-- 对标 WeKnora：知识库存储配额与用量统计，超限阻断上传；检索按租户日限流。
--   storage_bytes     存储上限（字节），0 表示不限
--   doc_count         文档数量上限，0 表示不限
--   retrieve_per_day  每日检索次数上限，0 表示不限
--   retrieve_date / retrieve_used  当日检索计数（跨天自动清零）
-- ============================================================

CREATE TABLE IF NOT EXISTS `os_kb_quota` (
  `tenant_id` VARCHAR(64) NOT NULL COMMENT '租户 ID（一个租户一条配额）',
  `storage_bytes` BIGINT NOT NULL DEFAULT 0 COMMENT '存储上限（字节），0 表示不限',
  `doc_count` INT NOT NULL DEFAULT 0 COMMENT '文档数量上限，0 表示不限',
  `retrieve_per_day` INT NOT NULL DEFAULT 0 COMMENT '每日检索次数上限，0 表示不限',
  `retrieve_date` DATE NULL COMMENT '检索计数所属日期',
  `retrieve_used` INT NOT NULL DEFAULT 0 COMMENT '当日已用检索次数',
  `created_at` DATETIME(6) NULL COMMENT '创建时间',
  `updated_at` DATETIME(6) NULL COMMENT '最近更新时间',
  PRIMARY KEY (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='知识库租户配额（T-KB-08）';

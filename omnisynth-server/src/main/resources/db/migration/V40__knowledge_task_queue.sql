-- ============================================================
-- 知识库解析任务持久化表（T-KB-09）
--
-- 背景：解析任务此前跑在内存线程池上，服务重启即丢，队列满时
-- CallerRunsPolicy 还会阻塞 HTTP 线程。改为「任务落库 + Redis 唤醒」：
--   os_knowledge_task 为任务唯一事实源（状态、尝试次数、下次执行时间、
--   失败原因、任务载荷），Redis 列表只做提交后的即时唤醒；
--   Redis 不可用或重启丢队列时，由数据库轮询按 next_run_at 兜底续跑。
--
-- 状态机：待执行 → 处理中 → 已完成
--                ↘ 失败（退避重试：1 / 5 / 15 分钟，超过 3 次置失败）
-- ============================================================

CREATE TABLE IF NOT EXISTS `os_knowledge_task` (
  `id` VARCHAR(64) NOT NULL COMMENT '任务主键',
  `doc_id` VARCHAR(64) NOT NULL COMMENT '关联文档 ID',
  `kb_id` VARCHAR(64) NOT NULL COMMENT '所属知识库 ID',
  `type` VARCHAR(20) NOT NULL DEFAULT 'ingest' COMMENT '任务类型：ingest 首次入库 / reindex 重建索引',
  `status` VARCHAR(16) NOT NULL DEFAULT '待执行' COMMENT '任务状态：待执行 / 处理中 / 已完成 / 失败',
  `attempts` INT NOT NULL DEFAULT 0 COMMENT '已尝试次数（真正开始执行时递增）',
  `max_attempts` INT NOT NULL DEFAULT 3 COMMENT '最大尝试次数，达到后置失败',
  `next_run_at` DATETIME(6) NULL COMMENT '下次可执行时间：失败退避或重启恢复后重排',
  `last_error` VARCHAR(500) NULL COMMENT '最近一次失败原因',
  `payload_json` LONGTEXT NULL COMMENT '任务载荷（正文与页码区间 JSON），重启续跑依赖',
  `created_at` DATETIME(6) NULL COMMENT '创建时间',
  `updated_at` DATETIME(6) NULL COMMENT '最近更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_kb_task_due` (`status`, `next_run_at`),
  KEY `idx_kb_task_doc` (`doc_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='知识库解析任务持久化表（T-KB-09）';

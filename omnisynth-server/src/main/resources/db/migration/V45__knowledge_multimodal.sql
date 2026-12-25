-- ============================================================
-- 知识库多模态（T-KB-13）
--
-- 路线：抽图 → 多模态模型生成描述 + OCR → 复用文本向量（text-embedding-v3）。
-- 服务器无 GPU、可用内存有限，不引入图片向量模型。
--
--   os_knowledge_chunk.chunk_type   切片类型（已有）：text / table / image / parent
--   os_knowledge_chunk.media_url    原图相对路径，画廊与检索缩略图读取
--   os_knowledge_chunk.media_type   图片 MIME 类型
--   os_knowledge_chunk.image_desc   图片描述（视觉模型生成，失败时为文件名降级描述）
--   os_knowledge_chunk.ocr_text     图片 OCR 文本
--   os_knowledge_doc.images_json    解析阶段抽出的图片清单（JSON 数组）
-- ============================================================

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_chunk' AND COLUMN_NAME = 'media_url') = 0, 'ALTER TABLE `os_knowledge_chunk` ADD COLUMN `media_url` VARCHAR(500) NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_chunk' AND COLUMN_NAME = 'media_type') = 0, 'ALTER TABLE `os_knowledge_chunk` ADD COLUMN `media_type` VARCHAR(40) NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_chunk' AND COLUMN_NAME = 'image_desc') = 0, 'ALTER TABLE `os_knowledge_chunk` ADD COLUMN `image_desc` TEXT NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_chunk' AND COLUMN_NAME = 'ocr_text') = 0, 'ALTER TABLE `os_knowledge_chunk` ADD COLUMN `ocr_text` TEXT NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_doc' AND COLUMN_NAME = 'images_json') = 0, 'ALTER TABLE `os_knowledge_doc` ADD COLUMN `images_json` TEXT NULL', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 画廊按「知识库 + 切片类型」过滤，补复合索引避免全表扫描
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'os_knowledge_chunk' AND INDEX_NAME = 'idx_kb_chunk_type') = 0, 'ALTER TABLE `os_knowledge_chunk` ADD INDEX `idx_kb_chunk_type` (`kb_id`, `chunk_type`)', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- =====================================================================
-- V10：清理 V3/V4/V5 遗留的驼峰死列，收敛表结构
-- ---------------------------------------------------------------------
-- 背景：
--   V3/V4/V5 建表时用了驼峰列名（如 targetType），而实体字段按 Spring
--   默认命名策略（CamelCaseToUnderscoresNamingStrategy）映射为 snake_case
--   （target_type）。JPA 运行时只读写 snake_case 列，驼峰列因此成为
--   「实体无任何映射」的死列；V8 已补齐实体真实使用的 snake_case 列，
--   V9 已把死列放宽为可空以避免挡住插入。
--
--   本脚本把这些死列彻底删除，并把原本绑在驼峰列上的索引重建到
--   对应的 snake_case 列上，使表结构与实体完全一致。
--
-- 逐列核对结论（仅删除实体无同名映射的列；与实体同名的单词列如
-- status / applicant / reviewer / opinion / language / transport / owner
-- 均为实体真实使用列，保留不动）：
--   os_approval        删 8 列；索引 idx_approval_target 迁到 (target_type,target_id)
--   os_mcp_project     删 6 列；索引 idx_mcp_project_tenant 迁到 (tenant_id)
--   os_mcp_import_job  删 11 列；索引 idx_mcp_import_tenant 迁到 (tenant_id)
--
-- 兼容性（MySQL 8 与 H2 MySQL 模式）：
--   1. 先 DROP INDEX 再 DROP COLUMN：避免 H2 在列被索引引用时拒绝删列；
--   2. 删列用 ALTER TABLE ... DROP COLUMN，重建索引用 CREATE INDEX，
--      均为两库通用语法；
--   3. 索引名沿用原名重建，保证与实体 @Index(name=...) 一致；
--   4. status 相关索引绑定的是同名列，不受影响，保持不变。
-- =====================================================================

-- ---------------------------------------------------------------------
-- os_approval：删除驼峰死列并重建索引
-- ---------------------------------------------------------------------
ALTER TABLE os_approval DROP INDEX idx_approval_target;

ALTER TABLE os_approval DROP COLUMN targetType;
ALTER TABLE os_approval DROP COLUMN targetId;
ALTER TABLE os_approval DROP COLUMN targetName;
ALTER TABLE os_approval DROP COLUMN targetVersion;
ALTER TABLE os_approval DROP COLUMN reviewedAt;
ALTER TABLE os_approval DROP COLUMN snapshotJson;
ALTER TABLE os_approval DROP COLUMN createdAt;
ALTER TABLE os_approval DROP COLUMN tenantId;

CREATE INDEX idx_approval_target ON os_approval (target_type, target_id);

-- ---------------------------------------------------------------------
-- os_mcp_project：删除驼峰死列并重建索引
-- ---------------------------------------------------------------------
ALTER TABLE os_mcp_project DROP INDEX idx_mcp_project_tenant;

ALTER TABLE os_mcp_project DROP COLUMN serverName;
ALTER TABLE os_mcp_project DROP COLUMN toolsJson;
ALTER TABLE os_mcp_project DROP COLUMN registeredServiceId;
ALTER TABLE os_mcp_project DROP COLUMN createdAt;
ALTER TABLE os_mcp_project DROP COLUMN updatedAt;
ALTER TABLE os_mcp_project DROP COLUMN tenantId;

CREATE INDEX idx_mcp_project_tenant ON os_mcp_project (tenant_id);

-- ---------------------------------------------------------------------
-- os_mcp_import_job：删除驼峰死列并重建索引
-- ---------------------------------------------------------------------
ALTER TABLE os_mcp_import_job DROP INDEX idx_mcp_import_tenant;

ALTER TABLE os_mcp_import_job DROP COLUMN repoUrl;
ALTER TABLE os_mcp_import_job DROP COLUMN repoType;
ALTER TABLE os_mcp_import_job DROP COLUMN parseMode;
ALTER TABLE os_mcp_import_job DROP COLUMN resultJson;
ALTER TABLE os_mcp_import_job DROP COLUMN filesAnalyzed;
ALTER TABLE os_mcp_import_job DROP COLUMN importedServiceId;
ALTER TABLE os_mcp_import_job DROP COLUMN importedToolCount;
ALTER TABLE os_mcp_import_job DROP COLUMN ownerActor;
ALTER TABLE os_mcp_import_job DROP COLUMN tenantId;
ALTER TABLE os_mcp_import_job DROP COLUMN createdAt;
ALTER TABLE os_mcp_import_job DROP COLUMN updatedAt;

CREATE INDEX idx_mcp_import_tenant ON os_mcp_import_job (tenant_id);

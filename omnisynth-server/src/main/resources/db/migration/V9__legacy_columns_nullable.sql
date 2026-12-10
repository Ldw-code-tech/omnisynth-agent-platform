-- =====================================================================
-- V9：兼容修复 —— 将 V3/V4/V5 遗留驼峰列放宽为可空
-- 说明：V8 已补齐实体映射所需的 snake_case 列；旧驼峰列保留但不再要求非空，
--       否则实体写入 snake_case 列时，遗留 NOT NULL 列无默认值导致启动失败。
-- =====================================================================
ALTER TABLE os_approval MODIFY COLUMN targetType VARCHAR(20) NULL;
ALTER TABLE os_approval MODIFY COLUMN targetId VARCHAR(64) NULL;
ALTER TABLE os_approval MODIFY COLUMN targetName VARCHAR(120) NULL;
ALTER TABLE os_approval MODIFY COLUMN applicant VARCHAR(40) NULL;
ALTER TABLE os_approval MODIFY COLUMN status VARCHAR(20) NULL;
ALTER TABLE os_approval MODIFY COLUMN createdAt TIMESTAMP NULL;

ALTER TABLE os_mcp_project MODIFY COLUMN serverName VARCHAR(120) NULL;
ALTER TABLE os_mcp_project MODIFY COLUMN language VARCHAR(20) NULL;
ALTER TABLE os_mcp_project MODIFY COLUMN transport VARCHAR(20) NULL;
ALTER TABLE os_mcp_project MODIFY COLUMN status VARCHAR(20) NULL;
ALTER TABLE os_mcp_project MODIFY COLUMN createdAt TIMESTAMP NULL;
ALTER TABLE os_mcp_project MODIFY COLUMN updatedAt TIMESTAMP NULL;

ALTER TABLE os_mcp_import_job MODIFY COLUMN repoUrl VARCHAR(500) NULL;
ALTER TABLE os_mcp_import_job MODIFY COLUMN status VARCHAR(20) NULL;
ALTER TABLE os_mcp_import_job MODIFY COLUMN createdAt TIMESTAMP NULL;
ALTER TABLE os_mcp_import_job MODIFY COLUMN updatedAt TIMESTAMP NULL;

-- =============================================================================
-- 工作空间支持同一用户多开
-- -----------------------------------------------------------------------------
-- 背景：
--   V11 建表时把 (tenant_id, scope, owner_id) 设为唯一键，等价于「一个用户只能有一个
--   个人空间」。产品上已支持用户按项目自行新建多个工作空间（各自挂一个沙箱并行运行），
--   该唯一键会让第二次新建直接 500（Duplicate entry 't-1-USER-王主任'）。
-- 处理：
--   1. 去掉 uk_workspace_tenant_scope_owner。
--   2. 改为软删除感知的唯一键：同一归属人下未删除的空间不允许完全同名，
--      已软删除的历史记录不再阻塞新建。
--   3. 项目空间（PROJECT）仍需一个对象一个空间，由 WorkspaceService.createSpace 校验，
--      数据库层统一放开，避免 scope 维度再分叉出多套索引。
--   V11 保持原样不改：已执行过 V11 的库改动其内容会触发 Flyway 校验和失败，
--   全新库与存量库统一走这条 V36。
-- =============================================================================

ALTER TABLE os_workspace DROP INDEX uk_workspace_tenant_scope_owner;

ALTER TABLE os_workspace
    ADD UNIQUE KEY uk_workspace_tenant_owner_name (tenant_id, owner_id, name, deleted);

-- =====================================================================
-- V16__sandbox_runtime_binding.sql
-- 用途：二期批次一 · M1 执行沙箱真实分配补口（T-M1-02 验收口径补齐）
--
-- 背景：V11 建表时沙箱只有「探测 + 记账」，没有任何真实运行载体的绑定信息，
--       回收 / 重建 / 落点也无法定位真实容器。本次补两列，让沙箱记录能指向
--       真实创建出来的 K8s Job / Docker 容器 / 本地受限执行目录。
--
-- 兼容性（MySQL 8 与 H2 MySQL 模式）：
--   - 采用 ADD COLUMN，允许为空，存量沙箱记录无需回填即可继续使用；
--   - 不使用 MariaDB 专属的 IF NOT EXISTS 语法（Flyway 版本脚本只执行一次）。
-- =====================================================================

-- 运行载体名称：K8s Job 名 / Docker 容器名 / 本地受限执行目录名
ALTER TABLE os_sandbox ADD COLUMN runtime_handle VARCHAR(160);

-- 落点说明：真实载体的定位描述（命名空间+Job、容器短 ID、本地根目录），
-- 供回收、重建与运维排查时直接定位，不依赖日志上下文
ALTER TABLE os_sandbox ADD COLUMN runtime_endpoint VARCHAR(300);

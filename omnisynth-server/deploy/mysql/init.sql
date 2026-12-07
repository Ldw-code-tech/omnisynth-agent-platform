-- =============================================================================
-- 万象智合 OmniSynth · MySQL 初始化脚本
-- -----------------------------------------------------------------------------
-- 说明：
--   1. 仅创建数据库与字符集，业务表由应用首次启动时按 JPA 实体自动建表；
--   2. 正式交付生产前，应使用 DBA 审核后的 DDL 脚本 + Flyway 管理版本（P2-H）；
--   3. 账号密码通过 docker-compose 环境变量注入，禁止写入版本库。
-- =============================================================================
CREATE DATABASE IF NOT EXISTS omnisynth
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_0900_ai_ci;

-- 业务账号（与 compose 中 MYSQL_USER 对齐；如使用已有实例请人工创建）
CREATE USER IF NOT EXISTS 'omnisynth'@'%' IDENTIFIED BY 'omnisynth-change-me';
GRANT ALL PRIVILEGES ON omnisynth.* TO 'omnisynth'@'%';
FLUSH PRIVILEGES;

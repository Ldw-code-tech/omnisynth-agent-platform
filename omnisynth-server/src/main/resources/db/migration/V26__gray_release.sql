-- ==== 发布与灰度治理 · 放量策略与放量变更（M15 / T-M15-01、T-M15-06） ====
-- 为什么单独建表而不给 os_agent / os_workflow 加列：
--   1) 放量策略是「对象 + 版本」维度的一次性配置（当前灰度版本的放量比例与人群白名单），
--      而 os_agent / os_workflow 的 status/version 描述的是对象本身的生命周期；
--      二者变更频率与审计要求都不同（每次放量调档都要留痕），混在一张表里会让主表频繁写放大。
--   2) os_gray_release 以 (target_type, target_id) 唯一，一个对象任一时刻只有一条生效策略，
--      不产生并行数据源；对象是否存在、叫什么、什么版本，始终回查 os_agent / os_workflow。
--   3) os_gray_release_log 是放量变更流水，一次调档一条，用于「变更 100% 留痕」与观测面板的历史回看。
--
-- 存量平滑：放量比例默认 100、白名单为空、状态默认已全量，
--          即上线前的灰度对象在升级后按「全量」解释，行为与一期一致（数据一体验收口径）。
--
-- 兼容性：MySQL8 与 H2(MySQL 模式) 通用语法，不使用 JSON 列与方言函数；长文本 TEXT，时间 DATETIME。

-- 放量策略：一个对象一行，记录当前灰度版本的放量比例与三级人群白名单
CREATE TABLE IF NOT EXISTS os_gray_release (
    id VARCHAR(64) NOT NULL,
    target_type VARCHAR(16) NOT NULL,
    target_id VARCHAR(64) NOT NULL,
    target_name VARCHAR(200),
    tenant_id VARCHAR(40) NOT NULL DEFAULT 't-1',
    owner VARCHAR(40),
    -- 灰度中的版本号：放量针对这个版本，回滚时据此切回基线
    gray_version VARCHAR(16),
    -- 基线版本（上一个已全量版本），回滚目标
    baseline_version VARCHAR(16),
    -- 放量档位：5 / 20 / 50 / 100，0 表示暂停（不外放）
    ratio INT NOT NULL DEFAULT 100,
    -- 人群白名单：租户 ID，逗号分隔；命中即走灰度版本
    white_tenants VARCHAR(1000),
    -- 人群白名单：角色 key，逗号分隔
    white_roles VARCHAR(1000),
    -- 人群白名单：用户名，逗号分隔
    white_users VARCHAR(1000),
    -- 灰度中 / 已全量 / 已回滚：与 os_agent.status 的粒度不同，这里只描述放量阶段
    status VARCHAR(16) NOT NULL DEFAULT '已全量',
    -- 最近一次调档操作人与时间，观测面板据此展示「谁在什么时候放的量」
    operator VARCHAR(40),
    last_adjusted_at DATETIME NULL,
    created_at DATETIME NULL,
    updated_at DATETIME NULL,
    PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_gray_release_target ON os_gray_release (target_type, target_id);
CREATE INDEX idx_gray_release_status ON os_gray_release (status);

-- 放量变更流水：比例/人群/一键全量/回滚每次变更一条，保证调档可追溯
CREATE TABLE IF NOT EXISTS os_gray_release_log (
    id VARCHAR(64) NOT NULL,
    release_id VARCHAR(64) NOT NULL,
    target_type VARCHAR(16) NOT NULL,
    target_id VARCHAR(64) NOT NULL,
    target_name VARCHAR(200),
    tenant_id VARCHAR(40) NOT NULL DEFAULT 't-1',
    -- 调档 / 全量 / 回滚 / 暂停 / 恢复
    action VARCHAR(20) NOT NULL,
    ratio_before INT,
    ratio_after INT,
    -- 人群白名单快照（变更后的逗号分隔文本），便于回看当时放给了谁
    audience_before VARCHAR(1000),
    audience_after VARCHAR(1000),
    operator VARCHAR(40),
    reason VARCHAR(300),
    created_at DATETIME NULL,
    PRIMARY KEY (id)
);
CREATE INDEX idx_gray_log_target ON os_gray_release_log (target_type, target_id);
CREATE INDEX idx_gray_log_created ON os_gray_release_log (created_at);

-- =====================================================================
-- V21__quota_alert_and_subscription.sql
-- 用途：二期批次五 · M10 全链路可观测与成本归因（T-M10-05 配额告警）
--
-- 一、为什么不复用 os_notification：
--     通知表承载「发给谁、发什么」，缺「发过没有、什么时候发的」这层去重状态。
--     为避免反复告警，新增独立的告警记录表，保留最小字段（租户 + 使用率 + 时间）。
--
-- 二、订阅表：
--     用户可订阅某类告警，订阅后只推给订阅人；无人订阅时退化为全部管理员。
--     这是新增的可选能力，不改变既有通知链路。
--
-- 三、兼容 MySQL8 与 H2 MySQL 模式：
--     仅建表，不使用方言专有类型；时间列用 DATETIME 与既有表保持一致。
-- =====================================================================

CREATE TABLE os_quota_alert_log (
    id          VARCHAR(64) NOT NULL,
    tenant_id   VARCHAR(40) NOT NULL,
    percent     BIGINT      NOT NULL DEFAULT 0,
    created_at  DATETIME    NULL,
    PRIMARY KEY (id)
);

CREATE INDEX idx_quota_alert_tenant ON os_quota_alert_log (tenant_id, created_at);

CREATE TABLE os_observe_subscription (
    id          VARCHAR(64) NOT NULL,
    user_id     VARCHAR(40) NOT NULL,
    topic       VARCHAR(20) NOT NULL,
    created_at  DATETIME    NULL,
    PRIMARY KEY (id)
);

CREATE INDEX idx_observe_sub_topic ON os_observe_subscription (topic);
CREATE INDEX idx_observe_sub_user ON os_observe_subscription (user_id);

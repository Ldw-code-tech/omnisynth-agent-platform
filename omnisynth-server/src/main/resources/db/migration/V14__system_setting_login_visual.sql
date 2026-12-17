-- =====================================================================
-- V14__system_setting_login_visual.sql
-- 用途：登录页视觉图片配置
--
-- os_system_setting 新增 login_visual 列：保存前端压缩后的 data URI。
-- 空值时登录页回退既有 CSS 插画，保持默认视觉不变。
-- =====================================================================

ALTER TABLE os_system_setting ADD COLUMN login_visual TEXT;

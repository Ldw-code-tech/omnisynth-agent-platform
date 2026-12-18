-- T-M3-01：组件中心扩展为技能体系
-- 用 JSON 列承载技能元数据，不新建技能表（二期「数据一体」约束）
-- 存量组件该列为 NULL 即为「非技能形态」，无需数据迁移
ALTER TABLE os_component ADD COLUMN skill_meta_json TEXT NULL;

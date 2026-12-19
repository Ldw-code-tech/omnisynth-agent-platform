-- ==== 广场运营升级（M12 / T-M12-01） ====
-- 为什么新建而非复用：
--   1) 评分与评论是「使用后」产生的用户内容，生命周期与资产表（os_agent / os_workflow /
--      os_component_skill）完全不同，写进资产表会让资产表变成混合体；
--   2) 三类资产（智能体/工作流/技能）共用 subject_type + subject_id 二元定位，
--      只建一张表即可，禁止按对象类型拆成多张并行表；
--   3) 场景包是「资产组合 + 安装记录」，本身不是资产，必须单独存储；
--   4) 试用额度是「按用户 × 应用的计数」，属于计量类配置，独立成表便于超额校验走索引。
--
-- 为什么不复用 os_subscription：订阅表 target_type 只有 AGENT/WORKFLOW，且语义是
-- 「收藏关系」；评分/评论的主体范围包含技能与场景包，混用会让订阅查询变得含糊。
--
-- 兼容性：全部使用 MySQL8 与 H2(MySQL 模式) 通用语法，不使用 JSON 列与方言函数；
--         长文本统一 TEXT，时间统一 DATETIME。

-- 评分：一个用户对同一资产只保留一条，重复提交视为更新（唯一键兜底）
CREATE TABLE IF NOT EXISTS os_square_rating (
    id VARCHAR(64) NOT NULL,
    subject_type VARCHAR(16) NOT NULL,
    subject_id VARCHAR(64) NOT NULL,
    owner VARCHAR(40) NOT NULL,
    score INT NOT NULL DEFAULT 5,
    tags VARCHAR(255),
    tenant_id VARCHAR(40) NOT NULL DEFAULT 't-1',
    created_at DATETIME NULL,
    updated_at DATETIME NULL,
    PRIMARY KEY (id)
);
CREATE INDEX idx_square_rating_subject ON os_square_rating (subject_type, subject_id);
CREATE INDEX idx_square_rating_owner ON os_square_rating (owner);
CREATE UNIQUE INDEX uk_square_rating_once ON os_square_rating (subject_type, subject_id, owner);

-- 评论：支持两级结构（parent_id 为空即主楼），开发者回复通过 reply_to 区分
CREATE TABLE IF NOT EXISTS os_square_comment (
    id VARCHAR(64) NOT NULL,
    subject_type VARCHAR(16) NOT NULL,
    subject_id VARCHAR(64) NOT NULL,
    parent_id VARCHAR(64),
    owner VARCHAR(40) NOT NULL,
    role VARCHAR(16) NOT NULL DEFAULT '用户',
    content TEXT NOT NULL,
    reply_to VARCHAR(40),
    status VARCHAR(16) NOT NULL DEFAULT '显示',
    tenant_id VARCHAR(40) NOT NULL DEFAULT 't-1',
    created_at DATETIME NULL,
    PRIMARY KEY (id)
);
CREATE INDEX idx_square_comment_subject ON os_square_comment (subject_type, subject_id);
CREATE INDEX idx_square_comment_parent ON os_square_comment (parent_id);

-- 场景包：items 存资产清单（type:id 逐行分隔），安装数用于榜单与排序
CREATE TABLE IF NOT EXISTS os_scene_package (
    id VARCHAR(64) NOT NULL,
    name VARCHAR(120) NOT NULL,
    description VARCHAR(500),
    category VARCHAR(40),
    cover_color VARCHAR(20) DEFAULT '#165DFF',
    items TEXT,
    installs BIGINT NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL DEFAULT '上架',
    owner VARCHAR(40) NOT NULL,
    tenant_id VARCHAR(40) NOT NULL DEFAULT 't-1',
    created_at DATETIME NULL,
    updated_at DATETIME NULL,
    PRIMARY KEY (id)
);
CREATE INDEX idx_scene_package_status ON os_scene_package (status);
CREATE INDEX idx_scene_package_owner ON os_scene_package (owner);

-- 场景包安装记录：同一用户对同一包保留一条，便于「已安装」标记与去重
CREATE TABLE IF NOT EXISTS os_scene_install (
    id VARCHAR(64) NOT NULL,
    package_id VARCHAR(64) NOT NULL,
    owner VARCHAR(40) NOT NULL,
    result VARCHAR(500),
    tenant_id VARCHAR(40) NOT NULL DEFAULT 't-1',
    created_at DATETIME NULL,
    PRIMARY KEY (id)
);
CREATE INDEX idx_scene_install_package ON os_scene_install (package_id);
CREATE UNIQUE INDEX uk_scene_install_once ON os_scene_install (package_id, owner);

-- 试用额度：按「用户 × 资产类型 × 资产」计数，used_count 与 used_tokens 双口径
CREATE TABLE IF NOT EXISTS os_square_trial (
    id VARCHAR(64) NOT NULL,
    subject_type VARCHAR(16) NOT NULL,
    subject_id VARCHAR(64) NOT NULL,
    owner VARCHAR(40) NOT NULL,
    used_count INT NOT NULL DEFAULT 0,
    used_tokens BIGINT NOT NULL DEFAULT 0,
    tenant_id VARCHAR(40) NOT NULL DEFAULT 't-1',
    created_at DATETIME NULL,
    updated_at DATETIME NULL,
    PRIMARY KEY (id)
);
CREATE INDEX idx_square_trial_subject ON os_square_trial (subject_type, subject_id);
CREATE UNIQUE INDEX uk_square_trial_once ON os_square_trial (subject_type, subject_id, owner);

-- 试用额度上限配置（T-M12-07）：挂在应用上，0 表示不限制；
-- 用量在 os_square_trial，配置在 os_dev_app，二者分离避免试用写资产表
ALTER TABLE os_dev_app ADD COLUMN trial_calls INT NOT NULL DEFAULT 0;
ALTER TABLE os_dev_app ADD COLUMN trial_tokens BIGINT NOT NULL DEFAULT 0;

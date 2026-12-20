-- ==== 记忆系统（M4 / T-M4-01、T-M4-04、T-M4-06） ====
-- 为什么建三张表而不是复用知识库：
--   1) 记忆是「关于用户本人的事实」，按 userId 强隔离、数量小、需要逐条编辑与遗忘；
--      知识库是「可检索的文档切片」，按知识库隔离、数量大、面向相似度召回。二者生命周期、
--      属主与检索方式都不同，混表会让「一键清空我的记忆」变成危险的跨域操作。
--   2) os_memory_version 表达「多版本记忆源」：同一用户可维护多套记忆（如「工作」「个人」），
--      对话发起时选用其中一套；切换版本不改动任何历史会话记录，历史会话里存的是当时注入的文本快照。
--   3) os_memory_item 挂 version_id，删除版本即级联删除其记忆条目（应用层保证，见 MemoryService）。
--
-- 存量平滑：三张表为空时，注入链路零返回，对话行为与一期完全一致。
--
-- 兼容性：MySQL8 与 H2(MySQL 模式) 通用语法，不使用 JSON 列与方言函数；长文本 TEXT，时间 DATETIME。

-- 记忆版本（记忆源）：一个用户可有多套记忆
CREATE TABLE IF NOT EXISTS os_memory_version (
    id VARCHAR(64) NOT NULL,
    user_id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(40) NOT NULL DEFAULT 't-1',
    -- 版本名，便于用户区分（如「工作偏好」「个人」）
    name VARCHAR(100) NOT NULL,
    -- 是否为用户当前选用的版本：同一用户最多一套生效，由应用层保证唯一
    active BOOLEAN NOT NULL DEFAULT FALSE,
    -- 是否内置版本（默认版本不可删除，只能重命名）
    builtin BOOLEAN NOT NULL DEFAULT FALSE,
    description VARCHAR(300),
    created_at DATETIME NULL,
    updated_at DATETIME NULL,
    PRIMARY KEY (id)
);
CREATE INDEX idx_memory_version_user ON os_memory_version (user_id, tenant_id);

-- 记忆条目
CREATE TABLE IF NOT EXISTS os_memory_item (
    id VARCHAR(64) NOT NULL,
    version_id VARCHAR(64) NOT NULL,
    user_id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(40) NOT NULL DEFAULT 't-1',
    -- 记忆类型：preference 偏好 / background 背景 / conclusion 常用结论 / instruction 长期指令
    category VARCHAR(20) NOT NULL DEFAULT 'preference',
    -- 记忆正文（注入时就使用这段文本）
    content VARCHAR(1000) NOT NULL,
    -- 正文去重键：content 的 SHA-256 十六进制摘要。
    -- 为什么需要它：MySQL utf8mb4 下单列索引最长 3072 字节，content(1000) 已达 4000 字节，
    -- 直接对 content 建唯一索引会报 1071；改用定长摘要既能去重又不触限，且 H2 同样支持。
    content_hash VARCHAR(64) NOT NULL DEFAULT '',
    -- 归一化后的检索键：小写去标点，用于相关度打分时的词命中匹配
    keywords VARCHAR(500),
    -- 来源：auto 自动抽取 / manual 手动新增
    source VARCHAR(16) NOT NULL DEFAULT 'manual',
    -- 来源标记：对话或任务 id，用于「这条记忆从哪来」的可追溯
    source_ref VARCHAR(120),
    source_label VARCHAR(200),
    -- 抽取待确认：pending 表示尚未生效，active 表示已生效，archived 表示用户归档
    status VARCHAR(16) NOT NULL DEFAULT 'active',
    -- 重要度 0~1，参与注入排序与遗忘淘汰
    importance DOUBLE NOT NULL DEFAULT 0.5,
    -- 命中次数与最近命中时间，用于遗忘机制衰减判定
    hit_count INT NOT NULL DEFAULT 0,
    last_hit_at DATETIME NULL,
    -- 用户开关：停用后不参与注入但保留数据
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    -- 是否已被遗忘机制标记为可清理
    stale BOOLEAN NOT NULL DEFAULT FALSE,
    created_at DATETIME NULL,
    updated_at DATETIME NULL,
    PRIMARY KEY (id)
);
CREATE INDEX idx_memory_item_version ON os_memory_item (version_id, status);
CREATE INDEX idx_memory_item_user ON os_memory_item (user_id, tenant_id);
CREATE UNIQUE INDEX uk_memory_item_content ON os_memory_item (version_id, content_hash);

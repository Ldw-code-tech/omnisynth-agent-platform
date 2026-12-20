-- ==== 提示词模板与专家体系（M6 / T-M6-01、T-M6-05、T-M6-07） ====
-- 为什么新建两张表而不是复用既有表：
--   1) 提示词模板是「可复用、可版本化、带变量占位符」的独立资产：同一个模板会被多个智能体引用，
--      改模板即改所有引用方的行为，所以需要自己的归属、版本与上架状态；放在 AgentEntity.prompt
--      里只能各自复制粘贴，改一次要改十几处。
--   2) 专家是「方法论 + SOP + 推荐工具/技能组合」的打包资产，本质是给智能体用的「领域人设包」；
--      它既不是组件（没有可执行运行时），也不是智能体（不能单独对话），混进 os_component 会让
--      「技能广场」里出现无法执行的东西。
--   3) 两者的上架都走统一发布审批（objectType = PROMPT / EXPERT），审批口径与智能体一致。
--
-- 存量平滑：两张表初始为空，智能体对话链路在「无模板引用」时完全走原有内联 prompt，行为不变。
--
-- 兼容性：MySQL8 与 H2(MySQL 模式) 通用语法，不使用 JSON 列与方言函数；长文本 TEXT，时间 DATETIME。

-- 提示词模板
CREATE TABLE IF NOT EXISTS os_prompt_template (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(40) NOT NULL DEFAULT 't-1',
    -- 模板名称：同一租户内唯一，便于按名字引用
    name VARCHAR(120) NOT NULL,
    -- 分类标签：写作 / 分析 / 客服 ... 由前端下拉维护，后端只做长度与去空白
    category VARCHAR(40) NOT NULL DEFAULT '通用',
    description VARCHAR(400),
    -- 模板正文，支持 {{变量}} 占位符
    content TEXT NOT NULL,
    -- 变量声明：逗号分隔的变量名清单，用于校验「正文用到的变量是否都声明了」以及前端渲染表单
    variables VARCHAR(1000),
    -- 变量默认值：key=value 逐行文本，避免使用 JSON 列
    default_values TEXT,
    -- 模板自带的人设提示（可选）：与正文一起下发，正文在前、人设在先由拼装规则决定
    system_hint TEXT,
    -- 版本号：编辑正文自增，引用方按 version 判断是否需要复核
    version VARCHAR(20) NOT NULL DEFAULT 'v1.0',
    -- 状态：草稿 / 待审批 / 已发布 / 已下架
    status VARCHAR(16) NOT NULL DEFAULT '草稿',
    -- 归属：创建人与所属租户，非公开模板仅创建人可见
    owner VARCHAR(64),
    public_flag BOOLEAN NOT NULL DEFAULT FALSE,
    -- 使用次数，用于模板库热度排序
    usage_count INT NOT NULL DEFAULT 0,
    created_at DATETIME NULL,
    updated_at DATETIME NULL,
    PRIMARY KEY (id)
);
CREATE INDEX idx_prompt_template_tenant ON os_prompt_template (tenant_id, status);
CREATE INDEX idx_prompt_template_owner ON os_prompt_template (owner);

-- 提示词模板历史版本：编辑即留档，便于回滚与对比
CREATE TABLE IF NOT EXISTS os_prompt_template_version (
    id VARCHAR(64) NOT NULL,
    template_id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(40) NOT NULL DEFAULT 't-1',
    version VARCHAR(20) NOT NULL,
    content TEXT NOT NULL,
    variables VARCHAR(1000),
    -- 变更说明
    note VARCHAR(300),
    editor VARCHAR(64),
    created_at DATETIME NULL,
    PRIMARY KEY (id)
);
CREATE INDEX idx_prompt_template_version_tpl ON os_prompt_template_version (template_id, created_at);

-- 专家资产
CREATE TABLE IF NOT EXISTS os_expert (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(40) NOT NULL DEFAULT 't-1',
    -- 专家名（如「财务分析师」），@专家 用它解析
    name VARCHAR(80) NOT NULL,
    -- @ 别名：不含空格，保证 @财务 能唯一命中
    alias VARCHAR(80) NOT NULL,
    -- 头像 emoji 或图片地址（与智能体头像同口径）
    avatar VARCHAR(300),
    category VARCHAR(40) NOT NULL DEFAULT '通用',
    description VARCHAR(400),
    -- 方法论：这个专家用什么框架/原则思考问题
    methodology TEXT,
    -- SOP：接活后的标准步骤，逐条列出
    sop TEXT,
    -- 推荐工具：逗号分隔的工具名
    tools VARCHAR(1000),
    -- 推荐技能：逗号分隔的技能别名，引用 os_component 里 skill 形态的记录
    skills VARCHAR(1000),
    -- 绑定的提示词模板 id（可选），专家被 @ 时自动套用该模板
    prompt_template_id VARCHAR(64),
    -- 开场白：被 @ 首次触发时的引导语
    greeting VARCHAR(600),
    status VARCHAR(16) NOT NULL DEFAULT '草稿',
    owner VARCHAR(64),
    -- 内置专家：随平台发布，不可删除
    builtin BOOLEAN NOT NULL DEFAULT FALSE,
    -- 使用次数与评分，用于专家广场排序
    usage_count INT NOT NULL DEFAULT 0,
    rating DOUBLE NOT NULL DEFAULT 0,
    created_at DATETIME NULL,
    updated_at DATETIME NULL,
    PRIMARY KEY (id)
);
CREATE INDEX idx_expert_tenant ON os_expert (tenant_id, status);
CREATE INDEX idx_expert_alias ON os_expert (tenant_id, alias);

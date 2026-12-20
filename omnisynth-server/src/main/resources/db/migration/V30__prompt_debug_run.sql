-- 模板调试对比记录（M6 / T-M6-04）
CREATE TABLE IF NOT EXISTS os_prompt_debug_run (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(40) NOT NULL DEFAULT 't-1',
    title VARCHAR(120) NOT NULL,
    -- 调试输入：用户问题原文
    input TEXT,
    -- 变量值：每行 key=value
    variables TEXT,
    -- 对比结果：每段「模板@模型 | 耗时 | 输出」，保持纯文本以兼容 H2/MySQL
    results TEXT,
    template_ids VARCHAR(1000),
    model_refs VARCHAR(1000),
    owner VARCHAR(64),
    created_at DATETIME NULL,
    PRIMARY KEY (id)
);
CREATE INDEX idx_prompt_debug_run_tenant ON os_prompt_debug_run (tenant_id, created_at);

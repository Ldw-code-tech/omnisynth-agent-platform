-- =============================================================================
-- 第三方智能体接入：链接接入 + API 接入
-- -----------------------------------------------------------------------------
-- 设计说明：
--   1. access_mode 区分三种来源：NATIVE（平台创建）/ LINK（链接接入）/ API（API 接入）；
--      历史数据全部按 NATIVE 处理，行为与改造前完全一致。
--   2. external_url 存链接接入的落地页地址，也用于 API 接入时的人工查阅入口。
--   3. api_base_url / api_protocol / api_model 描述 API 接入的调用契约：
--      api_protocol=OPENAI 走标准 /chat/completions，CUSTOM 走自定义 URL + Header。
--   4. api_key_ref 只存密文引用（aes: 前缀，复用 LocalSecretProvider），
--      绝不落明文；接口下发时统一脱敏为 ****，不回显。
--   5. api_headers_json 存自定义请求头 JSON（不含密钥），密钥单独走 api_key_ref。
-- =============================================================================

ALTER TABLE os_agent
    ADD COLUMN access_mode      VARCHAR(16)  NOT NULL DEFAULT 'NATIVE' COMMENT '接入方式：NATIVE/LINK/API',
    ADD COLUMN external_url     VARCHAR(500) COMMENT '链接接入落地页地址',
    ADD COLUMN api_base_url     VARCHAR(500) COMMENT 'API 接入地址（OpenAI 兼容 base 或自定义 URL）',
    ADD COLUMN api_protocol     VARCHAR(16)  COMMENT 'API 协议：OPENAI/CUSTOM',
    ADD COLUMN api_model        VARCHAR(120) COMMENT 'API 接入对端模型名',
    ADD COLUMN api_headers_json TEXT         COMMENT '自定义请求头 JSON（不含密钥）',
    ADD COLUMN api_key_ref      VARCHAR(1000) COMMENT 'API 密钥密文引用（aes: 前缀）';

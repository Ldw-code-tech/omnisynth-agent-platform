-- 自定义模型接入：请求地址、协议格式、密钥密文与上下文窗口
ALTER TABLE os_llm_model ADD COLUMN api_format VARCHAR(30) DEFAULT 'OpenAI';
ALTER TABLE os_llm_model ADD COLUMN base_url VARCHAR(300);
ALTER TABLE os_llm_model ADD COLUMN api_key_cipher VARCHAR(600);
ALTER TABLE os_llm_model ADD COLUMN model_series VARCHAR(60);
ALTER TABLE os_llm_model ADD COLUMN context_window_in VARCHAR(20);
ALTER TABLE os_llm_model ADD COLUMN context_window_out VARCHAR(20);

package com.omnisynth.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 平台自有配置项。
 *
 * <p>与 application.yml 中 {@code omnisynth.*} 一一对应，集中管理避免散落的 @Value。</p>
 */
@ConfigurationProperties(prefix = "omnisynth")
public class OmniProperties {

    private final Auth auth = new Auth();
    private final Engine engine = new Engine();
    private final Cors cors = new Cors();
    private final Knowledge knowledge = new Knowledge();
    private final Mcp mcp = new Mcp();
    private final Llm llm = new Llm();
    private final Secret secret = new Secret();
    private final WeCom wecom = new WeCom();

    public Auth getAuth() {
        return auth;
    }

    public Engine getEngine() {
        return engine;
    }

    public Cors getCors() {
        return cors;
    }

    public Knowledge getKnowledge() {
        return knowledge;
    }

    public Mcp getMcp() {
        return mcp;
    }

    public Llm getLlm() {
        return llm;
    }

    public Secret getSecret() {
        return secret;
    }

    public WeCom getWecom() {
        return wecom;
    }

    /** 鉴权相关配置 */
    public static class Auth {
        /** 是否强制校验 Token；开发态关闭，生产态必须开启 */
        private boolean enabled = false;
        /** Token 有效期（分钟） */
        private int tokenTtlMinutes = 720;
        /**
         * JWT 签名密钥。
         *
         * <p>生产环境必须通过环境变量 OMNI_JWT_SECRET 注入至少 32 字节的随机串；
         * 默认值仅供本地开发，部署前务必覆盖。</p>
         */
        private String jwtSecret = "omnisynth-dev-secret-please-change-in-production";
        /** 签发方标识，写入 JWT iss，便于多系统共用密钥时隔离 */
        private String jwtIssuer = "omnisynth";

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public int getTokenTtlMinutes() {
            return tokenTtlMinutes;
        }

        public void setTokenTtlMinutes(int tokenTtlMinutes) {
            this.tokenTtlMinutes = tokenTtlMinutes;
        }

        public String getJwtSecret() {
            return jwtSecret;
        }

        public void setJwtSecret(String jwtSecret) {
            this.jwtSecret = jwtSecret;
        }

        public String getJwtIssuer() {
            return jwtIssuer;
        }

        public void setJwtIssuer(String jwtIssuer) {
            this.jwtIssuer = jwtIssuer;
        }
    }

    /** 运行引擎配置 */
    public static class Engine {
        /** 节点模拟耗时（毫秒），接入真实 Dify 后由真实耗时取代 */
        private long nodeDelayMs = 350;
        private int executorCoreSize = 8;
        private int executorMaxSize = 32;
        private int executorQueueCapacity = 200;
        private int defaultMaxRetries = 1;
        private int defaultTimeoutSeconds = 60;

        public long getNodeDelayMs() {
            return nodeDelayMs;
        }

        public void setNodeDelayMs(long nodeDelayMs) {
            this.nodeDelayMs = nodeDelayMs;
        }

        public int getExecutorCoreSize() {
            return executorCoreSize;
        }

        public void setExecutorCoreSize(int executorCoreSize) {
            this.executorCoreSize = executorCoreSize;
        }

        public int getExecutorMaxSize() {
            return executorMaxSize;
        }

        public void setExecutorMaxSize(int executorMaxSize) {
            this.executorMaxSize = executorMaxSize;
        }

        public int getExecutorQueueCapacity() {
            return executorQueueCapacity;
        }

        public void setExecutorQueueCapacity(int executorQueueCapacity) {
            this.executorQueueCapacity = executorQueueCapacity;
        }

        public int getDefaultMaxRetries() {
            return defaultMaxRetries;
        }

        public void setDefaultMaxRetries(int defaultMaxRetries) {
            this.defaultMaxRetries = defaultMaxRetries;
        }

        public int getDefaultTimeoutSeconds() {
            return defaultTimeoutSeconds;
        }

        public void setDefaultTimeoutSeconds(int defaultTimeoutSeconds) {
            this.defaultTimeoutSeconds = defaultTimeoutSeconds;
        }
    }

    /** 跨域配置 */
    public static class Cors {
        /** 允许的前端来源，逗号分隔 */
        private String allowedOrigins = "http://localhost:5173,http://127.0.0.1:5173";

        public String getAllowedOrigins() {
            return allowedOrigins;
        }

        public void setAllowedOrigins(String allowedOrigins) {
            this.allowedOrigins = allowedOrigins;
        }
    }

    /** 知识库配置（P2-B） */
    public static class Knowledge {
        /** 是否启用向量检索；关闭时自动降级为关键词检索，便于无向量库环境演示 */
        private boolean vectorEnabled = false;
        /** 文档切片窗口大小（字符） */
        private int chunkSize = 300;
        /** 相邻切片重叠字符数，避免跨窗语义被截断 */
        private int chunkOverlap = 60;
        /** 默认返回条数 */
        private int defaultTopK = 5;
        /** 最大返回条数，防止一次检索召回过多片段 */
        private int maxTopK = 20;
        /** 向量化模型别名，需与 LiteLLM 中配置的 model_name 一致 */
        private String embeddingModel = "text-embedding-v3";
        /** 演示模式哈希向量维度：维度越高区分度越好，但内存与计算开销同步增加 */
        private int embeddingDim = 64;
        /** 是否启用启发式重排：按查询词覆盖率与来源标题命中调整排序 */
        private boolean rerankEnabled = true;

        public boolean isVectorEnabled() {
            return vectorEnabled;
        }

        public void setVectorEnabled(boolean vectorEnabled) {
            this.vectorEnabled = vectorEnabled;
        }

        public int getChunkSize() {
            return chunkSize;
        }

        public void setChunkSize(int chunkSize) {
            this.chunkSize = chunkSize;
        }

        public int getChunkOverlap() {
            return chunkOverlap;
        }

        public void setChunkOverlap(int chunkOverlap) {
            this.chunkOverlap = chunkOverlap;
        }

        public int getDefaultTopK() {
            return defaultTopK;
        }

        public void setDefaultTopK(int defaultTopK) {
            this.defaultTopK = defaultTopK;
        }

        public int getMaxTopK() {
            return maxTopK;
        }

        public void setMaxTopK(int maxTopK) {
            this.maxTopK = maxTopK;
        }

        public String getEmbeddingModel() {
            return embeddingModel;
        }

        public void setEmbeddingModel(String embeddingModel) {
            this.embeddingModel = embeddingModel;
        }

        public int getEmbeddingDim() {
            return embeddingDim;
        }

        public void setEmbeddingDim(int embeddingDim) {
            this.embeddingDim = embeddingDim;
        }

        public boolean isRerankEnabled() {
            return rerankEnabled;
        }

        public void setRerankEnabled(boolean rerankEnabled) {
            this.rerankEnabled = rerankEnabled;
        }
    }

    /** MCP 网关配置（P2-C） */
    public static class Mcp {
        /** 单次调用超时（毫秒），避免下游系统无响应拖住工作流线程 */
        private int callTimeoutMs = 8000;
        /** 每个服务每秒允许的调用次数（单实例令牌窗口限流） */
        private int rateLimitPerSecond = 20;
        /** 连续失败多少次后触发熔断 */
        private int breakerThreshold = 5;
        /** 熔断持续时间（秒），期间调用快速失败 */
        private int breakerOpenSeconds = 30;
        /** 是否允许真实 HTTP 调用；关闭后所有 HTTP 服务都走内置演示响应 */
        private boolean allowRealCalls = true;
        /** 端点主机白名单，逗号分隔；支持 *.example.com，留空表示不限制主机 */
        private String allowedHosts = "";
        /** 是否允许访问私网 / 回环地址；开发联调可开启，生产环境必须关闭 */
        private boolean allowPrivateHosts = true;
        /** 单次调用参数字节上限，防止超大载荷打爆下游或审计存储 */
        private int maxParamsBytes = 32768;
        /** 是否启用定时健康巡检 */
        private boolean healthCheckEnabled = true;
        /** 健康巡检间隔（毫秒） */
        private long healthIntervalMs = 60000;

        public int getCallTimeoutMs() {
            return callTimeoutMs;
        }

        public void setCallTimeoutMs(int callTimeoutMs) {
            this.callTimeoutMs = callTimeoutMs;
        }

        public int getRateLimitPerSecond() {
            return rateLimitPerSecond;
        }

        public void setRateLimitPerSecond(int rateLimitPerSecond) {
            this.rateLimitPerSecond = rateLimitPerSecond;
        }

        public int getBreakerThreshold() {
            return breakerThreshold;
        }

        public void setBreakerThreshold(int breakerThreshold) {
            this.breakerThreshold = breakerThreshold;
        }

        public int getBreakerOpenSeconds() {
            return breakerOpenSeconds;
        }

        public void setBreakerOpenSeconds(int breakerOpenSeconds) {
            this.breakerOpenSeconds = breakerOpenSeconds;
        }

        public boolean isAllowRealCalls() {
            return allowRealCalls;
        }

        public void setAllowRealCalls(boolean allowRealCalls) {
            this.allowRealCalls = allowRealCalls;
        }

        public String getAllowedHosts() {
            return allowedHosts;
        }

        public void setAllowedHosts(String allowedHosts) {
            this.allowedHosts = allowedHosts;
        }

        public boolean isAllowPrivateHosts() {
            return allowPrivateHosts;
        }

        public void setAllowPrivateHosts(boolean allowPrivateHosts) {
            this.allowPrivateHosts = allowPrivateHosts;
        }

        public int getMaxParamsBytes() {
            return maxParamsBytes;
        }

        public void setMaxParamsBytes(int maxParamsBytes) {
            this.maxParamsBytes = maxParamsBytes;
        }

        public boolean isHealthCheckEnabled() {
            return healthCheckEnabled;
        }

        public void setHealthCheckEnabled(boolean healthCheckEnabled) {
            this.healthCheckEnabled = healthCheckEnabled;
        }

        public long getHealthIntervalMs() {
            return healthIntervalMs;
        }

        public void setHealthIntervalMs(long healthIntervalMs) {
            this.healthIntervalMs = healthIntervalMs;
        }
    }

    /** 大模型路由配置（P2-D，对接 LiteLLM OpenAI 兼容网关） */
    public static class Llm {
        /** 运行模式：auto = 未配置可用密钥或地址为 mock 时自动演示；mock = 强制演示；live = 强制真实调用 */
        private String mode = "auto";
        /** LiteLLM Proxy 地址，默认本机 4000 端口 */
        private String baseUrl = "http://127.0.0.1:4000";
        /** LiteLLM 主密钥引用：env:变量名 / prop:属性名，禁止落明文 */
        private String apiKeyRef = "env:LITELLM_API_KEY";
        /** 默认聊天模型别名，需与 LiteLLM 中配置的 model_name 一致 */
        private String defaultModel = "deepseek-v3";
        /** 单次调用超时（毫秒） */
        private int timeoutMs = 20000;
        /** 默认最大输出 tokens */
        private int maxTokens = 1024;
        /** 默认温度 */
        private double temperature = 0.3;
        /** 演示模式下的模拟延迟（毫秒），让前端进度更接近真实调用 */
        private int mockLatencyMs = 180;
        /** 主模型失败时是否自动切换备用模型 */
        private boolean fallbackEnabled = true;

        public String getMode() {
            return mode;
        }

        public void setMode(String mode) {
            this.mode = mode;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getApiKeyRef() {
            return apiKeyRef;
        }

        public void setApiKeyRef(String apiKeyRef) {
            this.apiKeyRef = apiKeyRef;
        }

        public String getDefaultModel() {
            return defaultModel;
        }

        public void setDefaultModel(String defaultModel) {
            this.defaultModel = defaultModel;
        }

        public int getTimeoutMs() {
            return timeoutMs;
        }

        public void setTimeoutMs(int timeoutMs) {
            this.timeoutMs = timeoutMs;
        }

        public int getMaxTokens() {
            return maxTokens;
        }

        public void setMaxTokens(int maxTokens) {
            this.maxTokens = maxTokens;
        }

        public double getTemperature() {
            return temperature;
        }

        public void setTemperature(double temperature) {
            this.temperature = temperature;
        }

        public int getMockLatencyMs() {
            return mockLatencyMs;
        }

        public void setMockLatencyMs(int mockLatencyMs) {
            this.mockLatencyMs = mockLatencyMs;
        }

        public boolean isFallbackEnabled() {
            return fallbackEnabled;
        }

        public void setFallbackEnabled(boolean fallbackEnabled) {
            this.fallbackEnabled = fallbackEnabled;
        }
    }

    /**
     * 密钥托管配置（P2-C 增强）。
     *
     * <p>平台只保存密钥引用，由 {@code SecretResolver} 统一解析。
     * 生产环境建议将 provider 设为 vault，并把 Vault Token 通过环境变量注入。</p>
     */
    public static class Secret {
        /** 首选密钥提供方：env / vault，仅用于运维说明；实际按引用前缀解析 */
        private String provider = "env";
        /** Vault 地址 */
        private String vaultAddr = "http://127.0.0.1:8200";
        /** Vault Token 引用，例如 env:VAULT_TOKEN */
        private String vaultTokenRef = "env:VAULT_TOKEN";
        /** KV 挂载点 */
        private String vaultMount = "secret";
        /** KV 版本：2 表示 KV v2，1 表示 KV v1 */
        private int vaultKvVersion = 2;
        /** Vault 读取超时（毫秒） */
        private int vaultTimeoutMs = 3000;

        public String getProvider() {
            return provider;
        }

        public void setProvider(String provider) {
            this.provider = provider;
        }

        public String getVaultAddr() {
            return vaultAddr;
        }

        public void setVaultAddr(String vaultAddr) {
            this.vaultAddr = vaultAddr;
        }

        public String getVaultTokenRef() {
            return vaultTokenRef;
        }

        public void setVaultTokenRef(String vaultTokenRef) {
            this.vaultTokenRef = vaultTokenRef;
        }

        public String getVaultMount() {
            return vaultMount;
        }

        public void setVaultMount(String vaultMount) {
            this.vaultMount = vaultMount;
        }

        public int getVaultKvVersion() {
            return vaultKvVersion;
        }

        public void setVaultKvVersion(int vaultKvVersion) {
            this.vaultKvVersion = vaultKvVersion;
        }

        public int getVaultTimeoutMs() {
            return vaultTimeoutMs;
        }

        public void setVaultTimeoutMs(int vaultTimeoutMs) {
            this.vaultTimeoutMs = vaultTimeoutMs;
        }
    }

    /**
     * 企业微信「应用 API」配置。
     *
     * <p>使用企业内部应用的 CorpId + AgentId + Secret 换取 access_token，
     * 再调用消息接口向成员或群聊推送。凭证只从环境变量读取，不落库、不回显。</p>
     */
    public static class WeCom {
        /** 企业 ID */
        private String corpId = "";
        /** 应用 AgentId */
        private String agentId = "";
        /** 应用 Secret，生产环境通过 OMNI_WECOM_SECRET 注入 */
        private String secret = "";
        /** 接口基址，私有化代理时可替换 */
        private String baseUrl = "https://qyapi.weixin.qq.com";
        /** HTTP 超时（毫秒） */
        private int timeoutMs = 8000;
        /** access_token 提前刷新秒数，避免临界过期 */
        private int tokenRefreshAheadSeconds = 300;

        public String getCorpId() {
            return corpId;
        }

        public void setCorpId(String corpId) {
            this.corpId = corpId;
        }

        public String getAgentId() {
            return agentId;
        }

        public void setAgentId(String agentId) {
            this.agentId = agentId;
        }

        public String getSecret() {
            return secret;
        }

        public void setSecret(String secret) {
            this.secret = secret;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public int getTimeoutMs() {
            return timeoutMs;
        }

        public void setTimeoutMs(int timeoutMs) {
            this.timeoutMs = timeoutMs;
        }

        public int getTokenRefreshAheadSeconds() {
            return tokenRefreshAheadSeconds;
        }

        public void setTokenRefreshAheadSeconds(int tokenRefreshAheadSeconds) {
            this.tokenRefreshAheadSeconds = tokenRefreshAheadSeconds;
        }

        /** 是否已完成必要凭证配置 */
        public boolean isConfigured() {
            return corpId != null && !corpId.isBlank()
                    && agentId != null && !agentId.isBlank()
                    && secret != null && !secret.isBlank();
        }
    }
}

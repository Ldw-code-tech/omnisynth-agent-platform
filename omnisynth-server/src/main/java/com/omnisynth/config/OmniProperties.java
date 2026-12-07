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

    /** 鉴权相关配置 */
    public static class Auth {
        /** 是否强制校验 Token；开发态关闭，生产态必须开启 */
        private boolean enabled = false;
        /** Token 有效期（分钟） */
        private int tokenTtlMinutes = 720;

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
}

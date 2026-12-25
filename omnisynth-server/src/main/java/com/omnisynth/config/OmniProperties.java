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
    private final Asr asr = new Asr();
    private final Secret secret = new Secret();
    private final WeCom wecom = new WeCom();
    private final Sandbox sandbox = new Sandbox();
    private final Workspace workspace = new Workspace();
    private final Observe observe = new Observe();
    private final Channel channel = new Channel();
    private final Tuning tuning = new Tuning();
    private final Eval eval = new Eval();
    private final Sso sso = new Sso();
    private final Opa opa = new Opa();
    private final Memory memory = new Memory();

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

    public Asr getAsr() {
        return asr;
    }

    public Secret getSecret() {
        return secret;
    }

    public WeCom getWecom() {
        return wecom;
    }

    public Sandbox getSandbox() {
        return sandbox;
    }

    public Workspace getWorkspace() {
        return workspace;
    }

    public Observe getObserve() {
        return observe;
    }

    public Channel getChannel() {
        return channel;
    }

    public Tuning getTuning() {
        return tuning;
    }

    public Eval getEval() {
        return eval;
    }

    public Sso getSso() {
        return sso;
    }

    public Opa getOpa() {
        return opa;
    }

    public Memory getMemory() {
        return memory;
    }

    /**
     * 企业 SSO 配置（T-M16-01）。
     *
     * <p>三协议共用一套账号映射：{@code protocol} 决定走 OIDC / SAML / LDAP；
     * 任一协议缺少必填项时 {@code config()} 返回 enabled=false 并在设置页标注缺项，
     * 接口调用返回 501，不静默放行。</p>
     */
    public static class Sso {
        /** 是否启用：关闭时登录页不展示入口 */
        private boolean enabled = false;
        /** 协议：oidc / saml / ldap */
        private String protocol = "oidc";
        /** 展示名称 */
        private String provider = "企业 SSO";
        /** OIDC 授权端点 */
        private String authorizeUrl = "";
        /** OIDC 令牌端点 */
        private String tokenUrl = "";
        /** OIDC JWKS 端点：留空时由 issuer 派生 {issuer}/.well-known/jwks.json */
        private String jwksUrl = "";
        /** 期望的 issuer；配置后强校验 id_token.iss */
        private String issuer = "";
        /** 期望的 audience，缺省用 client-id */
        private String audience = "";
        private String clientId = "";
        private String clientSecretRef = "env:OIDC_CLIENT_SECRET";
        private String redirectUri = "http://localhost:5173/login";
        private String scopes = "openid profile email";
        /** SAML SP 实体 ID */
        private String samlSpEntityId = "";
        /** SAML IdP 元数据地址（可选，配置后自动读取验签证书） */
        private String samlIdpMetadataUrl = "";
        /** SAML IdP 签名证书（PEM，Base64 DER），与元数据二选一 */
        private String samlIdpCertificate = "";
        /** SAML 断言中承载账号的属性名，逗号分隔按序取首个非空 */
        private String samlAccountAttribute = "NameID,email,urn:oid:0.9.2342.19200300.100.1.3";
        /** SAML 断言中承载角色/组的属性名 */
        private String samlRoleAttribute = "Role,memberOf,groups";
        /** SAML 允许的时钟偏移（秒） */
        private int samlClockSkewSeconds = 120;
        /** LDAP 地址，例如 ldap://ad.example.com:389 */
        private String ldapUrl = "";
        /** LDAP 绑定 DN 模板，{0} 替换为登录账号 */
        private String ldapBindDnPattern = "uid={0},ou=people,dc=example,dc=com";
        /** LDAP 服务账号 DN（用于搜索用户与组） */
        private String ldapManagerDn = "";
        /** LDAP 服务账号密码引用 */
        private String ldapManagerPasswordRef = "env:LDAP_MANAGER_PASSWORD";
        /** 用户搜索基准 DN */
        private String ldapUserBase = "";
        /** 用户搜索过滤模板，{0} 替换为账号 */
        private String ldapUserFilter = "(uid={0})";
        /** 组搜索基准 DN 与过滤模板（{0} 替换为用户 DN） */
        private String ldapGroupBase = "";
        private String ldapGroupFilter = "(member={0})";
        /** 组属性名：AD 为 memberOf，OpenLDAP 需反向搜索 */
        private String ldapGroupAttribute = "memberOf";
        /** LDAP 连接/读取超时（毫秒） */
        private int ldapTimeoutMs = 3000;
        /** 首次登录未映射角色的默认角色：最小权限 */
        private String defaultRole = "user";
        /** IdP 不可达时是否允许回落本地账号密码登录（T-M16-06） */
        private boolean fallbackLocal = true;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getProtocol() {
            return protocol;
        }

        public void setProtocol(String protocol) {
            this.protocol = protocol;
        }

        public String getProvider() {
            return provider;
        }

        public void setProvider(String provider) {
            this.provider = provider;
        }

        public String getAuthorizeUrl() {
            return authorizeUrl;
        }

        public void setAuthorizeUrl(String authorizeUrl) {
            this.authorizeUrl = authorizeUrl;
        }

        public String getTokenUrl() {
            return tokenUrl;
        }

        public void setTokenUrl(String tokenUrl) {
            this.tokenUrl = tokenUrl;
        }

        public String getJwksUrl() {
            return jwksUrl;
        }

        public void setJwksUrl(String jwksUrl) {
            this.jwksUrl = jwksUrl;
        }

        public String getIssuer() {
            return issuer;
        }

        public void setIssuer(String issuer) {
            this.issuer = issuer;
        }

        public String getAudience() {
            return audience;
        }

        public void setAudience(String audience) {
            this.audience = audience;
        }

        public String getClientId() {
            return clientId;
        }

        public void setClientId(String clientId) {
            this.clientId = clientId;
        }

        public String getClientSecretRef() {
            return clientSecretRef;
        }

        public void setClientSecretRef(String clientSecretRef) {
            this.clientSecretRef = clientSecretRef;
        }

        public String getRedirectUri() {
            return redirectUri;
        }

        public void setRedirectUri(String redirectUri) {
            this.redirectUri = redirectUri;
        }

        public String getScopes() {
            return scopes;
        }

        public void setScopes(String scopes) {
            this.scopes = scopes;
        }

        public String getSamlSpEntityId() {
            return samlSpEntityId;
        }

        public void setSamlSpEntityId(String samlSpEntityId) {
            this.samlSpEntityId = samlSpEntityId;
        }

        public String getSamlIdpMetadataUrl() {
            return samlIdpMetadataUrl;
        }

        public void setSamlIdpMetadataUrl(String samlIdpMetadataUrl) {
            this.samlIdpMetadataUrl = samlIdpMetadataUrl;
        }

        public String getSamlIdpCertificate() {
            return samlIdpCertificate;
        }

        public void setSamlIdpCertificate(String samlIdpCertificate) {
            this.samlIdpCertificate = samlIdpCertificate;
        }

        public String getSamlAccountAttribute() {
            return samlAccountAttribute;
        }

        public void setSamlAccountAttribute(String samlAccountAttribute) {
            this.samlAccountAttribute = samlAccountAttribute;
        }

        public String getSamlRoleAttribute() {
            return samlRoleAttribute;
        }

        public void setSamlRoleAttribute(String samlRoleAttribute) {
            this.samlRoleAttribute = samlRoleAttribute;
        }

        public int getSamlClockSkewSeconds() {
            return samlClockSkewSeconds;
        }

        public void setSamlClockSkewSeconds(int samlClockSkewSeconds) {
            this.samlClockSkewSeconds = samlClockSkewSeconds;
        }

        public String getLdapUrl() {
            return ldapUrl;
        }

        public void setLdapUrl(String ldapUrl) {
            this.ldapUrl = ldapUrl;
        }

        public String getLdapBindDnPattern() {
            return ldapBindDnPattern;
        }

        public void setLdapBindDnPattern(String ldapBindDnPattern) {
            this.ldapBindDnPattern = ldapBindDnPattern;
        }

        public String getLdapManagerDn() {
            return ldapManagerDn;
        }

        public void setLdapManagerDn(String ldapManagerDn) {
            this.ldapManagerDn = ldapManagerDn;
        }

        public String getLdapManagerPasswordRef() {
            return ldapManagerPasswordRef;
        }

        public void setLdapManagerPasswordRef(String ldapManagerPasswordRef) {
            this.ldapManagerPasswordRef = ldapManagerPasswordRef;
        }

        public String getLdapUserBase() {
            return ldapUserBase;
        }

        public void setLdapUserBase(String ldapUserBase) {
            this.ldapUserBase = ldapUserBase;
        }

        public String getLdapUserFilter() {
            return ldapUserFilter;
        }

        public void setLdapUserFilter(String ldapUserFilter) {
            this.ldapUserFilter = ldapUserFilter;
        }

        public String getLdapGroupBase() {
            return ldapGroupBase;
        }

        public void setLdapGroupBase(String ldapGroupBase) {
            this.ldapGroupBase = ldapGroupBase;
        }

        public String getLdapGroupFilter() {
            return ldapGroupFilter;
        }

        public void setLdapGroupFilter(String ldapGroupFilter) {
            this.ldapGroupFilter = ldapGroupFilter;
        }

        public String getLdapGroupAttribute() {
            return ldapGroupAttribute;
        }

        public void setLdapGroupAttribute(String ldapGroupAttribute) {
            this.ldapGroupAttribute = ldapGroupAttribute;
        }

        public int getLdapTimeoutMs() {
            return ldapTimeoutMs;
        }

        public void setLdapTimeoutMs(int ldapTimeoutMs) {
            this.ldapTimeoutMs = ldapTimeoutMs;
        }

        public String getDefaultRole() {
            return defaultRole;
        }

        public void setDefaultRole(String defaultRole) {
            this.defaultRole = defaultRole;
        }

        public boolean isFallbackLocal() {
            return fallbackLocal;
        }

        public void setFallbackLocal(boolean fallbackLocal) {
            this.fallbackLocal = fallbackLocal;
        }
    }

    /**
     * 策略引擎（OPA）配置（T-M16-10）。
     *
     * <p>{@code url} 为空时走内置 RBAC；配置后每个裁决请求 POST 到
     * {@code {url}}（默认已带 {@code /v1/data/omnisynth/authz/allow}），
     * 超过 {@code timeoutMs} 回落内置 RBAC 并计数。</p>
     */
    public static class Opa {
        /** OPA 数据接口完整地址，例如 http://opa:8181/v1/data/omnisynth/authz/allow */
        private String url = "";
        /** 裁决超时（毫秒）：超过即降级，默认 200ms */
        private int timeoutMs = 200;
        /** 连续失败达到阈值后熔断若干秒，避免每个请求都等超时 */
        private int breakerThreshold = 5;
        private int breakerOpenSeconds = 30;
        /** 降级时是否放行（true 保证功能不失效；false 走内置 RBAC 判定） */
        private boolean failOpen = false;

        public String getUrl() {
            return url;
        }

        public void setUrl(String url) {
            this.url = url;
        }

        public int getTimeoutMs() {
            return timeoutMs;
        }

        public void setTimeoutMs(int timeoutMs) {
            this.timeoutMs = timeoutMs;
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

        public boolean isFailOpen() {
            return failOpen;
        }

        public void setFailOpen(boolean failOpen) {
            this.failOpen = failOpen;
        }
    }

    /**
     * 记忆系统配置（M4）。
     *
     * <p>记忆默认开启但「零自动写入」：对话结束后由 {@code MemoryExtractor} 按规则抽取，
     * 抽取结果先进 pending 待确认（可在记忆页一键采纳），避免把模型臆测当成用户事实；
     * 关闭 {@code auto-capture} 后只保留手动维护的记忆。</p>
     */
    public static class Memory {
        /** 用户记忆总开关：关闭后既不抽取也不注入 */
        private boolean enabled = true;
        /** 是否自动从对话/任务提炼记忆；关闭后仅支持手动新增 */
        private boolean autoCapture = true;
        /** 抽取结果是否需要人工确认（true 时进 pending，false 时直接生效） */
        private boolean requireConfirm = true;
        /** 单用户记忆条数上限，超出按重要度淘汰 */
        private int maxItemsPerUser = 200;
        /** 注入条数上限 */
        private int injectTopK = 6;
        /** 注入内容总字符预算，防止挤占上下文 */
        private int injectCharBudget = 1200;
        /** 相关度阈值（0~1），低于该值不注入 */
        private double relevanceThreshold = 0.25;
        /** 遗忘机制：超过该天数未被命中的记忆自动衰减 */
        private int decayDays = 90;
        /** 重要度低于该值时标为「可遗忘」，进入一键清理候选 */
        private double forgetThreshold = 0.2;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public boolean isAutoCapture() {
            return autoCapture;
        }

        public void setAutoCapture(boolean autoCapture) {
            this.autoCapture = autoCapture;
        }

        public boolean isRequireConfirm() {
            return requireConfirm;
        }

        public void setRequireConfirm(boolean requireConfirm) {
            this.requireConfirm = requireConfirm;
        }

        public int getMaxItemsPerUser() {
            return maxItemsPerUser;
        }

        public void setMaxItemsPerUser(int maxItemsPerUser) {
            this.maxItemsPerUser = maxItemsPerUser;
        }

        public int getInjectTopK() {
            return injectTopK;
        }

        public void setInjectTopK(int injectTopK) {
            this.injectTopK = injectTopK;
        }

        public int getInjectCharBudget() {
            return injectCharBudget;
        }

        public void setInjectCharBudget(int injectCharBudget) {
            this.injectCharBudget = injectCharBudget;
        }

        public double getRelevanceThreshold() {
            return relevanceThreshold;
        }

        public void setRelevanceThreshold(double relevanceThreshold) {
            this.relevanceThreshold = relevanceThreshold;
        }

        public int getDecayDays() {
            return decayDays;
        }

        public void setDecayDays(int decayDays) {
            this.decayDays = decayDays;
        }

        public double getForgetThreshold() {
            return forgetThreshold;
        }

        public void setForgetThreshold(double forgetThreshold) {
            this.forgetThreshold = forgetThreshold;
        }
    }

    /**
     * 发布渠道配置（T-M11-02）。
     *
     * <p>{@code publicBaseUrl} 是嵌入代码里写死的外部访问地址：
     * iframe 的 src 与 SDK 脚本地址都基于它拼装，因此必须填用户浏览器能访问到的地址，
     * 而不是容器内部地址。未配置时回退当前请求的站点地址。</p>
     */
    public static class Channel {
        /** 平台对外访问地址，例如 https://omni.example.com */
        private String publicBaseUrl = "";

        public String getPublicBaseUrl() {
            return publicBaseUrl;
        }

        public void setPublicBaseUrl(String publicBaseUrl) {
            this.publicBaseUrl = publicBaseUrl;
        }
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
        /**
         * 允许的前端来源，逗号分隔。
         *
         * <p>除本地开发端口外，默认放开内网私有网段：测试环境常用「IP:8080」直连门户，
         * 若白名单只写 127.0.0.1，浏览器跨域预检会直接 403，表现为页面上所有按钮报错。</p>
         */
        private String allowedOrigins = "http://localhost:5173,http://127.0.0.1:5173,"
                + "http://127.0.0.1:8080,http://localhost:8080";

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
        /** 重排时召回的候选倍数：候选数 = topK × 本值，保证重排有足够选择空间（T-M17-18） */
        private int rerankCandidates = 3;
        /** 默认切分策略（T-M17-09）：fixed / heading / semantic / table */
        private String chunkStrategy = "fixed";
        /** 混合检索权重：关键词路占比 0~1，其余给向量路（T-M17-17） */
        private double keywordWeight = 0.4;
        /** 向量后端（T-M17-16）：memory 走一期内存余弦检索，milvus 走外部向量库 */
        private String vectorBackend = "memory";
        /** Milvus 服务地址，例如 http://milvus.internal:19530；为空时自动降级为 memory */
        private String milvusUrl = "";
        /** Milvus collection 前缀：每个知识库一个 collection，避免跨库串数据 */
        private String milvusCollectionPrefix = "omni_kb_";
        /** Milvus 健康探测结果缓存秒数（T-M17-11） */
        private int milvusHealthSeconds = 30;
        /** pgvector 连接地址（T-KB-14）：为空或不可达时自动降级为 memory */
        private String pgvectorUrl = "";
        /** pgvector 用户名 */
        private String pgvectorUser = "omnisynth";
        /** pgvector 密码 */
        private String pgvectorPassword = "";
        /** pgvector 单表名：集合名作为列区分，避免动态建表 */
        private String pgvectorTable = "omni_kb_vector";
        /** 图片描述视觉模型（T-KB-13）：模型 ID 或别名，为空时图片只做 OCR + 文件名降级描述 */
        private String visionModel = "";
        /** 检索审计口径（T-KB-10）：secret-only 仅机密等级非「普通」的库留痕 / sample 按比例采样 / all 全量 / off 关闭 */
        private String retrieveAuditMode = "secret-only";
        /** 检索审计采样比例（0~1）：retrieveAuditMode=sample 时生效 */
        private double retrieveAuditSampleRate = 0.1;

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

        public int getRerankCandidates() {
            return rerankCandidates;
        }

        public void setRerankCandidates(int rerankCandidates) {
            this.rerankCandidates = rerankCandidates;
        }

        public String getChunkStrategy() {
            return chunkStrategy;
        }

        public void setChunkStrategy(String chunkStrategy) {
            this.chunkStrategy = chunkStrategy;
        }

        public double getKeywordWeight() {
            return keywordWeight;
        }

        public void setKeywordWeight(double keywordWeight) {
            this.keywordWeight = keywordWeight;
        }

        public String getVectorBackend() {
            return vectorBackend;
        }

        public void setVectorBackend(String vectorBackend) {
            this.vectorBackend = vectorBackend;
        }

        public String getMilvusUrl() {
            return milvusUrl;
        }

        public void setMilvusUrl(String milvusUrl) {
            this.milvusUrl = milvusUrl;
        }

        public String getMilvusCollectionPrefix() {
            return milvusCollectionPrefix;
        }

        public void setMilvusCollectionPrefix(String milvusCollectionPrefix) {
            this.milvusCollectionPrefix = milvusCollectionPrefix;
        }

        public int getMilvusHealthSeconds() {
            return milvusHealthSeconds;
        }

        public void setMilvusHealthSeconds(int milvusHealthSeconds) {
            this.milvusHealthSeconds = milvusHealthSeconds;
        }

        public String getPgvectorUrl() {
            return pgvectorUrl;
        }

        public void setPgvectorUrl(String pgvectorUrl) {
            this.pgvectorUrl = pgvectorUrl;
        }

        public String getPgvectorUser() {
            return pgvectorUser;
        }

        public void setPgvectorUser(String pgvectorUser) {
            this.pgvectorUser = pgvectorUser;
        }

        public String getPgvectorPassword() {
            return pgvectorPassword;
        }

        public void setPgvectorPassword(String pgvectorPassword) {
            this.pgvectorPassword = pgvectorPassword;
        }

        public String getPgvectorTable() {
            return pgvectorTable;
        }

        public void setPgvectorTable(String pgvectorTable) {
            this.pgvectorTable = pgvectorTable;
        }

        public String getVisionModel() {
            return visionModel;
        }

        public void setVisionModel(String visionModel) {
            this.visionModel = visionModel;
        }

        public String getRetrieveAuditMode() {
            return retrieveAuditMode;
        }

        public void setRetrieveAuditMode(String retrieveAuditMode) {
            this.retrieveAuditMode = retrieveAuditMode;
        }

        public double getRetrieveAuditSampleRate() {
            return retrieveAuditSampleRate;
        }

        public void setRetrieveAuditSampleRate(double retrieveAuditSampleRate) {
            this.retrieveAuditSampleRate = retrieveAuditSampleRate;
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
        /** SSE 传输：等待 endpoint 事件的超时（毫秒），老版本 MCP 服务端先推 endpoint 再收消息 */
        private int sseEndpointTimeoutMs = 5000;
        /** 是否允许 stdio 传输；需在网关所在主机白名单内才放行，默认关闭 */
        private boolean allowStdio = false;
        /** stdio 可执行程序白名单（逗号分隔的绝对路径或程序名），留空表示全部禁止 */
        private String stdioAllowCommands = "";
        /** stdio 单次调用整体超时（毫秒），超时强制结束子进程 */
        private int stdioTimeoutMs = 10000;
        /** stdio 单进程可输出的最大字节数，超出立即终止，防止子进程刷屏打满内存 */
        private int stdioMaxOutputBytes = 1048576;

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

        public int getSseEndpointTimeoutMs() {
            return sseEndpointTimeoutMs;
        }

        public void setSseEndpointTimeoutMs(int sseEndpointTimeoutMs) {
            this.sseEndpointTimeoutMs = sseEndpointTimeoutMs;
        }

        public boolean isAllowStdio() {
            return allowStdio;
        }

        public void setAllowStdio(boolean allowStdio) {
            this.allowStdio = allowStdio;
        }

        public String getStdioAllowCommands() {
            return stdioAllowCommands;
        }

        public void setStdioAllowCommands(String stdioAllowCommands) {
            this.stdioAllowCommands = stdioAllowCommands;
        }

        public int getStdioTimeoutMs() {
            return stdioTimeoutMs;
        }

        public void setStdioTimeoutMs(int stdioTimeoutMs) {
            this.stdioTimeoutMs = stdioTimeoutMs;
        }

        public int getStdioMaxOutputBytes() {
            return stdioMaxOutputBytes;
        }

        public void setStdioMaxOutputBytes(int stdioMaxOutputBytes) {
            this.stdioMaxOutputBytes = stdioMaxOutputBytes;
        }
    }

    /**
     * 语音识别配置（T-M5-04）。
     *
     * <p>对接 OpenAI 兼容的 {@code /audio/transcriptions} 协议——这是 Whisper、
     * 阿里云百炼、硅基流动、Groq 等主流厂商共同支持的接口形态，换厂商只需改地址与模型名。</p>
     *
     * <p>未配置密钥时不报错，由上层返回 {@code degraded=true} 引导前端改用浏览器识别。</p>
     */
    public static class Asr {

        /** 是否启用服务端 ASR；关闭或未配置密钥时前端回退浏览器 Web Speech */
        private boolean enabled = true;

        /** 识别服务地址，需为 OpenAI 兼容网关（末尾自动补 /audio/transcriptions） */
        private String baseUrl = "https://api.openai.com/v1";

        /** 密钥引用：env:变量名 / prop:属性名 / vault:路径，禁止落明文 */
        private String apiKeyRef = "env:OMNI_ASR_API_KEY";

        /** 识别模型名，例如 whisper-1 / FunAudioLLM/SenseVoiceSmall */
        private String model = "whisper-1";

        /** 识别语言提示，为空表示由模型自动判定 */
        private String language = "zh";

        /** 单次识别超时（毫秒） */
        private int timeoutMs = 60000;

        /** 单次识别音频大小上限（字节），超限直接拒绝，避免长时间占用连接 */
        private long maxBytes = 25L * 1024 * 1024;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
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

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public String getLanguage() {
            return language;
        }

        public void setLanguage(String language) {
            this.language = language;
        }

        public int getTimeoutMs() {
            return timeoutMs;
        }

        public void setTimeoutMs(int timeoutMs) {
            this.timeoutMs = timeoutMs;
        }

        public long getMaxBytes() {
            return maxBytes;
        }

        public void setMaxBytes(long maxBytes) {
            this.maxBytes = maxBytes;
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
        /** 兜底聊天模型：优先填模型台账主键（如 m-3），也可填别名/展示名 */
        private String defaultModel = "m-3";
        /** 单次调用超时（毫秒） */
        private int timeoutMs = 20000;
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
        /** 首选密钥提供方：local / vault；实际按引用前缀解析，切换无需重启 */
        private String provider = "local";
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
        /** 密钥轮换周期（天）：上限 90 天，超出自动压到 90（T-M16-08） */
        private int rotationDays = 90;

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

        public int getRotationDays() {
            return rotationDays;
        }

        public void setRotationDays(int rotationDays) {
            this.rotationDays = rotationDays;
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

    /**
     * 执行沙箱配置（M1 / T-M1-02、T-M1-03、T-M1-13、T-M1-14）。
     *
     * <p>分配优先级：K8S（K8s Job + gVisor）→ DOCKER（无 K8s 时降级）→ LOCAL（兜底）。
     * 资源限额以「平台默认值 + 租户覆盖」两层叠加：租户级覆盖在
     * {@code os_system_setting} 扩展或管理接口中下发，未下发时使用此默认值。</p>
     */
    public static class Sandbox {
        /** 运行时形态偏好：auto（自动探测）/ k8s / docker / local */
        private String runtime = "auto";
        /** K8s 命名空间 */
        private String namespace = "omnisynth-sandbox";
        /** 沙箱基础镜像 */
        private String image = "omnisynth/sandbox-base:1.0";
        /** gVisor runtimeClass 名称，Pod 通过 runtimeClassName 绑定 */
        private String runtimeClass = "gvisor";
        /** 探测 K8s 集群超时（毫秒），探测失败按降级处理 */
        private int probeTimeoutMs = 2000;
        /** 默认 CPU 限额（毫核） */
        private int cpuMilli = 1000;
        /** 默认内存限额（MB） */
        private int memoryMb = 2048;
        /** 默认磁盘限额（MB） */
        private int diskMb = 1024;
        /** 默认单次运行时长（分钟） */
        private int maxMinutes = 60;
        /** 空闲回收阈值（秒）：心跳超过该时长无更新即回收 */
        private long idleTimeoutSeconds = 1800;
        /** 僵尸巡检扫描间隔（毫秒） */
        private long reaperIntervalMs = 60000;
        /** 单租户并发沙箱上限（排队中超出则拒绝并提示） */
        private int maxPerTenant = 20;
        /** 异常重建最大次数，超过转人工介入 */
        private int maxRecover = 3;
        /** 出口网络策略：是否拦截私网 / 回环地址（生产必须 true） */
        private boolean blockPrivate = true;
        /** 出口白名单主机，逗号分隔，支持 *.example.com */
        private String allowHosts = "";
        /** 禁用端口黑名单（远程控制类），逗号分隔 */
        private String blockedPorts = "3389,5900,22,445,139";
        /** K8s API Server 地址（真实创建 Job 用）；为空时走 kubectl/config 自动发现 */
        private String k8sApiServer = "";
        /** K8s 访问令牌（ServiceAccount Token）；为空时尝试读取默认挂载路径 */
        private String k8sToken = "";
        /** K8s 访问令牌文件（容器内默认挂载路径），优先级低于显式 token */
        private String k8sTokenFile = "/var/run/secrets/kubernetes.io/serviceaccount/token";
        /** Docker 守护进程地址；为空时按平台默认（Linux/Windows 命名管道） */
        private String dockerHost = "";
        /** 沙箱容器挂载工作空间时使用的宿主根路径（真实 Docker 部署必填，容器内路径不能直接 bind） */
        private String hostWorkspaceRoot = "";
        /** 沙箱容器是否与平台容器共享网络命名空间（为 true 时机器可直接访问 MySQL/Redis） */
        private boolean shareBackendNetwork = false;
        /** 共享网络时平台容器的网络模式（docker inspect 结果），host 网络下无需指定网关 */
        private String backendNetworkMode = "";
        /** 真实创建运行载体的超时（毫秒），超时按降级或失败处理 */
        private int launchTimeoutMs = 15000;
        /** 沙箱内待执行脚本文件名（工作空间目录下的固定落点） */
        private String workDirName = "_sandbox";

        public String getK8sApiServer() {
            return k8sApiServer;
        }

        public void setK8sApiServer(String k8sApiServer) {
            this.k8sApiServer = k8sApiServer;
        }

        public String getK8sToken() {
            return k8sToken;
        }

        public void setK8sToken(String k8sToken) {
            this.k8sToken = k8sToken;
        }

        public String getK8sTokenFile() {
            return k8sTokenFile;
        }

        public void setK8sTokenFile(String k8sTokenFile) {
            this.k8sTokenFile = k8sTokenFile;
        }

        public String getDockerHost() {
            return dockerHost;
        }

        public void setDockerHost(String dockerHost) {
            this.dockerHost = dockerHost;
        }

        public String getHostWorkspaceRoot() {
            return hostWorkspaceRoot;
        }

        public void setHostWorkspaceRoot(String hostWorkspaceRoot) {
            this.hostWorkspaceRoot = hostWorkspaceRoot;
        }

        public boolean isShareBackendNetwork() {
            return shareBackendNetwork;
        }

        public void setShareBackendNetwork(boolean shareBackendNetwork) {
            this.shareBackendNetwork = shareBackendNetwork;
        }

        public String getBackendNetworkMode() {
            return backendNetworkMode;
        }

        public void setBackendNetworkMode(String backendNetworkMode) {
            this.backendNetworkMode = backendNetworkMode;
        }

        public int getLaunchTimeoutMs() {
            return launchTimeoutMs;
        }

        public void setLaunchTimeoutMs(int launchTimeoutMs) {
            this.launchTimeoutMs = launchTimeoutMs;
        }

        public String getWorkDirName() {
            return workDirName;
        }

        public void setWorkDirName(String workDirName) {
            this.workDirName = workDirName;
        }

        public String getRuntime() {
            return runtime;
        }

        public void setRuntime(String runtime) {
            this.runtime = runtime;
        }

        public String getNamespace() {
            return namespace;
        }

        public void setNamespace(String namespace) {
            this.namespace = namespace;
        }

        public String getImage() {
            return image;
        }

        public void setImage(String image) {
            this.image = image;
        }

        public String getRuntimeClass() {
            return runtimeClass;
        }

        public void setRuntimeClass(String runtimeClass) {
            this.runtimeClass = runtimeClass;
        }

        public int getProbeTimeoutMs() {
            return probeTimeoutMs;
        }

        public void setProbeTimeoutMs(int probeTimeoutMs) {
            this.probeTimeoutMs = probeTimeoutMs;
        }

        public int getCpuMilli() {
            return cpuMilli;
        }

        public void setCpuMilli(int cpuMilli) {
            this.cpuMilli = cpuMilli;
        }

        public int getMemoryMb() {
            return memoryMb;
        }

        public void setMemoryMb(int memoryMb) {
            this.memoryMb = memoryMb;
        }

        public int getDiskMb() {
            return diskMb;
        }

        public void setDiskMb(int diskMb) {
            this.diskMb = diskMb;
        }

        public int getMaxMinutes() {
            return maxMinutes;
        }

        public void setMaxMinutes(int maxMinutes) {
            this.maxMinutes = maxMinutes;
        }

        public long getIdleTimeoutSeconds() {
            return idleTimeoutSeconds;
        }

        public void setIdleTimeoutSeconds(long idleTimeoutSeconds) {
            this.idleTimeoutSeconds = idleTimeoutSeconds;
        }

        public long getReaperIntervalMs() {
            return reaperIntervalMs;
        }

        public void setReaperIntervalMs(long reaperIntervalMs) {
            this.reaperIntervalMs = reaperIntervalMs;
        }

        public int getMaxPerTenant() {
            return maxPerTenant;
        }

        public void setMaxPerTenant(int maxPerTenant) {
            this.maxPerTenant = maxPerTenant;
        }

        public int getMaxRecover() {
            return maxRecover;
        }

        public void setMaxRecover(int maxRecover) {
            this.maxRecover = maxRecover;
        }

        public boolean isBlockPrivate() {
            return blockPrivate;
        }

        public void setBlockPrivate(boolean blockPrivate) {
            this.blockPrivate = blockPrivate;
        }

        public String getAllowHosts() {
            return allowHosts;
        }

        public void setAllowHosts(String allowHosts) {
            this.allowHosts = allowHosts;
        }

        public String getBlockedPorts() {
            return blockedPorts;
        }

        public void setBlockedPorts(String blockedPorts) {
            this.blockedPorts = blockedPorts;
        }
    }

    /**
     * 工作空间文件中心配置（M1 / T-M1-07 ~ T-M1-12）。
     *
     * <p>存储后端二选一：</p>
     * <ul>
     *   <li>{@code minio}：S3 兼容对象存储，生产标准形态；</li>
     *   <li>{@code local}：本地文件系统，未配置对象存储时降级（默认）。</li>
     * </ul>
     * 切换后端只需改 {@code backend}，业务代码通过 {@code WorkspaceStorage} 抽象不变。
     */
    public static class Workspace {
        /** 存储后端：minio / local */
        private String backend = "local";
        /** 本地存储根目录（relative to 启动目录或绝对路径） */
        private String localRoot = "data/workspace";
        /** MinIO 服务地址 */
        private String endpoint = "";
        /** 访问密钥 */
        private String accessKey = "";
        /** 密钥 */
        private String secretKey = "";
        /** 桶名 */
        private String bucket = "omnisynth-workspace";
        /** 单文件大小上限（MB），超限直接拒绝（T-M1-08 校验） */
        private int maxFileMb = 200;
        /** 单次上传文件数上限 */
        private int maxFilesPerUpload = 20;
        /** 单文件预览内联返回的大小上限（MB），超过则要求下载否则分片加载 */
        private int inlinePreviewMb = 5;
        /** 默认工作空间配额（MB） */
        private int defaultQuotaMb = 10240;
        /** 是否允许创建默认空间之外的项目空间 */
        private boolean projectSpaceEnabled = true;

        public String getBackend() {
            return backend;
        }

        public void setBackend(String backend) {
            this.backend = backend;
        }

        public String getLocalRoot() {
            return localRoot;
        }

        public void setLocalRoot(String localRoot) {
            this.localRoot = localRoot;
        }

        public String getEndpoint() {
            return endpoint;
        }

        public void setEndpoint(String endpoint) {
            this.endpoint = endpoint;
        }

        public String getAccessKey() {
            return accessKey;
        }

        public void setAccessKey(String accessKey) {
            this.accessKey = accessKey;
        }

        public String getSecretKey() {
            return secretKey;
        }

        public void setSecretKey(String secretKey) {
            this.secretKey = secretKey;
        }

        public String getBucket() {
            return bucket;
        }

        public void setBucket(String bucket) {
            this.bucket = bucket;
        }

        public int getMaxFileMb() {
            return maxFileMb;
        }

        public void setMaxFileMb(int maxFileMb) {
            this.maxFileMb = maxFileMb;
        }

        public int getMaxFilesPerUpload() {
            return maxFilesPerUpload;
        }

        public void setMaxFilesPerUpload(int maxFilesPerUpload) {
            this.maxFilesPerUpload = maxFilesPerUpload;
        }

        public int getInlinePreviewMb() {
            return inlinePreviewMb;
        }

        public void setInlinePreviewMb(int inlinePreviewMb) {
            this.inlinePreviewMb = inlinePreviewMb;
        }

        public int getDefaultQuotaMb() {
            return defaultQuotaMb;
        }

        public void setDefaultQuotaMb(int defaultQuotaMb) {
            this.defaultQuotaMb = defaultQuotaMb;
        }

        public boolean isProjectSpaceEnabled() {
            return projectSpaceEnabled;
        }

        public void setProjectSpaceEnabled(boolean projectSpaceEnabled) {
            this.projectSpaceEnabled = projectSpaceEnabled;
        }
    }

    /** 可观测与成本配置（T-M10-05） */
    public static class Observe {
        /** 是否启用配额告警扫描 */
        private boolean quotaAlertEnabled = true;
        /** 配额使用率告警阈值（百分比），默认 80% */
        private int quotaAlertPercent = 80;
        /** 同一租户同一阈值的最短告警间隔（小时），避免刷屏 */
        private int quotaAlertIntervalHours = 24;
        /** 是否开启 OTel 导出（T-M10-06，P2） */
        private boolean otelEnabled = false;

        public boolean isQuotaAlertEnabled() {
            return quotaAlertEnabled;
        }

        public void setQuotaAlertEnabled(boolean quotaAlertEnabled) {
            this.quotaAlertEnabled = quotaAlertEnabled;
        }

        public int getQuotaAlertPercent() {
            return quotaAlertPercent;
        }

        public void setQuotaAlertPercent(int quotaAlertPercent) {
            this.quotaAlertPercent = quotaAlertPercent;
        }

        public int getQuotaAlertIntervalHours() {
            return quotaAlertIntervalHours;
        }

        public void setQuotaAlertIntervalHours(int quotaAlertIntervalHours) {
            this.quotaAlertIntervalHours = quotaAlertIntervalHours;
        }

        public boolean isOtelEnabled() {
            return otelEnabled;
        }

        public void setOtelEnabled(boolean otelEnabled) {
            this.otelEnabled = otelEnabled;
        }
    }

    /**
     * 模型调优配置（M13 / T-M13-04）。
     *
     * <p>训练平台不内置具体厂商 SDK：{@code provider} 为空即视为「未配置」，
     * 微调任务会停在「已降级」并产出提示词优化建议，避免在没有训练资源时伪造训练结果。</p>
     */
    public static class Tuning {

        /** 第三方训练平台标识，为空表示未配置 */
        private String provider = "";
        /** 训练平台接入地址 */
        private String endpoint = "";
        /** 训练平台访问令牌 */
        private String apiKey = "";
        /** 预置 SFT 基座模型：新建微调任务时的默认值 */
        private String defaultBaseModel = "qwen2.5-7b-instruct";
        /** 单次微调最少样本数，低于该值提示补充语料 */
        private int minSamples = 20;
        /** 提交训练任务的接口路径（相对 endpoint），默认按常见训练平台约定 */
        private String submitPath = "/v1/finetune/jobs";
        /** 查询训练任务状态的接口路径模板，{jobId} 会被替换 */
        private String statusPath = "/v1/finetune/jobs/{jobId}";
        /** 训练平台请求超时（毫秒） */
        private int timeoutMs = 5000;

        public String getSubmitPath() {
            return submitPath;
        }

        public void setSubmitPath(String submitPath) {
            this.submitPath = submitPath;
        }

        public String getStatusPath() {
            return statusPath;
        }

        public void setStatusPath(String statusPath) {
            this.statusPath = statusPath;
        }

        public int getTimeoutMs() {
            return timeoutMs;
        }

        public void setTimeoutMs(int timeoutMs) {
            this.timeoutMs = timeoutMs;
        }

        public String getProvider() {
            return provider;
        }

        public void setProvider(String provider) {
            this.provider = provider;
        }

        public String getEndpoint() {
            return endpoint;
        }

        public void setEndpoint(String endpoint) {
            this.endpoint = endpoint;
        }

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getDefaultBaseModel() {
            return defaultBaseModel;
        }

        public void setDefaultBaseModel(String defaultBaseModel) {
            this.defaultBaseModel = defaultBaseModel;
        }

        public int getMinSamples() {
            return minSamples;
        }

        public void setMinSamples(int minSamples) {
            this.minSamples = minSamples;
        }
    }

    /**
     * 评测运营配置（M9 / T-M9-04、T-M9-06）。
     *
     * <p>回归门禁阈值是发布链路上的硬约束：{@code passThreshold} 表示进入灰度前必须达到的
     * 通过率（0~1）。{@code requireCoverage} 决定「无启用用例」时的处理策略——
     * 默认 false（存量智能体没有用例时不阻塞发布，但门禁结果会明确标注「未覆盖」），
     * 治理成熟后可改为 true 强制要求评测覆盖。</p>
     */
    public static class Eval {

        /** 评委模型：模型 ID / 别名 / 展示名，为空时用平台默认模型 */
        private String judgeModel = "";
        /** 回归门禁通过率阈值（0~1），默认 0.8 */
        private double passThreshold = 0.8;
        /** 无启用用例时是否拦截发布 */
        private boolean requireCoverage = false;
        /** 单次评测最大用例数，防止一条命令打出过量模型调用 */
        private int maxCasesPerRun = 100;
        /** 成本估算单价（元 / 千 token），0 表示不估算成本 */
        private double tokenPricePerK = 0;
        /** 门禁结果是否推送通知责任人 */
        private boolean notifyOnBlock = true;

        public String getJudgeModel() {
            return judgeModel;
        }

        public void setJudgeModel(String judgeModel) {
            this.judgeModel = judgeModel;
        }

        public double getPassThreshold() {
            return passThreshold;
        }

        public void setPassThreshold(double passThreshold) {
            this.passThreshold = passThreshold;
        }

        public boolean isRequireCoverage() {
            return requireCoverage;
        }

        public void setRequireCoverage(boolean requireCoverage) {
            this.requireCoverage = requireCoverage;
        }

        public int getMaxCasesPerRun() {
            return maxCasesPerRun;
        }

        public void setMaxCasesPerRun(int maxCasesPerRun) {
            this.maxCasesPerRun = maxCasesPerRun;
        }

        public double getTokenPricePerK() {
            return tokenPricePerK;
        }

        public void setTokenPricePerK(double tokenPricePerK) {
            this.tokenPricePerK = tokenPricePerK;
        }

        public boolean isNotifyOnBlock() {
            return notifyOnBlock;
        }

        public void setNotifyOnBlock(boolean notifyOnBlock) {
            this.notifyOnBlock = notifyOnBlock;
        }
    }
}

package com.omnisynth.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 大模型台账（P2-D）。
 *
 * <p>一行对应一个可路由的模型别名，{@code modelId} 与 LiteLLM Proxy 中配置的
 * {@code model_name} 一致。平台只保存路由所需的元数据与凭证引用，
 * 真实密钥由 LiteLLM 或环境变量托管。</p>
 *
 * <p>路由口径：状态为「启用」的模型才参与择模；{@code priority} 越小优先级越高；
 * {@code fallbackModelId} 指定主模型失败后的首选备用模型。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_llm_model")
public class LlmModelEntity {

    @Id
    @Column(length = 64)
    private String id;

    /** 厂商：阿里云 / DeepSeek / 本地 vLLM / OpenAI 等 */
    @Column(length = 60)
    private String provider;

    /** 展示名称，例如 DeepSeek-V3 */
    @Column(nullable = false, length = 120)
    private String name;

    /** LiteLLM 模型别名，例如 deepseek-v3；为空时回退到 name */
    @Column(length = 120)
    private String modelId;

    /** API 协议格式：当前支持 OpenAI Chat Completions 兼容格式 */
    @Column(length = 30)
    private String apiFormat = "OpenAI";

    /** 自定义接入的完整请求地址，例如 https://api.openai.com/v1；为空表示走平台 LiteLLM 网关 */
    @Column(length = 300)
    private String baseUrl;

    /** 自定义模型 API 密钥密文（AES-GCM），不返回前端 */
    @Column(length = 600)
    private String apiKeyCipher;

    /** 模型系列，用于分组展示，例如 GPT / DeepSeek / 自定义 */
    @Column(length = 60)
    private String modelSeries;

    /** 上下文窗口展示值，例如 64K */
    @Column(length = 20)
    private String contextWindow;

    /** 输入上下文窗口，例如 128K */
    @Column(length = 20)
    private String contextWindowIn;

    /** 输出上下文窗口，例如 16K */
    @Column(length = 20)
    private String contextWindowOut;

    /** 能力标签，逗号分隔：文本生成,推理,Function Calling */
    @Column(length = 200)
    private String capabilities;

    /** 输入价格（元 / 千 tokens） */
    private double priceIn;

    /** 输出价格（元 / 千 tokens） */
    private double priceOut;

    /** 状态：启用 / 禁用 / 维护中 / 已下线 */
    @Column(nullable = false, length = 10)
    private String status = "启用";

    /** 是否私有化部署 */
    @Column(nullable = false)
    private boolean privateDeploy;

    /** 合规标签：境内 / 需评估 / 禁止机密数据 */
    @Column(length = 16)
    private String compliance = "境内";

    /** 今日调用量：调用成功后累计，供模型管理页展示 */
    private long callsToday;

    /** Token 配额：0 表示不限制；默认值保证存量表补列时可直接通过 */
    @Column(nullable = false, columnDefinition = "bigint default 0")
    private long tokenQuota;

    /** 累计消耗 Token（输入 + 输出），用于配额判断与成本报表 */
    @Column(nullable = false, columnDefinition = "bigint default 0")
    private long tokensUsed;

    /** 累计输入 Token */
    @Column(nullable = false, columnDefinition = "bigint default 0")
    private long tokensIn;

    /** 累计输出 Token */
    @Column(nullable = false, columnDefinition = "bigint default 0")
    private long tokensOut;

    /** 平均延迟（毫秒），按 EWMA 近似更新 */
    private long avgLatency;

    /** 路由优先级：1 最高 */
    private int priority = 10;

    /** 备用模型别名：主模型失败时优先尝试 */
    @Column(length = 120)
    private String fallbackModelId;

    @Column(length = 40)
    private String tenantId = "t-1";

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}

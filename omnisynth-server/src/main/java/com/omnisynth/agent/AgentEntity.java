package com.omnisynth.agent;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 智能体。
 *
 * <p>「流程即智能体」：智能体与工作流共用生命周期与分类口径，{@code workflowId}
 * 指向其编排流程。工作台配置（提示词、模型、工具、知识库）以 JSON 文本保存，
 * 便于随版本演进扩展字段而不改表结构。</p>
 */
@Getter
@Setter
@Entity
@Table(name = "os_agent")
public class AgentEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 120)
    private String name;

    /** 业务域 */
    @Column(length = 80)
    private String domain;

    /** 分类目录（列名避开 SQL 保留字 group） */
    @Column(name = "group_name", length = 80)
    private String group;

    /** 形态：监测预警型 / 流程执行型 / 内容生成型 / 检索问答型 / 审核校验型 / 交互服务型 */
    @Column(length = 30)
    private String form = "流程执行型";

    /** 业务分类：通用智能体（职能类/日常辅助） / 专业智能体（细分行业领域） */
    @Column(name = "agent_type", length = 16)
    private String agentType = AgentCategory.GENERAL;

    @Column(length = 40)
    private String owner;

    /** P0 / P1 / P2 */
    @Column(length = 4)
    private String priority = "P1";

    /** 草稿 / 待审核 / 灰度中 / 已上线 / 已下线 */
    @Column(nullable = false, length = 16)
    private String status = "草稿";

    @Column(nullable = false, length = 16)
    private String version = "v0.1";

    @Column(length = 500)
    private String description;

    /** 是否含高风险动作，含则强制人工确认 */
    @Column(nullable = false)
    private boolean hitl;

    private long calls;

    private double successRate;

    private double satisfaction;

    /** 输入参数定义 JSON：数组，元素为 {name,type,required,desc} */
    @Column(columnDefinition = "TEXT")
    private String inputsJson;

    /** 能力清单 JSON：字符串数组 */
    @Column(columnDefinition = "TEXT")
    private String capabilitiesJson;

    @Column(length = 64)
    private String workflowId;

    /** 可见范围 JSON：字符串数组 */
    @Column(columnDefinition = "TEXT")
    private String visibleToJson;

    /** 使用权限 JSON：字符串数组 */
    @Column(columnDefinition = "TEXT")
    private String usageScopesJson;

    /** 管理权限 JSON：字符串数组 */
    @Column(columnDefinition = "TEXT")
    private String manageScopesJson;

    /** 工作台：系统提示词 */
    @Column(columnDefinition = "TEXT")
    private String prompt;

    /** 工作台：默认模型别名 */
    @Column(length = 120)
    private String modelId;

    /** 工作台：工具清单 JSON */
    @Column(columnDefinition = "TEXT")
    private String toolsJson;

    /** 工作台：绑定的知识库 ID 列表 JSON */
    @Column(columnDefinition = "TEXT")
    private String knowledgeIdsJson;

    /** 工作台：生成参数，为空走平台默认值；试运行时随会话下发 */
    private Double temperature;

    @Column(name = "top_p")
    private Double topP;

    /** 历史字段：平台不再限制输出长度，该列保留仅兼容存量数据，读写均不使用 */
    private Integer maxTokens;

    private Double frequencyPenalty;

    /** 智能体头像 data URI（前端压缩为 128px 图片），空时前端按形态渲染默认图标 */
    @Column(columnDefinition = "TEXT")
    private String avatar;

    /** 版本链 JSON：数组，元素为 {version,savedAt,operator,note} */
    @Column(columnDefinition = "TEXT")
    private String versionsJson;

    /** 版本快照 JSON：{版本号: 工作台配置}，用于对比与回滚 */
    @Column(columnDefinition = "TEXT")
    private String versionsSnapshotJson;

    /** 接入方式：NATIVE 平台创建 / LINK 链接接入 / API API 接入 */
    @Column(length = 16)
    private String accessMode = "NATIVE";

    /** 链接接入：落地页地址 */
    @Column(length = 500)
    private String externalUrl;

    /** API 接入：对端接口地址（OPENAI 协议填 base url，CUSTOM 填完整 URL） */
    @Column(length = 500)
    private String apiBaseUrl;

    /** API 协议：OPENAI 走标准 /chat/completions，CUSTOM 走自定义 URL + Header */
    @Column(length = 16)
    private String apiProtocol;

    /** API 接入：对端模型名 */
    @Column(length = 120)
    private String apiModel;

    /** API 接入：自定义请求头 JSON（不含密钥） */
    @Column(columnDefinition = "TEXT")
    private String apiHeadersJson;

    /** API 接入：密钥密文引用（aes: 前缀），绝不落明文 */
    @Column(length = 1000)
    private String apiKeyRef;

    @Column(length = 40)
    private String tenantId = "t-1";

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}

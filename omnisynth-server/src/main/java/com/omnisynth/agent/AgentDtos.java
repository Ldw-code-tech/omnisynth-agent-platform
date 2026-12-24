package com.omnisynth.agent;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

/**
 * 智能体接口的请求与响应模型。
 */
public final class AgentDtos {

    private AgentDtos() {
    }

    /** 智能体视图：字段与前端 Agent 类型保持一致 */
    public record AgentView(
            String id,
            String name,
            String domain,
            String group,
            String form,
            /** 业务分类：通用智能体 / 专业智能体 */
            String agentType,
            String owner,
            String priority,
            String status,
            String version,
            String description,
            boolean hitl,
            long calls,
            double successRate,
            double satisfaction,
            String updatedAt,
            List<Map<String, Object>> inputs,
            List<String> capabilities,
            String workflowId,
            List<String> visibleTo,
            List<String> usageScopes,
            List<String> manageScopes,
            String prompt,
            String modelId,
            List<String> tools,
            List<String> knowledgeIds,
            /** 智能体头像 data URI，空时前端按形态渲染默认图标 */
            String avatar,
            boolean favorite,
            /** 接入方式：NATIVE 平台创建 / LINK 链接接入 / API API 接入 */
            String accessMode,
            /** 链接接入落地页地址 */
            String externalUrl,
            /** API 接入地址 */
            String apiBaseUrl,
            /** API 协议：OPENAI / CUSTOM */
            String apiProtocol,
            /** API 接入对端模型名 */
            String apiModel,
            /** 自定义请求头 JSON（不含密钥） */
            String apiHeaders,
            /** 是否已配置 API 密钥；密钥本身永不下发 */
            boolean apiKeyConfigured,
            /** 生成参数：为空表示走平台默认值 */
            Double temperature,
            Double topP,
            Integer maxTokens,
            Double frequencyPenalty
    ) {
    }

    /** 新建或更新智能体请求；字段均可省略，服务端按默认值补齐 */
    public record AgentRequest(
            @NotBlank @Size(max = 120) String name,
            @Size(max = 80) String domain,
            @Size(max = 80) String group,
            @Size(max = 30) String form,
            /** 业务分类：通用智能体 / 专业智能体，留空时由后端按业务域推断 */
            @Size(max = 16) String agentType,
            @Size(max = 40) String owner,
            @Size(max = 4) String priority,
            @Size(max = 500) String description,
            Boolean hitl,
            @Size(max = 64) String workflowId,
            List<Map<String, Object>> inputs,
            List<String> capabilities,
            List<String> visibleTo,
            List<String> usageScopes,
            List<String> manageScopes,
            String prompt,
            @Size(max = 120) String modelId,
            List<String> tools,
            List<String> knowledgeIds,
            /** 智能体头像 data URI；null 表示不修改，空串表示清除 */
            @Size(max = 300000) String avatar,
            /** 接入方式：NATIVE（默认）/ LINK / API */
            @Size(max = 16) String accessMode,
            /** 链接接入：落地页地址 */
            @Size(max = 500) String externalUrl,
            /** API 接入：接口地址 */
            @Size(max = 500) String apiBaseUrl,
            /** API 协议：OPENAI / CUSTOM */
            @Size(max = 16) String apiProtocol,
            /** API 接入：对端模型名 */
            @Size(max = 120) String apiModel,
            /** API 接入：自定义请求头 JSON（不含密钥） */
            String apiHeaders,
            /** API 接入：密钥明文；null 表示不修改，空串表示清除 */
            @Size(max = 500) String apiKey,
            /** 保存时指定的版本号（受控，v主.次）；留空则由后端自动递增 */
            @Size(max = 16) String version,
            /** 生成参数：null 表示本次不修改 */
            @DecimalMin("0.0") @DecimalMax("2.0") Double temperature,
            @DecimalMin("0.0") @DecimalMax("1.0") Double topP,
            @Min(1) @Max(32768) Integer maxTokens,
            @DecimalMin("-2.0") @DecimalMax("2.0") Double frequencyPenalty
    ) {
    }

    /** 仅更新头像请求；空串表示清除头像 */
    public record AvatarRequest(@Size(max = 300000) String avatar) {
    }

    /** 对话创建：一条消息 */
    public record DialogueMessage(String role, String content) {
    }

    /** 对话创建请求：指定平台已接入的模型与多轮对话 */
    public record DialogueRequest(String modelId, List<DialogueMessage> messages,
                                  /** 附件文本片段（图片/文档/语音已在前端转文字或抽取），为空则忽略 */
                                  List<DialogueAttachment> attachments) {

        /** 兼容旧调用：仅传模型与对话 */
        public DialogueRequest(String modelId, List<DialogueMessage> messages) {
            this(modelId, messages, null);
        }
    }

    /** 对话附件：名称 + 已抽取的文本内容，随本轮问题一并送入模型 */
    public record DialogueAttachment(String name, String text) {
    }

    /** 模型理解后生成的智能体草稿 */
    public record DialogueDraft(
            String name,
            String domain,
            String group,
            String form,
            /** 业务分类：通用智能体 / 专业智能体，留空时由后端按业务域推断 */
            String agentType,
            String priority,
            String description,
            String prompt,
            List<String> capabilities,
            List<String> tools,
            Boolean hitl
    ) {
    }

    /** 对话结果：自然语言回复 + 可选草稿 */
    public record DialogueResult(String reply, boolean ready, DialogueDraft draft, String modelId) {
    }

    /** 列表统计 */
    public record StatsView(long total, long online, long gray, long pending, long draft) {
    }

    /** 版本链条目 */
    public record VersionItem(String version, String savedAt, String operator, String note) {
    }

    /** 版本快照：工作台配置全文 */
    public record VersionSnapshot(String version, String savedAt, String operator, String note,
                                  Map<String, Object> config) {
    }

    /** 版本对比：配置字段级差异 */
    public record VersionDiff(String left, String right, List<String> changedFields,
                              Map<String, Object> leftConfig, Map<String, Object> rightConfig,
                              String summary) {
    }
}

package com.omnisynth.mcp;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotBlank;

import java.util.List;

/**
 * MCP Server 构建器对外 DTO。
 *
 * <p>把 mcp-builder 技能的方法论产品化：项目保存工具定义，
 * 评审按最佳实践打分，代码生成输出可直接运行的脚手架，
 * 评估集输出符合技能 Phase 4 格式的 XML。</p>
 */
public final class McpBuilderDtos {

    private McpBuilderDtos() {
    }

    /**
     * 单个工具定义。inputSchema / outputSchema 使用 JSON Schema（Draft 2020-12），
     * annotations 对应 MCP ToolAnnotations，exampleJson 用于评估题与文档生成。
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ToolDefinition(
            String name,
            String title,
            String description,
            String inputSchema,
            String outputSchema,
            String exampleJson,
            Boolean readOnly,
            Boolean destructive,
            Boolean idempotent,
            Boolean openWorld,
            Boolean paginated
    ) {
    }

    /** 新建 / 更新项目 */
    public record ProjectRequest(
            @NotBlank(message = "项目名称不能为空") String name,
            String serverName,
            @NotBlank(message = "语言模板不能为空") String language,
            String transport,
            String description,
            List<ToolDefinition> tools
    ) {
    }

    /** 项目视图 */
    public record ProjectView(
            String id,
            String name,
            String serverName,
            String language,
            String transport,
            String description,
            List<ToolDefinition> tools,
            String status,
            String registeredServiceId,
            String owner,
            String createdAt,
            String updatedAt
    ) {
    }

    /** 评审问题：level 取 错误 / 警告 / 提示 */
    public record ReviewIssue(
            String level,
            String code,
            String tool,
            String message,
            String suggestion
    ) {
    }

    /** 评审结果：score 满分 100，无错误且分数达标才允许注册 */
    public record ReviewResult(
            String projectId,
            int score,
            boolean passed,
            List<ReviewIssue> issues
    ) {
    }

    /** 生成的可下载文件 */
    public record GeneratedFile(
            String path,
            String content
    ) {
    }

    /** 代码生成结果 */
    public record GenerateResult(
            String projectId,
            String language,
            String transport,
            List<GeneratedFile> files
    ) {
    }

    /** 评估题：answer 为待验证答案，需通过只读调用确认后填写 */
    public record EvaluationPair(
            String question,
            String answer
    ) {
    }

    /** 评估集结果，xml 直接可下载 */
    public record EvaluationResult(
            String projectId,
            String xml,
            List<EvaluationPair> pairs,
            String notice
    ) {
    }

    /** 注册到网关时必须提供真实端点，禁止使用模拟端点 */
    public record RegisterGatewayRequest(
            @NotBlank(message = "服务端端点不能为空") String endpoint,
            String auth,
            String secretRef
    ) {
    }

    /** 一键注册到网关的结果 */
    public record RegisterResult(
            String serviceId,
            String serviceName,
            int toolCount
    ) {
    }
}

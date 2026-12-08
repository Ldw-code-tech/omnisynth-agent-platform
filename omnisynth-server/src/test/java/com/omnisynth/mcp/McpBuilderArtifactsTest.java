package com.omnisynth.mcp;

import com.omnisynth.mcp.McpBuilderDtos.EvaluationResult;
import com.omnisynth.mcp.McpBuilderDtos.GenerateResult;
import com.omnisynth.mcp.McpBuilderDtos.GeneratedFile;
import com.omnisynth.mcp.McpBuilderDtos.ReviewResult;
import com.omnisynth.mcp.McpBuilderDtos.ToolDefinition;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 构建器纯逻辑测试：评审规则、双模板生成、评估集格式。 */
class McpBuilderArtifactsTest {

    private static final String INPUT_SCHEMA = """
            {
              "type": "object",
              "properties": {
                "query": {"type": "string", "description": "检索关键词", "minLength": 1, "maxLength": 100},
                "limit": {"type": "integer", "description": "返回条数", "minimum": 1, "maximum": 100},
                "offset": {"type": "integer", "description": "分页偏移", "minimum": 0, "maximum": 10000}
              },
              "required": ["query"]
            }
            """;

    private static final String OUTPUT_SCHEMA = """
            {
              "type": "object",
              "properties": {
                "total": {"type": "integer", "description": "命中总数"},
                "items": {"type": "array", "description": "记录列表", "items": {"type": "object",
                  "properties": {"id": {"type": "string", "description": "记录 ID"}}}}
              },
              "required": ["total", "items"]
            }
            """;

    private static ToolDefinition goodTool() {
        return new ToolDefinition(
                "meeting_list_records",
                "查询会议记录",
                "按关键词检索会议记录，支持分页。Args: query 关键词，limit/offset 分页。"
                        + "Returns: total 与 items 列表。Error Handling: 超时返回可操作提示，限流返回 429。",
                INPUT_SCHEMA,
                OUTPUT_SCHEMA,
                "{\"query\":\"周报\",\"limit\":10,\"offset\":0}",
                true, false, true, true, true);
    }

    @Test
    void reviewPassesWellDesignedTool() {
        ReviewResult result = McpBuilderArtifacts.review(
                "p-1", "meeting-mcp-server", "TypeScript", List.of(goodTool()));
        assertTrue(result.passed(), "设计良好的工具应通过评审，实际分数：" + result.score());
        assertTrue(result.score() >= 90);
        assertTrue(result.issues().isEmpty());
    }

    @Test
    void reviewRejectsMissingAnnotationsAndSchema() {
        ToolDefinition broken = new ToolDefinition(
                "BadName", "差工具", "太短",
                "{}", null, null, null, null, null, null, false);
        ReviewResult result = McpBuilderArtifacts.review(
                "p-2", "", "TypeScript", List.of(broken));
        assertFalse(result.passed());
        assertTrue(result.score() < 70);
        assertTrue(result.issues().stream().anyMatch(i -> "错误".equals(i.level())));
        assertTrue(result.issues().stream().anyMatch(i -> "TOOL_NAME".equals(i.code())));
        assertTrue(result.issues().stream().anyMatch(i -> "ANNOTATIONS_INCOMPLETE".equals(i.code())));
    }

    @Test
    void reviewRejectsEmptyProject() {
        ReviewResult result = McpBuilderArtifacts.review("p-3", "demo-mcp-server", "TypeScript", List.of());
        assertFalse(result.passed());
        assertTrue(result.issues().stream().anyMatch(i -> "NO_TOOLS".equals(i.code())));
    }

    @Test
    void generatesRunnableTypeScriptScaffold() {
        GenerateResult result = new GenerateResult("p-4", "TypeScript", "stdio",
                McpBuilderCodegen.generate("TypeScript", "会议服务", "meeting-mcp-server",
                        "stdio", "会议 MCP Server", List.of(goodTool())));
        assertTrue(result.files().size() >= 7);
        String tools = content(result, "src/tools.ts");
        assertTrue(tools.contains("server.registerTool("));
        assertTrue(tools.contains("meeting_list_records"));
        assertTrue(tools.contains("structuredContent: data"));
        assertTrue(tools.contains("readOnlyHint: true"));
        assertTrue(tools.contains("destructiveHint: false"));
        String schemas = content(result, "src/schemas.ts");
        assertTrue(schemas.contains("z.object({"));
        assertTrue(schemas.contains(".describe("));
        String index = content(result, "src/index.ts");
        assertTrue(index.contains("StdioServerTransport"));
    }

    @Test
    void generatesRunnablePythonScaffold() {
        GenerateResult result = new GenerateResult("p-5", "Python", "Streamable HTTP",
                McpBuilderCodegen.generate("Python", "会议服务", "meeting_mcp",
                        "Streamable HTTP", "会议 MCP Server", List.of(goodTool())));
        String tools = content(result, "tools.py");
        assertTrue(tools.contains("@mcp.tool("));
        assertTrue(tools.contains("async def meeting_list_records("));
        assertTrue(tools.contains("readOnlyHint"));
        assertTrue(tools.contains("model_dump()"));
        String schemas = content(result, "schemas.py");
        assertTrue(schemas.contains("class MeetingListRecordsInput(BaseModel):"));
        assertTrue(schemas.contains("Field("));
        assertTrue(content(result, "server.py").contains("streamable_http"));
    }

    @Test
    void evaluationHasTenReadOnlyQuestions() {
        EvaluationResult result = McpBuilderArtifacts.evaluation(
                "p-6", "meeting-mcp-server", List.of(goodTool()));
        assertEquals(10, result.pairs().size());
        assertTrue(result.xml().startsWith("<?xml"));
        assertTrue(result.xml().contains("<evaluation>"));
        assertEquals(10, result.xml().split("<qa_pair>", -1).length - 1);
        assertTrue(result.pairs().stream().allMatch(
                p -> "TODO_VERIFY_WITH_READONLY_CALL".equals(p.answer())));
        assertTrue(result.notice().contains("只读"));
    }

    @Test
    void evaluationRequiresTools() {
        assertThrows(IllegalArgumentException.class,
                () -> McpBuilderArtifacts.evaluation("p-7", "demo-mcp-server", List.of()));
    }

    @Test
    void zodConversionHandlesRequiredAndOptional() {
        String zod = McpBuilderArtifacts.toZod(McpBuilderArtifacts.parse(INPUT_SCHEMA));
        assertTrue(zod.contains("query: z.string().min(1).max(100).describe("));
        assertTrue(zod.contains("limit: z.number().int().min(1).max(100)"));
        assertTrue(zod.contains("offset: z.number().int().min(0).max(10000)"));
    }

    private static String content(GenerateResult result, String path) {
        return result.files().stream()
                .filter(file -> file.path().equals(path))
                .findFirst()
                .map(GeneratedFile::content)
                .orElseThrow(() -> new AssertionError("生成结果缺少文件：" + path));
    }
}

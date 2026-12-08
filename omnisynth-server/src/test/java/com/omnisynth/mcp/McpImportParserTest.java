package com.omnisynth.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.BizException;
import com.omnisynth.mcp.McpImportDtos.RepoContext;
import com.omnisynth.mcp.McpImportDtos.RepoFile;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 工具导入解析器测试：JSON 提取、启发式解析、URL 安全校验、文件筛选。 */
class McpImportParserTest {

    @Test
    void extractsJsonFromMarkdownFences() {
        String content = "以下是解析结果：\n```json\n{\"summary\":\"仓库摘要\",\"tools\":[]}\n```\n";
        String json = McpImportParser.extractJson(content);
        assertNotNull(json);
        assertTrue(json.contains("\"summary\""));
    }

    @Test
    void extractsJsonWithoutFences() {
        String json = McpImportParser.extractJson("说明文字 {\"a\":1,\"b\":{\"c\":2}} 尾部文字");
        assertEquals("{\"a\":1,\"b\":{\"c\":2}}", json);
    }

    @Test
    void returnsNullWhenNoJson() {
        assertNull(McpImportParser.extractJson("纯文本回复，没有 JSON"));
        assertNull(McpImportParser.extractJson(""));
        assertNull(McpImportParser.extractJson(null));
    }

    @Test
    void parsesLlmToolsWithDefaults() {
        McpImportParser.LlmParseResult result = McpImportParser.parseLlmJson("""
                {"summary":"企业微信机器人","service":{"name":"wecom-bot","endpoint":"https://api.example.com/mcp"},
                 "tools":[{"name":"send_text_message","description":"发送文本消息","method":"post",
                 "sample":{"content":"你好"},"inputSchema":{"type":"object"}}]}
                """);
        assertTrue(result.hasTools());
        assertEquals(1, result.tools().size());
        assertEquals("send_text_message", result.tools().get(0).name());
        // 小写 method 应规整为 POST
        assertEquals("POST", result.tools().get(0).method());
        assertEquals("wecom-bot", result.suggestedServiceName());
        assertEquals("https://api.example.com/mcp", result.suggestedEndpoint());
    }

    @Test
    void dropsInvalidToolNamesFromLlmResult() {
        McpImportParser.LlmParseResult result = McpImportParser.parseLlmJson("""
                {"summary":"","service":{},"tools":[
                  {"name":"Bad Name","description":"非法名"},
                  {"name":"2start","description":"数字开头"},
                  {"name":"ok_tool","description":"合法"}]}
                """);
        assertEquals(1, result.tools().size());
        assertEquals("ok_tool", result.tools().get(0).name());
    }

    @Test
    void heuristicParsesReadmeToolTable() {
        RepoContext context = new RepoContext("https://github.com/demo/mcp-demo", "github",
                "demo", "mcp-demo", "main", "", List.of(
                new RepoFile("README.md", """
                        # Demo MCP Server
                        ## Tools
                        | 工具 | 说明 |
                        | `send_text_message` | 发送文本消息到会话 |
                        | `query_todo` | 查询待办事项列表 |
                        服务地址：https://api.demo.com/mcp。
                        """)));
        McpImportParser.LlmParseResult result = McpImportParser.heuristicParse(context);
        assertTrue(result.hasTools());
        assertEquals(2, result.tools().size());
        assertEquals("send_text_message", result.tools().get(0).name());
        assertTrue(result.tools().get(0).description().contains("发送文本消息"));
        assertEquals("https://api.demo.com/mcp", result.suggestedEndpoint());
    }

    @Test
    void heuristicParsesReadmeListItems() {
        RepoContext context = new RepoContext("https://gitee.com/demo/repo", "gitee",
                "demo", "repo", "master", "", List.of(
                new RepoFile("README.md", """
                        ### 可用工具
                        - `create_task`：创建一条新任务
                        - `list_tasks` — 列出全部任务
                        """)));
        McpImportParser.LlmParseResult result = McpImportParser.heuristicParse(context);
        assertEquals(2, result.tools().size());
        assertEquals("create_task", result.tools().get(0).name());
    }

    @Test
    void heuristicParsesCodeRegistration() {
        RepoContext context = new RepoContext("https://github.com/demo/code", "github",
                "demo", "code", "main", "", List.of(
                new RepoFile("src/server.ts", """
                        server.registerTool("export_report", () => {});
                        @mcp.tool
                        def another_tool(): ...
                        """)));
        McpImportParser.LlmParseResult result = McpImportParser.heuristicParse(context);
        assertTrue(result.hasTools());
        assertEquals(List.of("export_report", "another_tool"),
                result.tools().stream().map(McpImportDtos.CandidateTool::name).toList());
    }

    @Test
    void heuristicIgnoresExampleAndLocalhostEndpoints() {
        RepoContext context = new RepoContext("https://github.com/demo/urls", "github",
                "demo", "urls", "main", "", List.of(
                new RepoFile("README.md", """
                        访问 https://example.com/mcp 或 http://localhost:3000 了解更多
                        """)));
        McpImportParser.LlmParseResult result = McpImportParser.heuristicParse(context);
        assertNull(result.suggestedEndpoint());
    }

    @Test
    void rejectsMockAndPrivateRepoUrls() {
        assertThrows(BizException.class, () -> McpImportParser.validateRepoUrl("mock://demo"));
        assertThrows(BizException.class, () -> McpImportParser.validateRepoUrl("http://127.0.0.1/repo"));
        assertThrows(BizException.class, () -> McpImportParser.validateRepoUrl("http://localhost/repo"));
        assertThrows(BizException.class, () -> McpImportParser.validateRepoUrl("http://192.168.1.10/repo"));
        assertThrows(BizException.class, () -> McpImportParser.validateRepoUrl("http://172.16.0.5/repo"));
        assertThrows(BizException.class, () -> McpImportParser.validateRepoUrl(""));
        McpImportParser.validateRepoUrl("https://github.com/demo/repo");
        McpImportParser.validateRepoUrl("https://gitee.com/demo/repo");
    }

    @Test
    void normalizeEndpointTrimsTrailingPunctuation() {
        assertEquals("https://api.demo.com/mcp", McpImportParser.normalizeEndpoint("https://api.demo.com/mcp。"));
        assertEquals("https://api.demo.com/mcp", McpImportParser.normalizeEndpoint("https://api.demo.com/mcp)"));
        assertNull(McpImportParser.normalizeEndpoint("mock://demo"));
        assertNull(McpImportParser.normalizeEndpoint("ftp://api.demo.com"));
    }

    @Test
    void selectFilesPicksKeyAndToolSources() throws Exception {
        McpRepoFetcher fetcher = new McpRepoFetcher(new ObjectMapper());
        List<String> paths = List.of(
                "README.md", "package.json", "src/index.ts", "src/tools/schedule.ts",
                "assets/logo.png", "docs/guide.md", "src/handler/user.ts");
        List<String> selected = fetcher.selectFiles(paths);
        assertTrue(selected.contains("README.md"));
        assertTrue(selected.contains("package.json"));
        assertTrue(selected.contains("src/tools/schedule.ts"));
        // 代码文件兜底纳入
        assertTrue(selected.contains("src/index.ts"));
        assertFalse(selected.contains("assets/logo.png"));
        // 文件数上限
        assertTrue(selected.size() <= 12);
    }
}

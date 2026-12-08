package com.omnisynth.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.omnisynth.mcp.McpBuilderDtos.GeneratedFile;
import com.omnisynth.mcp.McpBuilderDtos.ToolDefinition;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * MCP Server 脚手架代码生成。
 *
 * <p>生成的代码遵循 mcp-builder 技能的官方 SDK 用法：
 * TypeScript 使用 McpServer.registerTool + Zod + structuredContent，
 * Python 使用 FastMCP + Pydantic + Annotated 注解。
 * 工具实现通过配置化的 API Base URL 发起真实 HTTP 调用，不含 mock 数据。</p>
 */
public final class McpBuilderCodegen {

    private McpBuilderCodegen() {
    }

    public static List<GeneratedFile> generate(String language, String name, String serverName,
                                               String transport, String description,
                                               List<ToolDefinition> tools) {
        return "Python".equals(language)
                ? python(name, serverName, transport, description, tools)
                : typeScript(name, serverName, transport, description, tools);
    }

    /* ============================================================
     * TypeScript + 官方 MCP SDK
     * ============================================================ */

    private static List<GeneratedFile> typeScript(String name, String serverName, String transport,
                                                  String description, List<ToolDefinition> tools) {
        List<GeneratedFile> files = new ArrayList<>();
        Map<String, String> vars = new HashMap<>();
        vars.put("SERVER", serverName);
        vars.put("NAME", name);
        vars.put("DESC", plain(description));
        vars.put("TRANSPORT", transport);

        files.add(new GeneratedFile("package.json", tpl("""
                {
                  "name": "__SERVER__",
                  "version": "1.0.0",
                  "description": "__DESC__",
                  "type": "module",
                  "scripts": {
                    "build": "tsc",
                    "start": "node dist/index.js",
                    "dev": "tsx src/index.ts",
                    "inspector": "npx @modelcontextprotocol/inspector node dist/index.js"
                  },
                  "dependencies": {
                    "@modelcontextprotocol/sdk": "^1.0.0",
                    "zod": "^3.23.0",
                    "express": "^4.21.0"
                  },
                  "devDependencies": {
                    "typescript": "^5.6.0",
                    "@types/node": "^22.0.0",
                    "@types/express": "^4.17.0",
                    "tsx": "^4.19.0"
                  }
                }
                """, vars)));

        files.add(new GeneratedFile("tsconfig.json", """
                {
                  "compilerOptions": {
                    "target": "ES2022",
                    "module": "NodeNext",
                    "moduleResolution": "NodeNext",
                    "rootDir": "src",
                    "outDir": "dist",
                    "strict": true,
                    "esModuleInterop": true,
                    "skipLibCheck": true
                  },
                  "include": ["src"]
                }
                """));

        files.add(new GeneratedFile(".env.example", """
                # 真实业务 API 根地址；工具请求将发往 {BASE_URL}/tools/{toolName}
                MCP_API_BASE_URL=https://api.example.com
                # 可选：Bearer Token，凭证只通过环境变量注入，不写入代码或数据库
                MCP_API_TOKEN=
                # Streamable HTTP 传输时监听端口
                PORT=3000
                """));

        files.add(new GeneratedFile("src/schemas.ts", tsSchemas(tools)));
        files.add(new GeneratedFile("src/api-client.ts", TS_API_CLIENT));
        files.add(new GeneratedFile("src/tools.ts", tsTools(tools)));
        files.add(new GeneratedFile("src/index.ts", tsIndex(serverName, transport)));
        files.add(new GeneratedFile("README.md", readme(serverName, description, transport, tools, true)));
        return files;
    }

    private static String tsSchemas(List<ToolDefinition> tools) {
        StringBuilder out = new StringBuilder();
        out.append("import { z } from 'zod';\n\n");
        out.append("// 由平台依据工具定义生成：输入/输出 Schema 同时用于校验与结构化输出。\n");
        for (ToolDefinition tool : tools) {
            String constant = McpBuilderArtifacts.constantName(tool.name());
            JsonNode input = McpBuilderArtifacts.parse(tool.inputSchema());
            JsonNode output = McpBuilderArtifacts.parse(tool.outputSchema());
            out.append("export const ").append(constant).append("InputSchema = ")
                    .append(McpBuilderArtifacts.toZod(input)).append(".strict();\n");
            out.append("export type ").append(constant).append("Input = z.infer<typeof ")
                    .append(constant).append("InputSchema>;\n\n");
            out.append("export const ").append(constant).append("OutputSchema = ")
                    .append(McpBuilderArtifacts.toZod(output)).append(";\n");
            out.append("export type ").append(constant).append("Output = z.infer<typeof ")
                    .append(constant).append("OutputSchema>;\n\n");
        }
        return out.toString();
    }

    private static String tsTools(List<ToolDefinition> tools) {
        StringBuilder out = new StringBuilder();
        out.append("import type { McpServer } from '@modelcontextprotocol/sdk/server/mcp.js';\n");
        out.append("import { callToolApi, handleApiError } from './api-client.js';\n");
        for (ToolDefinition tool : tools) {
            String constant = McpBuilderArtifacts.constantName(tool.name());
            out.append("import { ").append(constant).append("InputSchema, ").append(constant)
                    .append("OutputSchema } from './schemas.js';\n");
            out.append("import type { ").append(constant).append("Output } from './schemas.js';\n");
        }
        out.append("\n// 所有工具统一注册入口：每段代码都带标题、描述、双向 Schema 与 annotations。\n");
        out.append("export function registerTools(server: McpServer): void {\n");
        for (ToolDefinition tool : tools) {
            String constant = McpBuilderArtifacts.constantName(tool.name());
            out.append("  server.registerTool(\n");
            out.append("    ").append(q(tool.name())).append(",\n");
            out.append("    {\n");
            out.append("      title: ").append(q(plain(tool.title()))).append(",\n");
            out.append("      description: `").append(escapeTemplate(plain(tool.description()))).append("`,\n");
            out.append("      inputSchema: ").append(constant).append("InputSchema,\n");
            out.append("      outputSchema: ").append(constant).append("OutputSchema,\n");
            out.append("      annotations: {\n");
            out.append("        readOnlyHint: ").append(bool(tool.readOnly(), true)).append(",\n");
            out.append("        destructiveHint: ").append(bool(tool.destructive(), false)).append(",\n");
            out.append("        idempotentHint: ").append(bool(tool.idempotent(), true)).append(",\n");
            out.append("        openWorldHint: ").append(bool(tool.openWorld(), true)).append("\n");
            out.append("      }\n");
            out.append("    },\n");
            out.append("    async (params) => {\n");
            out.append("      try {\n");
            out.append("        // Zod 已完成入参校验；这里发起真实业务调用\n");
            out.append("        const data = await callToolApi<").append(constant).append("Output>(")
                    .append(q(tool.name())).append(", params as unknown as Record<string, unknown>);\n");
            out.append("        return {\n");
            out.append("          content: [{ type: 'text', text: JSON.stringify(data, null, 2) }],\n");
            out.append("          structuredContent: data\n");
            out.append("        };\n");
            out.append("      } catch (error) {\n");
            out.append("        return {\n");
            out.append("          content: [{ type: 'text', text: handleApiError(error) }],\n");
            out.append("          isError: true\n");
            out.append("        };\n");
            out.append("      }\n");
            out.append("    }\n");
            out.append("  );\n\n");
        }
        out.append("}\n");
        return out.toString();
    }

    private static String tsIndex(String serverName, String transport) {
        String header = """
                import { McpServer } from '@modelcontextprotocol/sdk/server/mcp.js';
                import { registerTools } from './tools.js';

                // 单一 server 实例，便于 Inspector 与测试复用
                export function createServer(): McpServer {
                  const server = new McpServer({
                    name: '__SERVER__',
                    version: '1.0.0'
                  });
                  registerTools(server);
                  return server;
                }
                """;
        String body;
        if ("Streamable HTTP".equals(transport)) {
            body = """
                    import express from 'express';
                    import { StreamableHTTPServerTransport } from '@modelcontextprotocol/sdk/server/streamableHttp.js';

                    async function main(): Promise<void> {
                      if (!process.env.MCP_API_BASE_URL) {
                        console.error('ERROR: MCP_API_BASE_URL environment variable is required');
                        process.exit(1);
                      }
                      const app = express();
                      app.use(express.json());
                      app.post('/mcp', async (req, res) => {
                        // 无状态 JSON 模式：每个请求新建 transport，便于水平扩展
                        const transport = new StreamableHTTPServerTransport({
                          sessionIdGenerator: undefined,
                          enableJsonResponse: true
                        });
                        res.on('close', () => { void transport.close(); });
                        const server = createServer();
                        await server.connect(transport);
                        await transport.handleRequest(req, res, req.body);
                      });
                      const port = parseInt(process.env.PORT || '3000', 10);
                      app.listen(port, () => console.error('__SERVER__ listening on http://localhost:' + port + '/mcp'));
                    }
                    """;
        } else {
            body = """
                    import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js';

                    async function main(): Promise<void> {
                      if (!process.env.MCP_API_BASE_URL) {
                        console.error('ERROR: MCP_API_BASE_URL environment variable is required');
                        process.exit(1);
                      }
                      const transport = new StdioServerTransport();
                      await createServer().connect(transport);
                      console.error('__SERVER__ running via stdio');
                    }
                    """;
        }
        String tail = """
                main().catch((error) => {
                  console.error('Server error:', error);
                  process.exit(1);
                });
                """;
        Map<String, String> vars = new HashMap<>();
        vars.put("SERVER", serverName);
        return tpl(header + "\n" + body + "\n" + tail, vars);
    }

    private static final String TS_API_CLIENT = """
            // 统一 API 客户端：鉴权、错误口径与超时集中处理，所有工具复用
            // 使用 Node 18+ 内置 fetch 与 AbortSignal.timeout，无需额外依赖
            export class ApiError extends Error {
              constructor(message: string, readonly status?: number) {
                super(message);
                this.name = 'ApiError';
              }
            }

            export function handleApiError(error: unknown): string {
              if (error instanceof ApiError) {
                return error.status === 429
                  ? 'Error: Rate limit exceeded. Please retry later.'
                  : `Error: ${error.message}`;
              }
              return `Error: Unexpected failure - ${error instanceof Error ? error.message : String(error)}`;
            }

            export async function callToolApi<T>(tool: string,
                                                  params: Record<string, unknown>): Promise<T> {
              const base = process.env.MCP_API_BASE_URL;
              if (!base) {
                throw new ApiError('MCP_API_BASE_URL is not configured');
              }
              const headers: Record<string, string> = { 'Content-Type': 'application/json' };
              if (process.env.MCP_API_TOKEN) {
                headers['Authorization'] = `Bearer ${process.env.MCP_API_TOKEN}`;
              }
              const url = `${base.replace(/\\/$/, '')}/tools/${encodeURIComponent(tool)}`;
              const response = await fetch(url, {
                method: 'POST',
                headers,
                body: JSON.stringify(params),
                signal: AbortSignal.timeout(20000)
              });
              if (response.status === 429) {
                throw new ApiError('Rate limit exceeded', 429);
              }
              if (!response.ok) {
                throw new ApiError(`API request failed with status ${response.status}`, response.status);
              }
              return await response.json() as T;
            }
            """;

    /* ============================================================
     * Python + FastMCP
     * ============================================================ */

    private static List<GeneratedFile> python(String name, String serverName, String transport,
                                              String description, List<ToolDefinition> tools) {
        List<GeneratedFile> files = new ArrayList<>();
        Map<String, String> vars = new HashMap<>();
        vars.put("SERVER", serverName);
        vars.put("NAME", name);
        vars.put("DESC", plain(description));
        vars.put("TRANSPORT", transport);

        files.add(new GeneratedFile("pyproject.toml", tpl("""
                [project]
                name = "__SERVER__"
                version = "1.0.0"
                description = "__DESC__"
                requires-python = ">=3.11"
                dependencies = [
                    "mcp>=1.0.0",
                    "httpx>=0.27.0",
                    "pydantic>=2.0.0"
                ]

                [project.optional-dependencies]
                dev = ["pytest>=8.0.0", "ruff>=0.6.0"]

                [build-system]
                requires = ["setuptools>=68"]
                build-backend = "setuptools.build_meta"
                """, vars)));

        files.add(new GeneratedFile(".env.example", """
                # 真实业务 API 根地址；工具请求将发往 {BASE_URL}/tools/{toolName}
                MCP_API_BASE_URL=https://api.example.com
                # 可选：Bearer Token，凭证只通过环境变量注入，不写入代码或数据库
                MCP_API_TOKEN=
                # Streamable HTTP 传输时监听端口
                PORT=8000
                """));

        files.add(new GeneratedFile("schemas.py", pySchemas(tools)));
        files.add(new GeneratedFile("api_client.py", PY_API_CLIENT));
        files.add(new GeneratedFile("tools.py", pyTools(tools)));
        files.add(new GeneratedFile("server.py", pyServer(serverName, transport)));
        files.add(new GeneratedFile("README.md", readme(serverName, description, transport, tools, false)));
        return files;
    }

    private static String pySchemas(List<ToolDefinition> tools) {
        StringBuilder out = new StringBuilder();
        out.append("\"\"\"由平台依据工具定义生成：Pydantic 模型同时用于校验与结构化输出。\"\"\"\n");
        out.append("from typing import Any, Optional\n\n");
        out.append("from pydantic import BaseModel, Field\n\n");
        for (ToolDefinition tool : tools) {
            String cls = McpBuilderArtifacts.constantName(tool.name());
            JsonNode input = McpBuilderArtifacts.parse(tool.inputSchema());
            JsonNode output = McpBuilderArtifacts.parse(tool.outputSchema());
            out.append("class ").append(cls).append("Input(BaseModel):\n")
                    .append(McpBuilderArtifacts.toPydanticFields(input)).append("\n\n");
            out.append("class ").append(cls).append("Output(BaseModel):\n")
                    .append(McpBuilderArtifacts.toPydanticFields(output)).append("\n\n");
        }
        return out.toString();
    }

    private static String pyTools(List<ToolDefinition> tools) {
        StringBuilder out = new StringBuilder();
        out.append("\"\"\"工具注册入口：FastMCP + Pydantic + annotations。\"\"\"\n");
        out.append("from typing import Any\n\n");
        out.append("from mcp.server.fastmcp import FastMCP\n\n");
        out.append("from api_client import call_tool_api, handle_api_error\n");
        for (ToolDefinition tool : tools) {
            String cls = McpBuilderArtifacts.constantName(tool.name());
            out.append("from schemas import ").append(cls).append("Input, ").append(cls).append("Output\n");
        }
        out.append("\n\ndef register_tools(mcp: FastMCP) -> None:\n");
        for (ToolDefinition tool : tools) {
            String cls = McpBuilderArtifacts.constantName(tool.name());
            out.append("    @mcp.tool(\n");
            out.append("        name=").append(q(tool.name())).append(",\n");
            out.append("        annotations={\n");
            out.append("            \"title\": ").append(q(plain(tool.title()))).append(",\n");
            out.append("            \"readOnlyHint\": ").append(pyBool(tool.readOnly(), true)).append(",\n");
            out.append("            \"destructiveHint\": ").append(pyBool(tool.destructive(), false)).append(",\n");
            out.append("            \"idempotentHint\": ").append(pyBool(tool.idempotent(), true)).append(",\n");
            out.append("            \"openWorldHint\": ").append(pyBool(tool.openWorld(), true)).append("\n");
            out.append("        }\n");
            out.append("    )\n");
            out.append("    async def ").append(tool.name()).append("(params: ").append(cls)
                    .append("Input) -> dict[str, Any]:\n");
            out.append("        \"\"\"").append(escapeDoc(plain(tool.description()))).append("\"\"\"\n");
            out.append("        try:\n");
            out.append("            data = await call_tool_api(").append(q(tool.name()))
                    .append(", params.model_dump(exclude_none=True))\n");
            out.append("            return ").append(cls).append("Output(**data).model_dump()\n");
            out.append("        except Exception as exc:  # noqa: BLE001 - 统一转换为可操作错误\n");
            out.append("            return {\"error\": handle_api_error(exc)}\n\n");
        }
        out.append("\n# 让装饰器生成的实现可被独立测试引用\n");
        out.append("__all__ = [\"register_tools\"]\n");
        return out.toString();
    }

    private static String pyServer(String serverName, String transport) {
        String run = "Streamable HTTP".equals(transport)
                ? "    mcp.run(transport=\"streamable_http\", port=int(os.getenv(\"PORT\", \"8000\")))"
                : "    mcp.run()  # 默认 stdio";
        return """
                \"\"\"__SERVER__ 的 MCP Server 入口。\"\"\"
                import os

                from mcp.server.fastmcp import FastMCP

                from tools import register_tools

                mcp = FastMCP("__SERVER__")
                register_tools(mcp)


                def main() -> None:
                __RUN__


                if __name__ == "__main__":
                    main()
                """
                .replace("__SERVER__", serverName)
                .replace("__RUN__", run);
    }

    private static final String PY_API_CLIENT = """
            \"\"\"统一 API 客户端：鉴权、错误口径与超时集中处理，所有工具复用。\"\"\"
            import os
            from typing import Any

            import httpx


            class ApiError(Exception):
                def __init__(self, message: str, status: int | None = None) -> None:
                    super().__init__(message)
                    self.status = status


            def handle_api_error(error: BaseException) -> str:
                if isinstance(error, ApiError):
                    if error.status == 429:
                        return "Error: Rate limit exceeded. Please retry later."
                    return f"Error: {error}"
                return f"Error: Unexpected failure - {type(error).__name__}: {error}"


            async def call_tool_api(tool: str, params: dict[str, Any]) -> dict[str, Any]:
                base = os.getenv("MCP_API_BASE_URL")
                if not base:
                    raise ApiError("MCP_API_BASE_URL is not configured")
                headers = {"Content-Type": "application/json"}
                token = os.getenv("MCP_API_TOKEN")
                if token:
                    headers["Authorization"] = f"Bearer {token}"
                url = f"{base.rstrip('/')}/tools/{tool}"
                async with httpx.AsyncClient(timeout=20.0) as client:
                    response = await client.post(url, json=params, headers=headers)
                if response.status_code == 429:
                    raise ApiError("Rate limit exceeded", 429)
                if response.is_error:
                    raise ApiError(f"API request failed with status {response.status_code}",
                                   response.status_code)
                return response.json()
            """;

    /* ============================================================
     * 通用工具
     * ============================================================ */

    private static String readme(String serverName, String description, String transport,
                                 List<ToolDefinition> tools, boolean ts) {
        StringBuilder out = new StringBuilder();
        out.append("# ").append(serverName).append("\n\n");
        out.append(plain(description)).append("\n\n");
        out.append("由平台 MCP Server 构建器生成，遵循 mcp-builder 技能的质量清单。\n\n");
        out.append("## 工具清单\n\n");
        for (ToolDefinition tool : tools) {
            out.append("- `").append(tool.name()).append("`：").append(plain(tool.title())).append("\n");
        }
        out.append("\n## 配置\n\n");
        out.append("复制 `.env.example` 为 `.env`，设置 `MCP_API_BASE_URL`（真实业务 API 根地址）。");
        out.append("工具会将请求 POST 到 `{BASE_URL}/tools/{toolName}`，响应需符合该工具的 outputSchema。\n");
        out.append("凭证只通过环境变量注入，不写入代码或数据库。\n\n");
        out.append("## 构建与调试\n\n");
        if (ts) {
            out.append("```bash\nnpm install\nnpm run build\nnpm run inspector\n```\n\n");
            out.append("stdio 用 `npm start` 启动；Streamable HTTP 用 `PORT=3000 npm start`，端点为 `/mcp`。\n\n");
        } else {
            out.append("```bash\npip install -e '.[dev]'\npython server.py\n```\n\n");
            out.append("stdio 为默认传输；Streamable HTTP 用 `PORT=8000 python server.py`，端点为 `/mcp`。\n\n");
        }
        out.append("## 评估集\n\n");
        out.append("同目录下的 `evaluation.xml` 含 10 条只读评估题；答案需在只读沙箱中实际调用后填写。\n");
        return out.toString();
    }

    /** 用 `__KEY__` 占位符替换，避免 String.format 与代码中的 `%` 冲突。 */
    private static String tpl(String text, Map<String, String> vars) {
        for (Map.Entry<String, String> entry : vars.entrySet()) {
            text = text.replace("__" + entry.getKey() + "__", entry.getValue());
        }
        return text;
    }

    private static String q(String value) {
        return "\"" + plain(value).replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "") + "\"";
    }

    private static String plain(String value) {
        return value == null ? "" : value.replace("\r", "");
    }

    private static String bool(Boolean value, boolean fallback) {
        return String.valueOf(value == null ? fallback : value);
    }

    private static String pyBool(Boolean value, boolean fallback) {
        return bool(value, fallback).equals("true") ? "True" : "False";
    }

    private static String escapeTemplate(String value) {
        return value.replace("\\", "\\\\").replace("`", "\\`").replace("${", "\\${");
    }

    private static String escapeDoc(String value) {
        return value.replace("\"\"\"", "'''").replace("\\", "\\\\");
    }
}

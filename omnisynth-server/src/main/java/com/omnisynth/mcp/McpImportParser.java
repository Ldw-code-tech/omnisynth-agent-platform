package com.omnisynth.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.omnisynth.common.BizException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 工具导入解析器（纯函数集合，便于单元测试）。
 *
 * <p>职责：</p>
 * <ul>
 *   <li>从大模型返回内容中提取结构化 JSON（容忍 markdown 代码块包裹）；</li>
 *   <li>大模型不可用或返回不规范时，按启发式规则从仓库文件中
 *       提取工具候选（README 工具清单、代码中的工具注册语句）；</li>
 *   <li>对候选工具做名称 / 方法等基础校验，保证入库数据干净。</li>
 * </ul>
 *
 * <p>解析降级链：大模型 JSON → 启发式提取 → 明确报错，
 * 全程不产生虚构数据，解不出时直接告知用户原因。</p>
 */
public final class McpImportParser {

    private McpImportParser() {
    }

    /** 工具名合法格式：字母数字下划线连字符，1~64 位 */
    private static final Pattern TOOL_NAME = Pattern.compile("^[a-zA-Z][a-zA-Z0-9_-]{0,63}$");

    /** Markdown 表格行：| 工具名 | 描述 | */
    private static final Pattern TABLE_ROW = Pattern.compile(
            "^\\s*\\|\\s*`?([a-zA-Z][a-zA-Z0-9_-]{1,63})`?\\s*\\|\\s*([^|]{2,120})\\|");

    /** 列表项：- `tool_name`：描述 */
    private static final Pattern LIST_ITEM = Pattern.compile(
            "^\\s*[-*]\\s*`([a-zA-Z][a-zA-Z0-9_-]{1,63})`\\s*[:：—\\-]\\s*(.{2,120})$");

    /** 代码注册语句：registerTool("name" / @mcp.tool("name" */
    private static final Pattern CODE_REGISTER = Pattern.compile(
            "(?:registerTool|register_tool)\\s*\\(\\s*[\"']([a-zA-Z][a-zA-Z0-9_-]{1,63})[\"']"
                    + "|@mcp\\.tool\\(\\s*[\"']([a-zA-Z][a-zA-Z0-9_-]{1,63})[\"']");

    /** 装饰器注册：@mcp.tool 紧跟 def 工具函数名（Python 场景） */
    private static final Pattern DECORATOR_TOOL = Pattern.compile(
            "@mcp\\.tool(?:\\(\\s*\\))?\\s*def\\s+([a-zA-Z][a-zA-Z0-9_-]{1,63})");

    /** README 中出现的第一个 http(s) 服务地址，作为默认端点建议 */
    private static final Pattern URL_HINT = Pattern.compile(
            "https?://[a-zA-Z0-9._-]+(?::\\d+)?(?:/[a-zA-Z0-9._/-]*)?");

    /**
     * 从大模型输出中提取 JSON 文本。
     *
     * <p>容忍 ```json 代码块、前后说明文字；找不到 JSON 结构时返回 null。</p>
     */
    public static String extractJson(String content) {
        if (content == null || content.isBlank()) {
            return null;
        }
        String text = content.trim();
        // 去掉 markdown 代码块围栏
        if (text.contains("```")) {
            Matcher matcher = Pattern.compile("```(?:json)?\\s*([\\s\\S]*?)```").matcher(text);
            if (matcher.find()) {
                text = matcher.group(1).trim();
            }
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        return text.substring(start, end + 1);
    }

    /**
     * 解析大模型返回的 JSON 为候选工具清单。
     *
     * @param json 大模型输出中提取的 JSON 文本
     * @return 解析结果；解析不出任何工具时返回空列表，由上层降级
     */
    public static LlmParseResult parseLlmJson(String json) {
        if (json == null || json.isBlank()) {
            return new LlmParseResult("", "", null, List.of());
        }
        try {
            JsonNode root = new com.fasterxml.jackson.databind.ObjectMapper().readTree(json);
            String summary = root.path("summary").asText("");
            JsonNode serviceNode = root.path("service");
            String serviceName = serviceNode.path("name").asText("");
            String endpoint = serviceNode.path("endpoint").asText("");
            String endpointNorm = normalizeEndpoint(endpoint);
            List<McpImportDtos.CandidateTool> tools = new ArrayList<>();
            JsonNode toolArray = root.path("tools");
            if (toolArray.isArray()) {
                for (JsonNode item : toolArray) {
                    McpImportDtos.CandidateTool tool = candidateOf(
                            item.path("name").asText(""),
                            item.path("description").asText(""),
                            item.path("method").asText("POST"),
                            item.path("sample").toString(),
                            item.path("inputSchema").isNull()
                                    || item.path("inputSchema").isMissingNode()
                                    ? "" : item.path("inputSchema").toString(),
                            "大模型解析");
                    if (tool != null) {
                        tools.add(tool);
                    }
                }
            }
            return new LlmParseResult(summary, serviceName, endpointNorm, tools);
        } catch (Exception e) {
            // 大模型输出不规范：交由上层降级为启发式解析
            return new LlmParseResult("", "", null, List.of());
        }
    }

    /**
     * 启发式解析：不依赖大模型，直接从仓库文件中提取工具候选。
     *
     * <p>规则：</p>
     * <ol>
     *   <li>README 中「Tools / 工具」章节下的表格行与列表项；</li>
     *   <li>代码文件中的工具注册语句；</li>
     *   <li>README 中第一个 http(s) 地址作为端点建议。</li>
     * </ol>
     */
    public static LlmParseResult heuristicParse(McpImportDtos.RepoContext context) {
        List<McpImportDtos.CandidateTool> tools = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        String readme = context.files().stream()
                .filter(f -> f.path().toLowerCase(Locale.ROOT).startsWith("readme"))
                .map(McpImportDtos.RepoFile::content)
                .reduce("", (a, b) -> a + "\n" + b);

        // 1) README 工具章节：表格行 + 列表项
        for (String line : readme.split("\n")) {
            if (seen.size() >= 30) {
                break;
            }
            Matcher table = TABLE_ROW.matcher(line);
            if (table.matches()) {
                addCandidate(tools, seen, table.group(1), cleanDesc(table.group(2)));
                continue;
            }
            Matcher list = LIST_ITEM.matcher(line);
            if (list.matches()) {
                addCandidate(tools, seen, list.group(1), cleanDesc(list.group(2)));
            }
        }

        // 2) 代码注册语句：提取工具名，描述用文件路径提示
        if (tools.isEmpty()) {
            for (McpImportDtos.RepoFile file : context.files()) {
                if (file.path().toLowerCase(Locale.ROOT).startsWith("readme")) {
                    continue;
                }
                Matcher matcher = CODE_REGISTER.matcher(file.content());
                while (matcher.find() && seen.size() < 30) {
                    String name = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
                    addCandidate(tools, seen, name, "源码注册的工具（见 " + file.path() + "）");
                }
                Matcher decorator = DECORATOR_TOOL.matcher(file.content());
                while (decorator.find() && seen.size() < 30) {
                    addCandidate(tools, seen, decorator.group(1),
                            "源码注册的工具（见 " + file.path() + "）");
                }
            }
        }

        // 3) 端点建议：README 中第一个非示例地址
        String endpoint = null;
        Matcher url = URL_HINT.matcher(readme);
        while (url.find()) {
            String candidate = url.group();
            if (candidate.contains("example.com") || candidate.contains("localhost")
                    || candidate.contains("127.0.0.1")) {
                continue;
            }
            endpoint = normalizeEndpoint(candidate);
            if (endpoint != null) {
                break;
            }
        }

        String summary = tools.isEmpty()
                ? "启发式解析未识别到工具定义，请补充仓库文档后重试"
                : "启发式解析识别到 " + tools.size() + " 个候选工具（来自 README 与源码注册语句）";
        return new LlmParseResult(summary, "", endpoint, tools);
    }

    /** 端点规整：仅接受 http/https，禁止 mock 端点 */
    public static String normalizeEndpoint(String endpoint) {
        if (endpoint == null || endpoint.isBlank()) {
            return null;
        }
        String trimmed = endpoint.trim();
        if (trimmed.startsWith("mock://") || !(trimmed.startsWith("http://") || trimmed.startsWith("https://"))) {
            return null;
        }
        // 去掉 README 中常见的收尾标点（含中文全角）
        return trimmed.replaceAll("[)\\]},.，。）』」]+$", "");
    }

    /** 候选工具构建与校验：名称 / 方法不合法的记录直接丢弃 */
    public static McpImportDtos.CandidateTool candidateOf(
            String name, String description, String method, String sample, String inputSchema, String source) {
        String trimmedName = name == null ? "" : name.trim();
        if (!TOOL_NAME.matcher(trimmedName).matches()) {
            return null;
        }
        String normalizedMethod = method == null || method.isBlank() ? "POST"
                : method.trim().toUpperCase(Locale.ROOT);
        if (!List.of("GET", "POST").contains(normalizedMethod)) {
            normalizedMethod = "POST";
        }
        String normalizedSample = sample == null || sample.isBlank() || "null".equals(sample) ? "{}" : sample;
        return new McpImportDtos.CandidateTool(
                trimmedName,
                description == null || description.isBlank() ? "导入工具：" + trimmedName
                        : description.trim(),
                normalizedMethod,
                normalizedSample,
                inputSchema,
                true,
                source);
    }

    /** 描述清理：去掉表格分隔符与多余空白 */
    private static String cleanDesc(String raw) {
        return raw == null ? "" : raw.replaceAll("\\s+", " ").replace("**", "").trim();
    }

    /** 去重追加候选 */
    private static void addCandidate(List<McpImportDtos.CandidateTool> tools,
                                     List<String> seen, String name, String desc) {
        String key = name.trim();
        if (key.isEmpty() || seen.contains(key)) {
            return;
        }
        McpImportDtos.CandidateTool tool = candidateOf(key, desc, "POST", "{}", "", "README/源码启发式解析");
        if (tool != null) {
            tools.add(tool);
            seen.add(key);
        }
    }

    /** 解析结果：摘要 + 建议服务名 + 建议端点 + 候选工具 */
    public record LlmParseResult(
            String summary,
            String suggestedServiceName,
            String suggestedEndpoint,
            List<McpImportDtos.CandidateTool> tools) {

        /** 是否解析出有效工具 */
        public boolean hasTools() {
            return tools != null && !tools.isEmpty();
        }
    }

    /** URL 安全校验：仅允许公网 http/https 仓库地址，拦截私网与回环 */
    public static void validateRepoUrl(String url) {
        if (url == null || url.isBlank()) {
            throw BizException.badRequest("仓库链接不能为空");
        }
        String trimmed = url.trim();
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            throw BizException.badRequest("仓库链接必须是 http:// 或 https:// 地址");
        }
        try {
            java.net.URI uri = java.net.URI.create(trimmed);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            if (host.isEmpty()) {
                throw BizException.badRequest("仓库链接缺少主机名：" + trimmed);
            }
            if (host.equals("localhost") || host.endsWith(".local") || host.endsWith(".internal")
                    || host.startsWith("127.") || host.startsWith("10.")
                    || host.startsWith("192.168.") || host.startsWith("169.254.")
                    || host.equals("0.0.0.0") || host.equals("[::1]") || host.equals("::1")) {
                throw BizException.badRequest("禁止访问内网 / 回环地址：" + host);
            }
            // 172.16.0.0/12 段校验
            if (host.startsWith("172.")) {
                try {
                    int second = Integer.parseInt(host.split("\\.")[1]);
                    if (second >= 16 && second <= 31) {
                        throw BizException.badRequest("禁止访问内网地址：" + host);
                    }
                } catch (NumberFormatException ignored) {
                    // 非数字段（如域名），放行
                }
            }
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw BizException.badRequest("仓库链接格式不合法：" + trimmed);
        }
    }
}

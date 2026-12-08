package com.omnisynth.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.mcp.McpBuilderDtos.EvaluationPair;
import com.omnisynth.mcp.McpBuilderDtos.EvaluationResult;
import com.omnisynth.mcp.McpBuilderDtos.ReviewIssue;
import com.omnisynth.mcp.McpBuilderDtos.ReviewResult;
import com.omnisynth.mcp.McpBuilderDtos.ToolDefinition;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * MCP Server 构建器的纯逻辑层：评审规则、Schema 转换与评估集生成。
 *
 * <p>不依赖 Spring 上下文，便于单元测试，也保证同一份工具定义
 * 在评审、代码生成、评估集三个环节得到一致的解读。</p>
 */
public final class McpBuilderArtifacts {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private McpBuilderArtifacts() {
    }

    /* ============================================================
     * Phase 3：评审（对照 mcp-builder 最佳实践）
     * ============================================================ */

    /** 按技能的质量清单打分：错误 -15、警告 -5、提示 -1，满分 100。 */
    public static ReviewResult review(String projectId, String serverName, String language,
                                      List<ToolDefinition> tools) {
        List<ReviewIssue> issues = new ArrayList<>();
        List<ToolDefinition> safeTools = tools == null ? List.of() : tools;
        String lang = language == null ? "" : language;
        String server = serverName == null ? "" : serverName.trim();

        // 规则 1：服务命名（技能的 naming conventions）
        if (server.isEmpty()) {
            add(issues, "错误", "SERVER_NAME_MISSING", null,
                    "服务名称为空", "按 `__service__-mcp-server`（TS）或 `__service___mcp`（Python）命名");
        } else if (!serverNamingOk(server, lang)) {
            add(issues, "警告", "SERVER_NAMING", null,
                    "服务名称未体现 MCP Server 身份：" + server,
                    "TypeScript 建议 `-mcp-server` 后缀，Python 建议 `_mcp` 后缀");
        }

        // 规则 2：至少有一个工具
        if (safeTools.isEmpty()) {
            add(issues, "错误", "NO_TOOLS", null,
                    "项目没有定义任何工具", "在工具定义中至少添加一个可调用工具");
        }

        Set<String> names = new HashSet<>();
        for (ToolDefinition tool : safeTools) {
            String name = tool.name() == null ? "" : tool.name().trim();
            String desc = tool.description() == null ? "" : tool.description().trim();

            // 规则 3：工具命名 snake_case + 统一前缀
            if (!name.matches("[a-z][a-z0-9_]*")) {
                add(issues, "错误", "TOOL_NAME", name,
                        "工具名必须符合 snake_case：" + (name.isEmpty() ? "<空>" : name),
                        "使用小写字母、数字与下划线，例如 `github_list_repos`");
            } else if (!name.contains("_")) {
                add(issues, "警告", "TOOL_PREFIX", name,
                        "工具名没有服务前缀，发现性较差",
                        "采用 `<service>_<action>_<resource>` 形式，例如 `meeting_list_records`");
            }
            if (!names.add(name)) {
                add(issues, "错误", "DUPLICATE_TOOL", name,
                        "工具名重复：" + name, "每个工具名必须唯一");
            }

            // 规则 4：描述完整性（Args / Returns / Examples / Error Handling）
            if (desc.length() < 20) {
                add(issues, "警告", "DESC_TOO_SHORT", name,
                        "工具描述过短（" + desc.length() + " 字），不足以让模型判断何时使用",
                        "描述应覆盖功能边界、参数、返回结构与错误场景");
            }
            if (!desc.contains("Args:")) {
                add(issues, "提示", "DESC_NO_ARGS", name,
                        "描述缺少 Args 段落", "补充每个参数的含义与取值范围");
            }
            if (!desc.contains("Returns:")) {
                add(issues, "提示", "DESC_NO_RETURNS", name,
                        "描述缺少 Returns 段落", "补充返回结构，便于模型解析结果");
            }
            if (!desc.contains("Error Handling:")) {
                add(issues, "警告", "DESC_NO_ERRORS", name,
                        "描述缺少 Error Handling 段落",
                        "明确限流、无数据、超时等错误返回，帮助模型给出可操作提示");
            }

            // 规则 5：annotations 四项完整
            if (tool.readOnly() == null || tool.destructive() == null
                    || tool.idempotent() == null || tool.openWorld() == null) {
                add(issues, "警告", "ANNOTATIONS_INCOMPLETE", name,
                        "annotations 未填写完整",
                        "显式声明 readOnlyHint / destructiveHint / idempotentHint / openWorldHint");
            }
            if (Boolean.TRUE.equals(tool.readOnly()) && Boolean.TRUE.equals(tool.destructive())) {
                add(issues, "错误", "ANNOTATIONS_CONFLICT", name,
                        "readOnlyHint 与 destructiveHint 不能同时为 true",
                        "只读工具应设 destructiveHint=false");
            }

            // 规则 6：输入 Schema 必须是带 properties 的 object
            JsonNode input = parse(tool.inputSchema());
            if (input == null || !"object".equals(input.path("type").asText())
                    || input.path("properties").isEmpty()) {
                add(issues, "错误", "INPUT_SCHEMA_INVALID", name,
                        "inputSchema 必须是 type=object 且包含 properties 的 JSON Schema",
                        "用 Zod（TS）/ Pydantic（Python）建模，并为每个字段写 description");
            } else {
                // 规则 7：字段必须有描述与约束
                Iterator<Map.Entry<String, JsonNode>> fields = input.path("properties").fields();
                while (fields.hasNext()) {
                    Map.Entry<String, JsonNode> field = fields.next();
                    JsonNode node = field.getValue();
                    if (!node.has("description")) {
                        add(issues, "警告", "FIELD_NO_DESCRIPTION", name,
                                "参数 " + field.getKey() + " 缺少 description",
                                "在 Schema 字段上写清业务含义与示例值");
                    }
                    String type = node.path("type").asText();
                    if (("string".equals(type) && !node.has("minLength") && !node.has("maxLength"))
                            || ("number".equals(type) || "integer".equals(type))
                            && !node.has("minimum") && !node.has("maximum")) {
                        add(issues, "提示", "FIELD_NO_CONSTRAINT", name,
                                "参数 " + field.getKey() + " 缺少长度/范围约束",
                                "为字符串加 minLength/maxLength，为数值加 minimum/maximum");
                    }
                }
            }

            // 规则 8：输出 Schema（结构化输出）
            JsonNode output = parse(tool.outputSchema());
            if (output == null || output.path("properties").isEmpty()) {
                add(issues, "警告", "OUTPUT_SCHEMA_MISSING", name,
                        "缺少 outputSchema", "定义 outputSchema 并在响应中返回 structuredContent");
            }

            // 规则 9：分页（list/search/query 类工具）
            boolean listing = name.contains("list") || name.contains("search") || name.contains("query");
            if (listing && !Boolean.TRUE.equals(tool.paginated())) {
                add(issues, "警告", "PAGINATION_MISSING", name,
                        "列表类工具未声明分页", "添加 limit/offset 参数并标记 paginated");
            }

            // 规则 10：示例（评估与文档的基础）
            if (tool.exampleJson() == null || tool.exampleJson().isBlank()) {
                add(issues, "提示", "EXAMPLE_MISSING", name,
                        "缺少调用示例", "提供 exampleJson，便于生成评估题与使用文档");
            }
        }

        int errors = 0;
        int warnings = 0;
        int hints = 0;
        for (ReviewIssue issue : issues) {
            switch (issue.level()) {
                case "错误" -> errors++;
                case "警告" -> warnings++;
                default -> hints++;
            }
        }
        int score = Math.max(0, 100 - errors * 15 - warnings * 5 - hints);
        boolean passed = errors == 0 && score >= 70;
        return new ReviewResult(projectId, score, passed, issues);
    }

    private static boolean serverNamingOk(String server, String language) {
        if ("Python".equals(language)) {
            return server.matches("[a-z][a-z0-9]*(_[a-z0-9]+)*_mcp");
        }
        return server.matches("[a-z][a-z0-9]*(-[a-z0-9]+)*-mcp-server");
    }

    private static void add(List<ReviewIssue> issues, String level, String code, String tool,
                            String message, String suggestion) {
        issues.add(new ReviewIssue(level, code, tool, message, suggestion));
    }

    /* ============================================================
     * Schema 转换：JSON Schema -> Zod / Pydantic
     * ============================================================ */

    /** 生成 Zod 表达式，用于 TypeScript 脚手架的 inputSchema / outputSchema。 */
    public static String toZod(JsonNode schema) {
        if (schema == null || schema.isNull() || schema.isMissingNode()) {
            return "z.object({ result: z.unknown() })";
        }
        if (!schema.has("properties") || schema.path("properties").isEmpty()) {
            return "z.object({ result: z.unknown() })";
        }
        return zodType(schema, true, 0);
    }

    private static String zodType(JsonNode node, boolean required, int depth) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return "z.unknown()";
        }
        StringBuilder out = new StringBuilder();
        if (node.has("enum") && node.get("enum").isArray()) {
            List<String> values = new ArrayList<>();
            node.get("enum").forEach(v -> values.add(quote(v.asText())));
            out.append("z.enum([").append(String.join(", ", values)).append("])");
        } else {
            switch (node.path("type").asText("object")) {
                case "string" -> {
                    out.append("z.string()");
                    if (node.has("minLength")) {
                        out.append(".min(").append(node.get("minLength").asInt()).append(")");
                    }
                    if (node.has("maxLength")) {
                        out.append(".max(").append(node.get("maxLength").asInt()).append(")");
                    }
                }
                case "integer", "number" -> {
                    out.append("z.number()");
                    if ("integer".equals(node.path("type").asText())) {
                        out.append(".int()");
                    }
                    if (node.has("minimum")) {
                        out.append(".min(").append(node.path("minimum").asText()).append(")");
                    }
                    if (node.has("maximum")) {
                        out.append(".max(").append(node.path("maximum").asText()).append(")");
                    }
                }
                case "boolean" -> out.append("z.boolean()");
                case "array" -> {
                    out.append("z.array(").append(zodType(node.get("items"), true, depth + 1)).append(")");
                    if (node.has("minItems")) {
                        out.append(".min(").append(node.get("minItems").asInt()).append(")");
                    }
                    if (node.has("maxItems")) {
                        out.append(".max(").append(node.get("maxItems").asInt()).append(")");
                    }
                }
                case "object" -> {
                    JsonNode props = node.get("properties");
                    if (props == null || props.isEmpty()) {
                        out.append("z.record(z.unknown())");
                    } else {
                        Set<String> requiredSet = requiredFields(node);
                        StringBuilder body = new StringBuilder();
                        Iterator<Map.Entry<String, JsonNode>> it = props.fields();
                        while (it.hasNext()) {
                            Map.Entry<String, JsonNode> field = it.next();
                            body.append("    ").append(jsKey(field.getKey())).append(": ")
                                    .append(zodType(field.getValue(), requiredSet.contains(field.getKey()), depth + 1))
                                    .append(",\n");
                        }
                        out.append("z.object({\n").append(body);
                        for (int i = 0; i < depth; i++) {
                            out.append("    ");
                        }
                        out.append("})");
                    }
                }
                default -> out.append("z.unknown()");
            }
        }
        if (node.has("description")) {
            out.append(".describe(").append(quote(node.get("description").asText())).append(")");
        }
        if (!required) {
            out.append(".optional()");
        }
        return out.toString();
    }

    /** 生成 Pydantic 模型字段（含 Field 约束），用于 Python 脚手架。 */
    public static String toPydanticFields(JsonNode schema) {
        if (schema == null || !schema.has("properties") || schema.path("properties").isEmpty()) {
            return "    result: Any = Field(..., description=\"工具返回结果\")";
        }
        StringBuilder fields = new StringBuilder();
        Set<String> required = requiredFields(schema);
        Iterator<Map.Entry<String, JsonNode>> it = schema.path("properties").fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> field = it.next();
            JsonNode node = field.getValue();
            String name = pyName(field.getKey());
            String type = pyType(node);
            List<String> kwargs = new ArrayList<>();
            if (node.has("description")) {
                kwargs.add("description=" + quote(node.get("description").asText()));
            }
            if (node.has("minLength")) {
                kwargs.add("min_length=" + node.get("minLength").asInt());
            }
            if (node.has("maxLength")) {
                kwargs.add("max_length=" + node.get("maxLength").asInt());
            }
            if (node.has("minimum")) {
                kwargs.add("ge=" + node.path("minimum").asText());
            }
            if (node.has("maximum")) {
                kwargs.add("le=" + node.path("maximum").asText());
            }
            String suffix = kwargs.isEmpty() ? "" : ", " + String.join(", ", kwargs);
            if (required.contains(field.getKey())) {
                fields.append("    ").append(name).append(": ").append(type)
                        .append(" = Field(...,").append(suffix).append(")\n");
            } else {
                fields.append("    ").append(name).append(": Optional[").append(type).append("]")
                        .append(" = Field(default=None,").append(suffix).append(")\n");
            }
        }
        return fields.toString().stripTrailing();
    }

    private static String pyType(JsonNode node) {
        if (node == null || node.isNull()) {
            return "Any";
        }
        return switch (node.path("type").asText("object")) {
            case "string" -> "str";
            case "integer" -> "int";
            case "number" -> "float";
            case "boolean" -> "bool";
            case "array" -> "list[" + pyType(node.get("items")) + "]";
            default -> "dict[str, Any]";
        };
    }

    private static Set<String> requiredFields(JsonNode schema) {
        Set<String> required = new HashSet<>();
        JsonNode node = schema.get("required");
        if (node != null && node.isArray()) {
            node.forEach(v -> required.add(v.asText()));
        }
        return required;
    }

    private static String jsKey(String key) {
        return key.matches("[A-Za-z_$][A-Za-z0-9_$]*") ? key : quote(key);
    }

    private static String pyName(String key) {
        String name = key.replaceAll("[^A-Za-z0-9_]", "_");
        if (name.isEmpty() || Character.isDigit(name.charAt(0))) {
            name = "field_" + name;
        }
        return name;
    }

    /** 转为目标语言的字符串字面量，避免生成的代码因换行/引号语法错误。 */
    private static String quote(String value) {
        return "\"" + value.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "") + "\"";
    }

    public static JsonNode parse(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return MAPPER.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }

    /* ============================================================
     * Phase 4：评估集（10 条只读、复杂、可验证的问题）
     * ============================================================ */

    /**
     * 依据工具定义生成评估题骨架。
     *
     * <p>技能要求「自己先解一遍验证答案」，平台无法凭空知道业务数据，
     * 因此 answer 明确标记为待验证，由开发者在只读沙箱中实际调用后填写。
     * 这里不编造任何答案。</p>
     */
    public static EvaluationResult evaluation(String projectId, String serverName,
                                              List<ToolDefinition> tools) {
        List<ToolDefinition> safeTools = tools == null ? List.of() : tools;
        if (safeTools.isEmpty()) {
            throw new IllegalArgumentException("项目未定义工具，无法生成评估集");
        }
        List<EvaluationPair> pairs = new ArrayList<>();
        String name = serverName == null ? "mcp-server" : serverName;
        for (int i = 0; i < 10; i++) {
            ToolDefinition tool = safeTools.get(i % safeTools.size());
            pairs.add(new EvaluationPair(question(i, tool, name), "TODO_VERIFY_WITH_READONLY_CALL"));
        }
        return new EvaluationResult(projectId, toXml(name, pairs), pairs,
                "评估题依据工具定义自动生成；答案需在只读沙箱中实际调用后填写（技能要求先自行验证答案）");
    }

    private static String question(int index, ToolDefinition tool, String server) {
        String name = tool.name() == null ? "tool" : tool.name();
        String example = tool.exampleJson() == null || tool.exampleJson().isBlank()
                ? "默认参数" : tool.exampleJson().replaceAll("\\s+", " ");
        JsonNode input = parse(tool.inputSchema());
        String field = "id";
        if (input != null && input.has("properties") && !input.path("properties").isEmpty()) {
            field = input.path("properties").fieldNames().next();
        }
        return switch (index) {
            case 0 -> "使用 " + server + " 的 " + name + " 工具，入参为 " + example
                    + "。在返回结果中定位第一条记录，只输出其 " + field + " 字段的原始值，不要附加解释。";
            case 1 -> "调用 " + name + " 获取列表数据，统计本次返回记录中 " + field
                    + " 非空的条数，只输出该整数。";
            case 2 -> "使用 " + name + " 分别以 limit=10/offset=0 与 limit=10/offset=10 查询，"
                    + "比较两页 " + field + " 是否存在重复值；只输出“有”或“无”。";
            case 3 -> "先用 " + name + " 以 " + example + " 查询，再取结果中的 " + field
                    + " 作为二次查询条件调用同一工具；只输出第二次调用返回的记录条数（整数）。";
            case 4 -> "使用 " + name + " 查询，统计结果中 " + field
                    + " 字段取值不同的数量（去重计数），只输出该整数。";
            case 5 -> "调用 " + name + "，判断返回结果中是否存在 " + field
                    + " 等于示例值的记录；只输出“是”或“否”。";
            case 6 -> "使用 " + name + " 查询多页数据，找出 " + field
                    + " 按字典序最大的值，只输出该值本身。";
            case 7 -> "使用 " + name + " 以 " + example + " 为入参，把结果中所有 " + field
                    + " 按出现顺序整理为 JSON 数组，只输出该数组。";
            case 8 -> "调用 " + name + " 两次：一次使用 " + example + "，一次将关键参数置空。"
                    + "比较两次返回的记录条数是否一致；只输出“一致”或“不一致”。";
            default -> "使用 " + name + " 检索，结果按 " + field + " 分组，"
                    + "输出记录数最多的那一组的 " + field + " 值；只输出该值。";
        };
    }

    private static String toXml(String server, List<EvaluationPair> pairs) {
        StringBuilder xml = new StringBuilder();
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        xml.append("<!-- ").append(server).append(" 评估集：答案须经只读调用验证后填写 -->\n");
        xml.append("<evaluation>\n");
        for (EvaluationPair pair : pairs) {
            xml.append("  <qa_pair>\n");
            xml.append("    <question>").append(escapeXml(pair.question())).append("</question>\n");
            xml.append("    <answer>").append(escapeXml(pair.answer())).append("</answer>\n");
            xml.append("  </qa_pair>\n");
        }
        xml.append("</evaluation>\n");
        return xml.toString();
    }

    private static String escapeXml(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&apos;");
    }

    /** 工具名转 PascalCase 常量前缀，例如 meeting_list_records -> MeetingListRecords。 */
    public static String constantName(String toolName) {
        if (toolName == null || toolName.isBlank()) {
            return "Tool";
        }
        StringBuilder out = new StringBuilder();
        for (String part : toolName.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
            if (!part.isEmpty()) {
                out.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
            }
        }
        return out.length() == 0 ? "Tool" : out.toString();
    }
}

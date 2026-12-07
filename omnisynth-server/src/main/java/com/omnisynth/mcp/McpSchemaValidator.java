package com.omnisynth.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.omnisynth.common.BizException;
import org.springframework.stereotype.Component;

import java.math.BigInteger;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * MCP 工具入参校验器（P2-C 增强）。
 *
 * <p>职责：</p>
 * <ul>
 *   <li>Schema 推断：种子工具只有示例参数，启动时按示例值推断 JSON Schema，
 *       回填到工具定义，调试台与治理页面可直接看到参数契约；</li>
 *   <li>调用校验：调用前校验必填项与基础类型，把「参数不合法」在网关层拦截，
 *       避免把脏参数转发给下游系统；</li>
 * </ul>
 *
 * <p>校验刻意保持轻量：只覆盖 type / required / properties 三类关键字，
 * 不引入完整 JSON Schema 引擎。真实环境如需 oneOf、pattern、format 等能力，
 * 可替换为网络层 Schema 校验库，调用方无需改动。</p>
 */
@Component
public class McpSchemaValidator {

    private final ObjectMapper objectMapper;

    public McpSchemaValidator(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * 从示例参数推断 JSON Schema。
     *
     * <p>示例值同时写入 description，方便调试台提示参数含义。</p>
     */
    public String inferSchema(String sampleJson) {
        try {
            JsonNode sample = objectMapper.readTree(
                    sampleJson == null || sampleJson.isBlank() ? "{}" : sampleJson);
            if (!sample.isObject()) {
                return "{\"type\":\"object\"}";
            }
            ObjectNode schema = objectMapper.createObjectNode();
            schema.put("type", "object");
            ObjectNode properties = schema.putObject("properties");
            Iterator<Map.Entry<String, JsonNode>> fields = sample.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                JsonNode value = entry.getValue();
                ObjectNode property = properties.putObject(entry.getKey());
                property.put("type", typeOf(value));
                property.put("description", "示例：" + value.toString());
            }
            return objectMapper.writeValueAsString(schema);
        } catch (Exception e) {
            // 脏示例不影响工具可用性，退化为通用对象 Schema
            return "{\"type\":\"object\"}";
        }
    }

    /**
     * 校验调用参数。
     *
     * @param schemaJson 工具入参 Schema；为空或非对象 Schema 时跳过
     * @param params     调用参数
     * @throws BizException 缺少必填参数或类型不匹配时抛出 400
     */
    public void validate(String schemaJson, Map<String, Object> params) {
        if (schemaJson == null || schemaJson.isBlank()) {
            return;
        }
        JsonNode schema;
        try {
            schema = objectMapper.readTree(schemaJson);
        } catch (Exception e) {
            return;
        }
        if (!schema.isObject() || !"object".equals(schema.path("type").asText(""))) {
            return;
        }
        // 必填项校验：缺失或显式 null 都视为未提供
        JsonNode required = schema.path("required");
        if (required.isArray()) {
            for (JsonNode item : required) {
                String name = item.asText("");
                if (name.isBlank()) {
                    continue;
                }
                if (params == null || !params.containsKey(name) || params.get(name) == null) {
                    throw BizException.badRequest("缺少必填参数：" + name);
                }
            }
        }
        // 类型校验：仅校验 Schema 中声明过的属性，未声明属性不做限制
        JsonNode properties = schema.path("properties");
        if (properties.isObject() && params != null) {
            for (Map.Entry<String, Object> entry : params.entrySet()) {
                JsonNode property = properties.path(entry.getKey());
                if (property.isMissingNode()) {
                    continue;
                }
                String type = property.path("type").asText("");
                if (type.isBlank() || entry.getValue() == null) {
                    continue;
                }
                if (!matches(type, entry.getValue())) {
                    throw BizException.badRequest("参数 " + entry.getKey() + " 类型应为 " + type);
                }
            }
        }
    }

    /** 基础类型匹配：覆盖 JSON Schema 常用标量、数组与对象 */
    private boolean matches(String type, Object value) {
        return switch (type) {
            case "string" -> value instanceof String;
            case "boolean" -> value instanceof Boolean;
            case "integer" -> value instanceof Integer || value instanceof Long
                    || value instanceof Short || value instanceof BigInteger
                    || (value instanceof Number number && number.doubleValue() == Math.rint(number.doubleValue()));
            case "number" -> value instanceof Number;
            case "array" -> value instanceof List<?> || value.getClass().isArray();
            case "object" -> value instanceof Map<?, ?>;
            default -> true;
        };
    }

    /** 推断示例值的 JSON Schema 类型 */
    private String typeOf(JsonNode value) {
        if (value.isTextual()) {
            return "string";
        }
        if (value.isBoolean()) {
            return "boolean";
        }
        if (value.isIntegralNumber()) {
            return "integer";
        }
        if (value.isNumber()) {
            return "number";
        }
        if (value.isArray()) {
            return "array";
        }
        if (value.isObject()) {
            return "object";
        }
        return "string";
    }
}

package com.omnisynth.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.BizException;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 工具调用参数 JSON Schema 校验（M14 / T-M14-04）。
 *
 * <p>与 {@link McpSchemaValidator}（P2-C 轻量版，负责网关内部一致性）互补：
 * 本组件面向「治理口径」的严格校验，不合规参数拒绝执行并返回<b>结构化错误</b>
 * （错误码 + 字段路径 + 期望类型），前端与调用方可直接定位问题字段。</p>
 *
 * <p>覆盖的 JSON Schema 关键字：</p>
 * <ul>
 *   <li>{@code type} / {@code required} / {@code properties}：基础结构与必填；</li>
 *   <li>{@code enum}：枚举取值白名单；</li>
 *   <li>{@code minimum} / {@code maximum} / {@code exclusiveMinimum} / {@code exclusiveMaximum}：数值范围；</li>
 *   <li>{@code minLength} / {@code maxLength}：字符串长度；</li>
 *   <li>{@code pattern}：字符串正则；</li>
 *   <li>{@code minItems} / {@code maxItems}：数组长度；</li>
 *   <li>{@code items}：数组元素类型递归校验。</li>
 * </ul>
 *
 * <p>未声明的关键字一律忽略（不引入完整 Schema 引擎），保证校验行为可预期。</p>
 */
@Component
public class ToolParamValidator {

    /** 单条参数错误：字段路径 + 原因 + 期望 */
    public record ParamError(String field, String reason, String expected) {
    }

    /** 校验结论：通过与否 + 结构化错误列表 */
    public record ValidationResult(boolean valid, List<ParamError> errors) {

        /** 通过 */
        public static ValidationResult ok() {
            return new ValidationResult(true, List.of());
        }

        /** 汇总中文提示，供 400 响应的 message 使用 */
        public String message() {
            if (valid) {
                return "参数校验通过";
            }
            List<String> parts = new ArrayList<>();
            for (ParamError error : errors) {
                parts.add(error.field() + "（" + error.reason() + "）");
            }
            return "工具调用参数不合规：" + String.join("；", parts);
        }
    }

    private final ObjectMapper objectMapper;

    public ToolParamValidator(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * 校验参数。
     *
     * @param toolName   工具名（错误提示定位用）
     * @param schemaJson 工具入参 Schema；为空 / 非法 / 非 object 时视为不限制
     * @param params     实际入参
     * @return 校验结论（不抛异常，便于调用方统一包装响应）
     */
    public ValidationResult validate(String toolName, String schemaJson, Map<String, Object> params) {
        if (schemaJson == null || schemaJson.isBlank()) {
            return ValidationResult.ok();
        }
        JsonNode schema;
        try {
            schema = objectMapper.readTree(schemaJson);
        } catch (Exception e) {
            // Schema 本身损坏属于平台配置问题，不阻断业务调用
            return ValidationResult.ok();
        }
        if (!schema.isObject() || !"object".equals(schema.path("type").asText(""))) {
            return ValidationResult.ok();
        }
        List<ParamError> errors = new ArrayList<>();
        Map<String, Object> safeParams = params == null ? Map.of() : params;

        // 1) required
        JsonNode required = schema.path("required");
        if (required.isArray()) {
            for (JsonNode item : required) {
                String name = item.asText("");
                if (!name.isBlank() && safeParams.get(name) == null) {
                    errors.add(new ParamError(name, "缺少必填参数", "required"));
                }
            }
        }

        // 2) properties：逐个校验已声明字段
        JsonNode properties = schema.path("properties");
        if (properties.isObject()) {
            for (Map.Entry<String, Object> entry : safeParams.entrySet()) {
                JsonNode property = properties.path(entry.getKey());
                if (property.isMissingNode() || entry.getValue() == null) {
                    continue;
                }
                validateValue(entry.getKey(), property, entry.getValue(), errors);
            }
        }
        return errors.isEmpty() ? ValidationResult.ok() : new ValidationResult(false, List.copyOf(errors));
    }

    /**
     * 强校验：不合规直接抛 400，message 为结构化中文描述。
     */
    public void require(String toolName, String schemaJson, Map<String, Object> params) {
        ValidationResult result = validate(toolName, schemaJson, params);
        if (!result.valid()) {
            throw BizException.badRequest(result.message());
        }
    }

    /** 递归校验单个值 */
    private void validateValue(String field, JsonNode schema, Object value, List<ParamError> errors) {
        String type = schema.path("type").asText("");
        // type 校验
        if (!type.isBlank() && !matchesType(type, value)) {
            errors.add(new ParamError(field, "类型不匹配，实际为 " + value.getClass().getSimpleName(),
                    type));
            return; // 类型不对后续约束无意义
        }
        // 枚举白名单
        JsonNode enumNode = schema.path("enum");
        if (enumNode.isArray() && enumNode.size() > 0) {
            boolean matched = false;
            for (JsonNode allowed : enumNode) {
                if (String.valueOf(allowed.asText()).equals(String.valueOf(value))) {
                    matched = true;
                    break;
                }
            }
            if (!matched) {
                errors.add(new ParamError(field, "取值不在枚举范围内", enumNode.toString()));
            }
        }
        // 字符串约束
        if (value instanceof String text) {
            JsonNode minLength = schema.path("minLength");
            if (minLength.isNumber() && text.length() < minLength.asInt()) {
                errors.add(new ParamError(field, "长度小于下限 " + minLength.asInt(), "string"));
            }
            JsonNode maxLength = schema.path("maxLength");
            if (maxLength.isNumber() && text.length() > maxLength.asInt()) {
                errors.add(new ParamError(field, "长度超过上限 " + maxLength.asInt(), "string"));
            }
            JsonNode pattern = schema.path("pattern");
            if (pattern.isTextual() && !text.matches(pattern.asText())) {
                errors.add(new ParamError(field, "不匹配正则 " + pattern.asText(), "string"));
            }
        }
        // 数值约束
        if (value instanceof Number number) {
            double actual = number.doubleValue();
            JsonNode minimum = schema.path("minimum");
            if (minimum.isNumber() && actual < minimum.asDouble()) {
                errors.add(new ParamError(field, "小于最小值 " + minimum.asDouble(), "number"));
            }
            JsonNode maximum = schema.path("maximum");
            if (maximum.isNumber() && actual > maximum.asDouble()) {
                errors.add(new ParamError(field, "大于最大值 " + maximum.asDouble(), "number"));
            }
            JsonNode exclusiveMin = schema.path("exclusiveMinimum");
            if (exclusiveMin.isNumber() && actual <= exclusiveMin.asDouble()) {
                errors.add(new ParamError(field, "必须大于 " + exclusiveMin.asDouble(), "number"));
            }
            JsonNode exclusiveMax = schema.path("exclusiveMaximum");
            if (exclusiveMax.isNumber() && actual >= exclusiveMax.asDouble()) {
                errors.add(new ParamError(field, "必须小于 " + exclusiveMax.asDouble(), "number"));
            }
        }
        // 数组约束（含元素递归）
        if (value instanceof List<?> list) {
            JsonNode minItems = schema.path("minItems");
            if (minItems.isNumber() && list.size() < minItems.asInt()) {
                errors.add(new ParamError(field, "元素数量少于 " + minItems.asInt(), "array"));
            }
            JsonNode maxItems = schema.path("maxItems");
            if (maxItems.isNumber() && list.size() > maxItems.asInt()) {
                errors.add(new ParamError(field, "元素数量多于 " + maxItems.asInt(), "array"));
            }
            JsonNode itemSchema = schema.path("items");
            if (itemSchema.isObject()) {
                for (int i = 0; i < list.size(); i++) {
                    Object element = list.get(i);
                    if (element != null) {
                        validateValue(field + "[" + i + "]", itemSchema, element, errors);
                    }
                }
            }
        }
    }

    /** JSON Schema 基础类型匹配 */
    private boolean matchesType(String type, Object value) {
        return switch (type) {
            case "string" -> value instanceof String;
            case "boolean" -> value instanceof Boolean;
            case "integer" -> value instanceof Integer || value instanceof Long || value instanceof Short
                    || (value instanceof Number number && number.doubleValue() == Math.rint(number.doubleValue()));
            case "number" -> value instanceof Number;
            case "array" -> value instanceof List<?> || value.getClass().isArray();
            case "object" -> value instanceof Map<?, ?>;
            default -> true;
        };
    }
}
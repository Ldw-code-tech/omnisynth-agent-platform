package com.omnisynth.catalog;

import com.omnisynth.common.BizException;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 技能元数据校验（T-M3-02 验收：解析/保存失败须给出字段级错误）。
 *
 * <p>一次性收集全部问题再抛出，而不是遇到第一个就中断——
 * 用户填了一张表不应该被「改一处、报一处」反复折磨。</p>
 */
public final class SkillMetaValidator {

    /** @别名：字母数字与中文/下划线/短横，不允许空格与 @ 本身，长度 1-40 */
    private static final Pattern ALIAS_PATTERN = Pattern.compile("^[\\w\\u4e00-\\u9fa5-]{1,40}$");

    /** 字段名须为合法标识符，避免渲染表单与拼装提示词时出现歧义 */
    private static final Pattern FIELD_NAME_PATTERN = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]{0,63}$");

    /** 支持的字段类型：与前端表单渲染器一一对应 */
    private static final Set<String> FIELD_TYPES =
            Set.of("string", "number", "boolean", "object", "array", "file");

    private SkillMetaValidator() {
    }

    /**
     * 校验技能元数据；不合法时抛 400，消息里按字段逐条列出。
     */
    public static void validate(SkillMeta meta) {
        if (meta == null) {
            return;
        }
        List<String> errors = new ArrayList<>();
        if (meta.isSkill()) {
            String alias = meta.alias() == null ? "" : meta.alias().trim();
            if (alias.isEmpty()) {
                errors.add("alias：技能必须设置 @别名，供对话中精确指定");
            } else if (!ALIAS_PATTERN.matcher(alias).matches()) {
                errors.add("alias：只能是 1-40 位中文、字母、数字、下划线或短横，且不含 @ 与空格");
            }
            validateRuntime(meta, errors);
            if (meta.triggers() != null && meta.triggers().size() > 20) {
                errors.add("triggers：触发条件最多 20 条");
            }
            validateFields("inputs", meta.inputs(), errors);
            validateFields("outputs", meta.outputs(), errors);
            if (meta.skillDependencies() != null && meta.skillDependencies().size() > 20) {
                errors.add("skillDependencies：依赖最多 20 项");
            }
        }
        if (!errors.isEmpty()) {
            throw BizException.badRequest("技能配置校验未通过：" + String.join("；", errors));
        }
    }

    /** 运行时类型必填，且必须给出对应的执行目标，否则执行期必然空转 */
    private static void validateRuntime(SkillMeta meta, List<String> errors) {
        SkillMeta.RuntimeType runtime = meta.runtime();
        if (runtime == null) {
            errors.add("runtime：必须选择运行时类型（ATOM / WORKFLOW / TOOL）");
            return;
        }
        switch (runtime) {
            case ATOM -> {
                if (isBlank(meta.atomId())) {
                    errors.add("atomId：运行时为原子时必填，需指向原子库中可用的原子");
                }
            }
            case WORKFLOW -> {
                if (isBlank(meta.workflowId())) {
                    errors.add("workflowId：运行时为工作流时必填");
                }
            }
            case TOOL -> {
                if (isBlank(meta.toolName())) {
                    errors.add("toolName：运行时为工具时必填，如 web_fetch / code_run");
                }
            }
        }
    }

    private static void validateFields(String label, List<SkillMeta.SkillField> fields, List<String> errors) {
        if (fields == null || fields.isEmpty()) {
            return;
        }
        if (fields.size() > 50) {
            errors.add(label + "：字段最多 50 个");
        }
        List<String> seen = new ArrayList<>();
        for (int i = 0; i < fields.size(); i++) {
            SkillMeta.SkillField field = fields.get(i);
            String prefix = label + "[" + i + "]";
            if (field == null) {
                errors.add(prefix + "：字段定义不能为空");
                continue;
            }
            String name = field.name() == null ? "" : field.name().trim();
            if (!FIELD_NAME_PATTERN.matcher(name).matches()) {
                errors.add(prefix + ".name：须为字母或下划线开头的标识符（1-64 位）");
            } else if (seen.contains(name)) {
                errors.add(prefix + ".name：字段名重复（" + name + "）");
            } else {
                seen.add(name);
            }
            String type = field.type() == null ? "" : field.type().trim();
            if (!FIELD_TYPES.contains(type)) {
                errors.add(prefix + ".type：必须是 " + String.join(" / ", FIELD_TYPES.stream().sorted().toList()));
            }
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}

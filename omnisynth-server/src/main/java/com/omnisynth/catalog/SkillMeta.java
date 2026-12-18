package com.omnisynth.catalog;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * 技能元数据（T-M3-01）。
 *
 * <p>挂在 {@link ComponentEntity#getSkillMeta()} 上，用一个 JSON 列扩展组件中心，
 * 不新建技能表——符合二期「数据一体」约束：同一 {@code ComponentEntity}，
 * 存量组件该字段为空即「非技能形态」，零迁移。</p>
 *
 * <p>字段含义：</p>
 * <ul>
 *   <li>{@code alias}：{@code @别名}，对话里用来精确指定技能，须在租户内唯一；</li>
 *   <li>{@code triggers}：自然语言触发条件，未显式 @ 时用于自动匹配；</li>
 *   <li>{@code inputs}/{@code outputs}：输入输出 Schema，既用于表单渲染也用于执行前校验；</li>
 *   <li>{@code runtime}：运行时类型，决定 {@code SkillExecutionService} 的分派去向。</li>
 * </ul>
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public record SkillMeta(
        /** 技能形态开关：false 或空即普通组件 */
        Boolean skill,
        /** @别名，不含 @ 符号本身 */
        String alias,
        /** 触发条件描述，供自动匹配与页面展示 */
        List<String> triggers,
        /** 用法说明，来源可为 SKILL.md 的用法段 */
        String usage,
        /** 输入 Schema */
        List<SkillField> inputs,
        /** 输出 Schema */
        List<SkillField> outputs,
        /** 运行时类型：ATOM / WORKFLOW / TOOL */
        RuntimeType runtime,
        /** 原子技能指向的原子 ID（runtime=ATOM 时必填） */
        String atomId,
        /** 工作流技能指向的工作流 ID（runtime=WORKFLOW 时必填） */
        String workflowId,
        /** 工具技能指向的工具名（runtime=TOOL 时必填），如 web_fetch / code_run */
        String toolName,
        /** 依赖的技能别名或组件名，用于解析顺序与缺失提示 */
        List<String> skillDependencies
) {

    /** 运行时类型：三类运行时均需真实执行，不允许留「模拟调用」 */
    public enum RuntimeType {
        /** 原子库原子，由 AtomRuntime 执行 */
        ATOM,
        /** 工作流引擎编排，复用 M2 执行链路 */
        WORKFLOW,
        /** 平台内置工具或 MCP 工具 */
        TOOL
    }

    /**
     * 技能输入/输出字段描述。
     *
     * @param name     字段名，须为合法标识符
     * @param type     string / number / boolean / object / array / file
     * @param required 是否必填
     * @param desc     字段说明，用于表单提示与模型提示词
     * @param example  示例值，用于「创建即预览」与调试
     */
    public record SkillField(
            String name,
            String type,
            boolean required,
            String desc,
            String example
    ) {
    }

    /** 是否为技能形态：skill 显式为 true 才生效，避免存量组件被误当作技能 */
    public boolean isSkill() {
        return Boolean.TRUE.equals(skill);
    }
}

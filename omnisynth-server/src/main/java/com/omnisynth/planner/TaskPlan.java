package com.omnisynth.planner;

import java.util.List;

/**
 * 任务计划模型（T-M2-01 / T-M2-02）。
 *
 * <p>Planner 把用户的自然语言目标拆解为「带依赖的结构化步骤」，落库时序列化进
 * {@code os_execution.plan_json}；执行时每个 {@link PlanStep} 对应一行
 * {@code os_execution_node}，因此计划本身不占独立表。</p>
 *
 * <p>为什么要显式区分 {@code dependsOn}：</p>
 * <ul>
 *   <li>执行前校验：依赖步骤未成功则不允许推进（断点续跑正确性基础）；</li>
 *   <li>前端渲染：步骤流可以画出「第 3 步等待第 1、2 步」的依赖关系；</li>
 *   <li>失败影响面：某步失败时，可精确算出哪些下游步骤需要跳过。</li>
 * </ul>
 *
 * @param goal     任务目标原文
 * @param summary  一句话计划摘要（给人看，例如「先收集资料，再产出图表与报告」）
 * @param version  计划版本号：用户干预（修改/重排）后递增，便于追溯改了几版
 * @param steps    有序步骤列表（顺序即建议执行顺序）
 */
public record TaskPlan(String goal, String summary, int version, List<PlanStep> steps) {

    /**
     * 单个计划步骤。
     *
     * @param stepId     步骤 ID（计划内唯一，落库后作为 nodeId）
     * @param title      步骤标题（前端步骤流主文案）
     * @param detail     步骤说明（要做什么、产出什么）
     * @param stepType   步骤类型：model / tool / knowledge / hitl / deliver
     * @param toolName   工具名（stepType=tool 时必填，对应内置工具或 MCP 工具名）
     * @param toolArgs   工具参数（stepType=tool 时使用，键值对）
     * @param modelRef   模型引用（stepType=model 时可选，空则走默认模型路由）
     * @param prompt     模型提示词（stepType=model 时使用；可含 {{goal}} / {{prev}} 占位符）
     * @param knowledgeIds 知识库 ID 列表（stepType=knowledge 时使用）
     * @param dependsOn  依赖的步骤 ID 列表（上游必须先成功）
     * @param phase      所属阶段名（同阶段可整体重跑）
     * @param risky      是否高风险步骤：true 时执行前强制 HITL 确认（T-M2-08）
     * @param retries    允许的重试次数（指数退避上限，T-M2-09）
     */
    public record PlanStep(String stepId,
                           String title,
                           String detail,
                           String stepType,
                           String toolName,
                           java.util.Map<String, Object> toolArgs,
                           String modelRef,
                           String prompt,
                           List<String> knowledgeIds,
                           List<String> dependsOn,
                           String phase,
                           boolean risky,
                           int retries) {

        /** 步骤类型常量：模型生成 */
        public static final String TYPE_MODEL = "model";
        /** 步骤类型常量：工具调用 */
        public static final String TYPE_TOOL = "tool";
        /** 步骤类型常量：知识检索 */
        public static final String TYPE_KNOWLEDGE = "knowledge";
        /** 步骤类型常量：人工确认 */
        public static final String TYPE_HITL = "hitl";
        /** 步骤类型常量：产物交付 */
        public static final String TYPE_DELIVER = "deliver";

        /** 依赖为空时统一返回空列表，避免调用方到处判 null */
        public List<String> dependsOnOrEmpty() {
            return dependsOn == null ? List.of() : dependsOn;
        }

        /** 知识库 ID 为空时统一返回空列表 */
        public List<String> knowledgeIdsOrEmpty() {
            return knowledgeIds == null ? List.of() : knowledgeIds;
        }
    }

    /** 步骤列表为空时统一返回空列表 */
    public List<PlanStep> stepsOrEmpty() {
        return steps == null ? List.of() : steps;
    }

    /** 计划是否可直接执行：至少一步，且每个 stepId 唯一 */
    public boolean executable() {
        List<PlanStep> list = stepsOrEmpty();
        if (list.isEmpty()) {
            return false;
        }
        long distinct = list.stream().map(PlanStep::stepId).distinct().count();
        return distinct == list.size();
    }
}

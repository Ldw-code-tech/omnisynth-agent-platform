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
     * @param fallback   降级方案（T-M2-09）：重试耗尽后改写执行方式；为空表示无可降级
     * @param hitlPolicy 失败后是否登记人工决策待办（T-M2-09 第三级）：为空表示不转人工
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
                           int retries,
                           Fallback fallback,
                           HitlPolicy hitlPolicy) {

        /**
         * 兼容构造：既有调用方（计划解析、编辑器、重跑、分支）不传人工介入策略时，
         * 语义为「失败即收口」，不产生额外待办。
         */
        public PlanStep(String stepId, String title, String detail, String stepType, String toolName,
                        java.util.Map<String, Object> toolArgs, String modelRef, String prompt,
                        List<String> knowledgeIds, List<String> dependsOn, String phase,
                        boolean risky, int retries, Fallback fallback) {
            this(stepId, title, detail, stepType, toolName, toolArgs, modelRef, prompt,
                    knowledgeIds, dependsOn, phase, risky, retries, fallback, null);
        }

        /** 人工介入策略为空时统一返回「不转人工」 */
        public HitlPolicy hitlPolicyOrNone() {
            return hitlPolicy == null ? HitlPolicy.none() : hitlPolicy;
        }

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

    /**
     * 降级方案（T-M2-09）。
     *
     * <p>任务清单要求失败处理走「指数退避重试 → 降级方案 → 人工介入」三级链路。
     * 重试只对<b>瞬时性</b>错误有意义，而「模型持续不可用」「工具参数非法」
     * 这类失败重试多少次都一样。降级方案的意义就在于：重试耗尽后不直接把任务判死，
     * 而是换一条等效路径把这一步做完。</p>
     *
     * <p>降级只允许「同一意图换执行方式」，不允许改变产物语义，
     * 因此降级后的类型仍由执行器的既有分派逻辑处理：</p>
     * <ul>
     *   <li>{@code type=model}：改为模型生成（提示词可覆盖，为空沿用原步骤说明）；</li>
     *   <li>{@code type=knowledge}：改为知识库检索（需给出 knowledgeIds）；</li>
     *   <li>{@code type=tool}：改为调用另一个工具（需给出 toolName）；</li>
     * </ul>
     *
     * <p>降级最多执行一次，不参与重试，避免「降级失败→再降级」的递归放大。</p>
     *
     * @param type         降级后的步骤类型（model / knowledge / tool）
     * @param toolName     降级工具名（type=tool 时必填）
     * @param knowledgeIds 降级检索的知识库（type=knowledge 时必填）
     * @param prompt       降级提示词（type=model 时可选，支持 {{goal}} / {{prev}}）
     * @param reason       降级原因说明（展示给用户，例如「代码执行不可用时改为生成脚本」）
     */
    public record Fallback(String type,
                           String toolName,
                           List<String> knowledgeIds,
                           String prompt,
                           String reason) {

        /** 是否具备可执行的最小条件（供计划规范化时过滤非法降级配置） */
        public boolean usable() {
            if (type == null || type.isBlank()) {
                return false;
            }
            String normalized = type.strip().toLowerCase();
            return switch (normalized) {
                case PlanStep.TYPE_MODEL -> true;
                case PlanStep.TYPE_KNOWLEDGE -> knowledgeIds != null && !knowledgeIds.isEmpty();
                case PlanStep.TYPE_TOOL -> toolName != null && !toolName.isBlank();
                default -> false;
            };
        }
    }

    /**
     * 人工介入策略（T-M2-09 第三级）。
     *
     * <p>失败处理三级链路的最后一级。任务清单的要求是「失败后能由人决定继续还是终止」，
     * 但两类任务的诉求相反，因此做成显式策略而不是平台一刀切：</p>
     * <ul>
     *   <li><b>交互式任务</b>（用户在页面上看着跑）：失败后登记一条待决策待办，
     *       人可以选择「补跑该步后继续」或「终止」；</li>
     *   <li><b>自动跑批</b>（定时调度、无人值守）：不能把任务挂起等一个可能永远不来的决策，
     *       失败即收口为 FAILED，保留失败现场供事后排查。</li>
     * </ul>
     *
     * <p>{@code escalateOnFailure=false}（默认）就是既有行为，不改变任何已上线任务。</p>
     *
     * @param escalateOnFailure 失败后是否登记人工决策待办
     */
    public record HitlPolicy(boolean escalateOnFailure) {

        /** 默认策略：失败即收口，不转人工 */
        public static HitlPolicy none() {
            return new HitlPolicy(false);
        }

        /** 交互式任务策略：失败后转人工决策 */
        public static HitlPolicy onFailure() {
            return new HitlPolicy(true);
        }
    }

    /** 步骤列表为空时统一返回空列表 */
    public List<PlanStep> stepsOrEmpty() {        return steps == null ? List.of() : steps;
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

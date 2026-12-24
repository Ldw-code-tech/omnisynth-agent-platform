package com.omnisynth.planner;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.agent.AgentEntity;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.BizException;
import com.omnisynth.engine.ExecutionEntity;
import com.omnisynth.knowledge.KnowledgeDtos;
import com.omnisynth.knowledge.KnowledgeService;
import com.omnisynth.model.ModelDtos;
import com.omnisynth.model.ModelRouterService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 任务规划器（T-M2-02）。
 *
 * <p>职责：把用户的自然语言目标，拆解为「带依赖关系的结构化步骤计划」。</p>
 *
 * <h3>为什么必须结构化</h3>
 * <p>非结构化的纯文本计划无法被执行器消费，也无法做依赖校验、
 * 步骤级重跑和前端可视化。因此本服务对模型输出做严格的结构校验：</p>
 * <ol>
 *   <li>以 <b>acceptance 校验</b> 判定输出是否合规：必须能解析出至少一个步骤，
 *       且每个步骤都有 stepId / title / stepType；</li>
 *   <li>不合规时 <b>不降级入库</b>：直接把模型原文当作失败原因抛给用户，
 *       让其重新描述目标（避免把不可执行的东西存进任务里，
 *       执行阶段才发现跑不动）；</li>
 *   <li>合规时做 <b>规范化</b>：补齐 stepId、剔除非法依赖、修正越界字段、
 *       限制步数上限，保证落库的计划一定可执行。</li>
 * </ol>
 *
 * <h3>工具白名单</h3>
 * <p>规划器只允许模型从内置工具集中选择（见 {@link #BUILTIN_TOOLS}），
 * 防止模型凭空捏造工具名导致执行阶段全部失败。未在白名单内的工具名会被清空，
 * 该步骤退化为纯模型生成步骤（仍可执行，只是不调工具）。</p>
 */
@Service
public class PlannerService {

    private static final Logger log = LoggerFactory.getLogger(PlannerService.class);

    /**
     * 内置工具白名单：工具名 → 中文说明（同时作为提示词里的工具清单来源）。
     * 与 T-M2-05 的五类内置工具一一对应，新增工具必须两处同步。
     */
    public static final Map<String, String> BUILTIN_TOOLS = Map.of(
            "file_read", "读取工作空间中的文本文件，参数 path（相对路径）",
            "file_write", "写入文本/结构化内容到工作空间文件，参数 path、content",
            "code_run", "在沙箱内执行一段代码或命令，参数 language（python/shell）、code",
            "web_fetch", "抓取指定网页并转为纯文本，参数 url",
            "chart_gen", "根据数据生成图表（SVG），参数 title、chartType（bar/line/pie）、data",
            "doc_gen", "生成结构化文档并输出为指定格式（md/txt/json/html/docx/xlsx/pptx/pdf），参数 title、sections、format"
    );

    /** 单个任务的步数硬上限：即使控制闸配得更大，规划阶段也不允许超长计划 */
    private static final int MAX_PLAN_STEPS = 30;

    private final TaskStore taskStore;
    private final ModelRouterService modelRouterService;
    private final ObjectMapper objectMapper;
    private final AuditService auditService;
    /** 知识库清单来源：规划 knowledge 步骤时必须能给出真实可用的知识库 ID */
    private final KnowledgeService knowledgeService;

    /** 智能体绑定服务：解析任务绑定的智能体配置（角色/知识库/MCP 工具）注入规划（T-M3-01） */
    private final AgentBindingService bindingService;

    /** @文件 引用注入（T-M1-11）：规划前把工作空间文件正文补进目标描述 */
    private final com.omnisynth.chat.FileRefContextInjector fileRefContextInjector;

    public PlannerService(TaskStore taskStore,
                          ModelRouterService modelRouterService,
                          ObjectMapper objectMapper,
                          AuditService auditService,
                          KnowledgeService knowledgeService,
                          AgentBindingService bindingService,
                          com.omnisynth.chat.FileRefContextInjector fileRefContextInjector) {
        this.taskStore = taskStore;
        this.modelRouterService = modelRouterService;
        this.objectMapper = objectMapper;
        this.auditService = auditService;
        this.knowledgeService = knowledgeService;
        this.bindingService = bindingService;
        this.fileRefContextInjector = fileRefContextInjector;
    }

    /**
     * 生成计划并落库。
     *
     * <p>流程：读控制闸 → 拼提示词 → 调模型 → 结构化解析与校验 →
     * 规范化 → 写 plan_json 与节点行。任一步失败都抛业务异常，任务停留在
     * 「无计划的 DRAFT」状态，用户可以重新发起规划。</p>
     *
     * @param task     任务主记录
     * @param modelRef 规划模型；为空走默认模型路由
     */
    public TaskPlan plan(ExecutionEntity task, String modelRef) {
        TaskBudget budget = new TaskBudget(
                readInt(task.getBudgetJson(), "maxSteps", TaskBudget.DEFAULT_MAX_STEPS),
                readLong(task.getBudgetJson(), "tokenBudget", TaskBudget.DEFAULT_TOKEN_BUDGET),
                readInt(task.getBudgetJson(), "timeoutSeconds", TaskBudget.DEFAULT_TIMEOUT_SECONDS));
        // 规划步数上限 = min(控制闸最大步数, 规划器硬上限)，保证计划不会一出生就越界
        int stepLimit = Math.min(budget.maxSteps(), MAX_PLAN_STEPS);

        // 绑定智能体（T-M3-01）：注入角色定位、绑定知识库与已上架 MCP 工具，让规划贴合智能体定位
        AgentEntity agent = bindingService.loadAgent(task.getAgentId());
        Map<String, String> mcpTools = bindingService.toToolMap(bindingService.mcpToolsFor(agent));

        // 知识库清单：knowledge 步骤必须带上真实知识库 ID，否则执行期必然失败降级。
        // 智能体绑定了知识库时收窄到绑定清单（绑定库在库里已下线的条目自动剔除）
        List<KnowledgeDtos.KbView> kbs = knowledgeService.list();
        List<String> boundKbs = bindingService.knowledgeIds(agent);
        if (!boundKbs.isEmpty()) {
            List<KnowledgeDtos.KbView> filtered = kbs.stream()
                    .filter(kb -> boundKbs.contains(kb.id()))
                    .toList();
            if (!filtered.isEmpty()) {
                kbs = filtered;
            }
        }

        // 模型偏好：任务未指定模型时，用智能体配置的模型兜底
        String effectiveModel = (modelRef == null || modelRef.isBlank())
                && agent != null && agent.getModelId() != null && !agent.getModelId().isBlank()
                ? agent.getModelId() : modelRef;

        // T-M1-11：任务目标里的 @文件 引用同样需要注入文件正文，
        // 否则规划器只能看到路径字符串、拆不出真正可执行的步骤
        com.omnisynth.chat.FileRefContextInjector.Injected goalInjected =
                fileRefContextInjector.inject(task.getWorkspaceId(), task.getGoal(), null);

        // 输出预算要覆盖推理模型的思考链：思考内容同样计入 max_tokens，
        // 预算不足会让 JSON 计划被截断，表现为「模型未输出可执行的结构化步骤计划」
        ModelDtos.ChatResult result = modelRouterService.chat(
                effectiveModel,
                systemPrompt(stepLimit, kbs, taskStore.outputFormat(task), agent, mcpTools),
                userPrompt(goalInjected.augmented(), taskStore.outputFormat(task)),
                List.of(), 0, 0.2, 32000);

        // Token 计量：规划消耗同样计入任务预算（T-M2-07 口径：任务全链路的模型消耗都算）
        long tokens = result.usage() == null ? 0 : result.usage().totalTokens();
        taskStore.addTokens(task, tokens);

        TaskPlan plan = parsePlan(task.getGoal(), result.content(), stepLimit,
                mcpTools.keySet(), kbs.stream().map(KnowledgeDtos.KbView::id).toList());
        if (plan == null) {
            // 验收口径：非结构化输出不降级入库，直接报错并把模型原文摘要回给用户
            String raw = result.content() == null ? "" : result.content().strip();
            String brief = raw.length() > 300 ? raw.substring(0, 300) + "…" : raw;
            auditService.record("任务规划失败", task.getId(), "任务", "失败",
                    "模型输出无法解析为结构化计划；摘要：" + brief);
            throw new BizException(500, "规划失败：模型未输出可执行的结构化步骤计划，请补充更明确的目标后重试");
        }

        // 计划版本号：已有计划则递增，便于追溯「这是第几版计划」
        int version = taskStore.readPlan(task).map(p -> p.version() + 1).orElse(1);
        TaskPlan versioned = new TaskPlan(plan.goal(), plan.summary(), version, plan.steps());
        taskStore.savePlan(task, versioned);
        auditService.success("任务规划", task.getId(), "任务",
                "第 " + version + " 版计划 · " + versioned.stepsOrEmpty().size() + " 步 · 消耗 "
                        + tokens + " token");
        return versioned;
    }

    /* ============================================================
     * 提示词
     * ============================================================ */

    /** 系统提示词：约束输出 JSON 结构、工具白名单、依赖规则与风险标记；绑定智能体时追加角色定位与 MCP 工具 */
    private String systemPrompt(int stepLimit, List<KnowledgeDtos.KbView> kbs, String outputFormat,
                                AgentEntity agent, Map<String, String> mcpTools) {
        String formatRule = "";
        if (outputFormat != null && !outputFormat.isBlank()) {
            String ext = com.omnisynth.document.DocumentExporter.extensionOf(outputFormat);
            String label = com.omnisynth.document.DocumentExporter.label(outputFormat);
            formatRule = "\n11. 本任务要求产物输出为「" + label + "」格式（" + outputFormat + "）："
                    + "doc_gen 步骤的 toolArgs 必须带 \"format\": \"" + outputFormat + "\"，"
                    + "deliver 步骤的 toolArgs 必须带 \"contentFormat\": \"" + outputFormat + "\"，"
                    + "产物 fileName 扩展名使用 " + ext + "。";
        }
        StringBuilder tools = new StringBuilder();
        BUILTIN_TOOLS.forEach((name, desc) -> tools.append("- ").append(name).append("：").append(desc).append('\n'));
        mcpTools.forEach((ref, desc) -> tools.append("- ").append(ref).append("（智能体绑定的外部工具）：")
                .append(desc == null || desc.isEmpty() ? "按工具名理解用途" : desc).append('\n'));
        StringBuilder knowledge = new StringBuilder();
        if (kbs == null || kbs.isEmpty()) {
            knowledge.append("（当前没有可用知识库，禁止规划 knowledge 步骤，改用 model 步骤）");
        } else {
            for (KnowledgeDtos.KbView kb : kbs) {
                knowledge.append("- ").append(kb.id()).append("：").append(kb.name()).append('\n');
            }
        }
        // 绑定智能体注入段（T-M3-01）：角色定位 + 绑定知识库范围 + 偏好模型 + 高风险确认规则
        String agentRule = "";
        if (agent != null) {
            StringBuilder block = new StringBuilder("\n本任务绑定了平台智能体，计划要围绕它的定位来拆解：\n")
                    .append("名称：").append(agent.getName())
                    .append("（形态：").append(agent.getForm() == null ? "" : agent.getForm()).append("）\n");
            if (agent.getDescription() != null && !agent.getDescription().isBlank()) {
                block.append("简介：").append(agent.getDescription().strip()).append('\n');
            }
            List<String> caps = bindingService.capabilities(agent);
            if (!caps.isEmpty()) {
                block.append("能力清单：").append(String.join("、", caps)).append('\n');
            }
            String snippet = bindingService.promptSnippet(agent);
            if (!snippet.isEmpty()) {
                block.append("角色提示词要点：").append(snippet).append('\n');
            }
            block.append("拆解步骤时优先利用上述定位与能力；");
            if (!bindingService.knowledgeIds(agent).isEmpty() && kbs != null && !kbs.isEmpty()) {
                block.append("知识检索优先使用下面列出的知识库（即智能体绑定的范围）；");
            }
            if (agent.getModelId() != null && !agent.getModelId().isBlank()) {
                block.append("model 步骤的 modelRef 统一填「").append(agent.getModelId()).append("」；");
            }
            if (agent.isHitl()) {
                block.append("该智能体要求人工确认：凡对外发送消息、写入文件、调用带点的 MCP 外部工具的步骤 risky 必须为 true；");
            }
            block.append("工具步骤引用带点的 MCP 工具时，toolArgs 直接给该工具的真实入参对象。");
            agentRule = block.toString();
        }
        return """
                你是任务规划器。请把用户的目标拆解为可执行的步骤计划，严格只输出 JSON，不要任何解释文字。

                输出格式：
                {
                  "summary": "一句话计划摘要，不超过 40 字",
                  "steps": [
                    {
                      "stepId": "s1",
                      "title": "步骤标题，不超过 20 字",
                      "detail": "这一步做什么、产出什么",
                      "stepType": "model | tool | knowledge | hitl | deliver",
                      "toolName": "stepType=tool 时填工具名，否则留空",
                      "toolArgs": { "参数名": "参数值" },
                      "prompt": "stepType=model 时给模型的指令，可使用 {{goal}} 与 {{prev}} 占位符",
                      "dependsOn": ["依赖的上游 stepId"],
                      "phase": "所属阶段，例如 资料收集 / 分析 / 产出",
                      "risky": false,
                      "retries": 2,
                      "fallback": {
                        "type": "model | knowledge | tool",
                        "toolName": "type=tool 时填工具名",
                        "knowledgeIds": ["type=knowledge 时填知识库 ID"],
                        "prompt": "type=model 时的替代指令，可用 {{goal}} 与 {{prev}}",
                        "reason": "为什么要这样降级，一句话"
                      }
                    }
                  ]
                }

                硬性规则：
                1. 步骤数不超过 %d 步，按执行顺序编号 s1、s2、s3……
                2. stepType 只能是 model / tool / knowledge / hitl / deliver 之一；
                3. 只有 stepType=tool 时才填 toolName，且只能从下列工具中选择：
                %s
                4. dependsOn 只能引用排在前面的 stepId，不能自引用、不能循环依赖；
                5. 任何会对外发送消息、删除数据、执行高危命令的步骤，risky 必须为 true；
                6. 最后一个步骤如果产出文件，请使用 stepType=deliver；
                7. 不要编造工具名，没有合适工具时用 stepType=model 让模型直接生成；
                8. 对可能不稳定的步骤（调模型、跑代码、抓网页），请给出 fallback 降级方案：
                   与原步骤类型不同、且能产出等效成果；确定不需要降级时可省略 fallback。
                9. web_fetch 的目标 URL 必须是中国大陆网络可直接访问的站点
                   （政府/机构官网、百度百科、主流媒体等）；维基百科、Google 等大陆无法直连的
                   站点禁止作为抓取目标，相关资料改用 model 步骤按常识生成；
                10. stepType=knowledge 时，必须把下面可用知识库中的真实 ID 填进 toolArgs.knowledgeIds，
                   禁止编造 ID；列出的是唯一可用清单：
                %s%s%s
                """.formatted(stepLimit, tools.toString().strip(), knowledge.toString().strip(), formatRule, agentRule);
    }

    /** 用户提示词：目标 + 产物输出格式约束 */
    private String userPrompt(String goal, String outputFormat) {
        String base = "任务目标：" + goal + "\n请输出 JSON 计划。";
        if (outputFormat == null || outputFormat.isBlank()) {
            return base;
        }
        return base + "\n产物输出格式：" + outputFormat
                + "（" + com.omnisynth.document.DocumentExporter.label(outputFormat) + "）";
    }

    /* ============================================================
     * 解析与规范化
     * ============================================================ */

    /**
     * 解析模型输出为任务计划。
     *
     * @return 合规计划；无法解析或校验不通过返回 null（由调用方按失败处理，不入库）
     */
    TaskPlan parsePlan(String goal, String content, int stepLimit,
                       Set<String> mcpToolRefs, List<String> allowedKbIds) {
        if (content == null || content.isBlank()) {
            return null;
        }
        JsonNode root = extractJson(content);
        if (root == null) {
            return null;
        }
        JsonNode stepsNode = root.path("steps");
        if (!stepsNode.isArray() || stepsNode.isEmpty()) {
            return null;
        }
        String summary = root.path("summary").asText("");
        List<TaskPlan.PlanStep> steps = new ArrayList<>();
        Set<String> ids = new LinkedHashSet<>();
        int index = 0;
        for (JsonNode node : stepsNode) {
            if (steps.size() >= stepLimit) {
                // 超出上限的步骤直接丢弃，不报错（模型常见问题，截断比失败更友好）
                break;
            }
            index++;
            String stepId = node.path("stepId").asText("").strip();
            if (stepId.isEmpty() || !ids.add(stepId)) {
                // stepId 缺失或重复：用序号兜底重编，保证计划可执行
                stepId = "s" + index;
                if (!ids.add(stepId)) {
                    continue;
                }
            }
            String title = node.path("title").asText("").strip();
            String stepType = normalizeStepType(node.path("stepType").asText(""));
            if (title.isEmpty() || stepType == null) {
                // 关键字段缺失的步骤直接跳过：宁可少一步，也不入库不可执行的步骤
                log.debug("规划步骤缺少 title 或 stepType，已跳过：stepId={}", stepId);
                ids.remove(stepId);
                index--;
                continue;
            }
            String toolName = node.path("toolName").asText("").strip();
            Map<String, Object> toolArgs = toArgs(node.path("toolArgs"));
            if (TaskPlan.PlanStep.TYPE_TOOL.equals(stepType)) {
                // 工具白名单：内置工具 + 智能体绑定的 MCP 引用（带点），其余一律不认并降级为模型生成
                boolean mcpTool = mcpToolRefs != null && mcpToolRefs.contains(toolName);
                if (!BUILTIN_TOOLS.containsKey(toolName) && !mcpTool) {
                    log.debug("规划步骤引用了未注册工具 {}，已降级为模型生成步骤：stepId={}", toolName, stepId);
                    stepType = TaskPlan.PlanStep.TYPE_MODEL;
                    toolName = null;
                } else if (!mcpTool && !hasUsableToolArgs(toolName, toolArgs)) {
                    // 模型只给出「自然语言描述」而非可执行入参时，工具调用必然失败；
                    // 与其执行期报错并把任务拖进人工介入，不如提前降级为模型生成步骤。
                    // MCP 工具入参结构由外部服务定义，这里不做白名单校验，直接放行
                    log.info("规划步骤 {} 的工具入参不可执行（工具 {}），已降级为模型生成步骤", stepId, toolName);
                    stepType = TaskPlan.PlanStep.TYPE_MODEL;
                    toolName = null;
                }
            } else {
                // 非工具步骤不需要工具名，清空避免脏数据误导前端
                toolName = null;
            }
            // 「归档 / 保存 / 落盘」类步骤必须真的写文件：模型偶尔把它规划成 model 步骤，
            // 结果全文只停在步骤输出里，工作空间里拿不到交付文件，用户等于没收到成果。
            // 判定只看标题：detail 里常写着「确认后可归档」之类的流程描述，
            // 若把 detail 也纳入判定，人工复核步骤会被误改成写文件步骤并以「缺少 path」失败。
            if (!TaskPlan.PlanStep.TYPE_TOOL.equals(stepType)
                    && !TaskPlan.PlanStep.TYPE_DELIVER.equals(stepType)
                    && !TaskPlan.PlanStep.TYPE_HITL.equals(stepType)
                    && !String.valueOf(toolArgs.get("path")).isBlank()
                    && isArchiveStep(title)) {
                log.info("规划步骤 {} 是归档步骤，已规范为 file_write 工具步骤", stepId);
                stepType = TaskPlan.PlanStep.TYPE_TOOL;
                toolName = "file_write";
            }
            List<String> knowledgeIds = toStringList(node.path("knowledgeIds"));
            if (knowledgeIds.isEmpty()) {
                knowledgeIds = argsStringList(toolArgs.get("knowledgeIds"));
            }
            if (TaskPlan.PlanStep.TYPE_KNOWLEDGE.equals(stepType)) {
                // 知识库 ID 兜底：模型给出的 ID 必须真实存在且在允许清单内，否则执行期检索必然失败；
                // 缺省或伪造时退回允许清单的第一个，保证这一步真的能检索到内容
                knowledgeIds = usableKnowledgeIds(knowledgeIds, allowedKbIds);
                if (knowledgeIds.isEmpty()) {
                    log.info("规划步骤 {} 需要知识库但当前无可用知识库，已降级为模型生成步骤", stepId);
                    stepType = TaskPlan.PlanStep.TYPE_MODEL;
                }
            } else {
                knowledgeIds = List.of();
            }
            // file_write 必须有 path，否则执行期必然报「缺少参数 path」把任务打成 FAILED；
            // 规划期就降级为模型生成，至少还能产出可用正文
            if (TaskPlan.PlanStep.TYPE_TOOL.equals(stepType) && "file_write".equals(toolName)
                    && String.valueOf(toolArgs.get("path")).isBlank()) {
                log.info("规划步骤 {} 是 file_write 但缺少 path 参数，已降级为模型生成步骤", stepId);
                stepType = TaskPlan.PlanStep.TYPE_MODEL;
                toolName = null;
            }
            steps.add(new TaskPlan.PlanStep(
                    stepId,
                    title,
                    node.path("detail").asText(""),
                    stepType,
                    toolName,
                    toolArgs,
                    node.path("modelRef").asText(null),
                    node.path("prompt").asText(null),
                    knowledgeIds,
                    pruneDepends(node.path("dependsOn"), ids, stepId),
                    node.path("phase").asText(""),
                    node.path("risky").asBoolean(false) || isDeliverRisky(stepType),
                    clampRetries(node.path("retries").asInt(2)),
                    parseFallback(node.path("fallback"), stepType, mcpToolRefs)));
        }
        if (steps.isEmpty()) {
            return null;
        }
        return new TaskPlan(goal, summary.isBlank() ? "共 " + steps.size() + " 步" : summary, 0, steps);
    }

    /**
     * 解析计划中的降级方案（T-M2-09）。
     *
     * <p>规划提示词里已要求模型为「可能不稳定的步骤」给出降级方案，
     * 但模型输出不可信，这里做三重把关：类型必须在白名单、工具必须在注册表、
     * 知识库步骤必须带 ID；任一条不满足就当作无降级。</p>
     *
     * <p>刻意不为工具步骤自动生成降级：自动降级容易产出语义不符的结果，
     * 宁可让执行器走「转人工介入」这条更安全的路径。</p>
     */
    private TaskPlan.Fallback parseFallback(JsonNode node, String stepType, Set<String> mcpToolRefs) {
        if (node == null || node.isMissingNode() || node.isNull() || !node.isObject()) {
            return null;
        }
        String type = normalizeStepType(node.path("type").asText(""));
        if (type == null || TaskPlan.PlanStep.TYPE_HITL.equals(type) || TaskPlan.PlanStep.TYPE_DELIVER.equals(type)) {
            return null;
        }
        // 降级与原步骤同类型没有意义（等于原样再跑一遍）
        if (type.equals(stepType)) {
            return null;
        }
        String toolName = TaskPlan.PlanStep.TYPE_TOOL.equals(type) ? node.path("toolName").asText("").strip() : null;
        if (TaskPlan.PlanStep.TYPE_TOOL.equals(type)
                && !BUILTIN_TOOLS.containsKey(toolName)
                && (mcpToolRefs == null || !mcpToolRefs.contains(toolName))) {
            return null;
        }
        List<String> kbIds = TaskPlan.PlanStep.TYPE_KNOWLEDGE.equals(type) ? toStringList(node.path("knowledgeIds")) : List.of();
        if (TaskPlan.PlanStep.TYPE_KNOWLEDGE.equals(type) && kbIds.isEmpty()) {
            return null;
        }
        String prompt = node.path("prompt").asText("").strip();
        String reason = node.path("reason").asText("").strip();
        return new TaskPlan.Fallback(type, toolName, kbIds,
                prompt.isEmpty() ? null : prompt,
                reason.isEmpty() ? "步骤失败后按计划降级方案执行" : reason);
    }

    /** 从模型输出中抠出 JSON 对象：兼容 ```json 包裹与前后废话 */
    private JsonNode extractJson(String content) {
        String text = content.strip();
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            return objectMapper.readTree(text.substring(start, end + 1));
        } catch (Exception e) {
            log.debug("规划输出 JSON 解析失败：{}", e.getMessage());
            return null;
        }
    }

    /** stepType 归一化：非法值返回 null（调用方据此丢弃该步骤） */
    private String normalizeStepType(String raw) {
        String value = raw == null ? "" : raw.strip().toLowerCase();
        return switch (value) {
            case "model", "llm", "agent" -> TaskPlan.PlanStep.TYPE_MODEL;
            case "tool", "function" -> TaskPlan.PlanStep.TYPE_TOOL;
            case "knowledge", "rag", "retrieve" -> TaskPlan.PlanStep.TYPE_KNOWLEDGE;
            case "hitl", "approval", "confirm" -> TaskPlan.PlanStep.TYPE_HITL;
            case "deliver", "output", "artifact" -> TaskPlan.PlanStep.TYPE_DELIVER;
            default -> null;
        };
    }

    /**
     * 依赖修剪：只保留「已出现过的 stepId」且不等于自身。
     * 这样既排除了自引用，也天然排除了循环依赖（只能依赖前面的步骤）。
     */
    private List<String> pruneDepends(JsonNode node, Set<String> known, String self) {
        List<String> parts = toStringList(node);
        List<String> kept = new ArrayList<>();
        for (String part : parts) {
            if (!part.equals(self) && known.contains(part) && !kept.contains(part)) {
                kept.add(part);
            }
        }
        return kept;
    }

    /** JSON 数组 → 字符串列表 */
    private List<String> toStringList(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<String> list = new ArrayList<>();
        for (JsonNode item : node) {
            String text = item.asText("");
            if (!text.isBlank()) {
                list.add(text.strip());
            }
        }
        return list;
    }

    /** 归档类步骤判定：只看步骤标题里的落盘动作词 */
    private boolean isArchiveStep(String title) {
        if (title == null || title.isBlank()) {
            return false;
        }
        return title.contains("归档") || title.contains("保存") || title.contains("写入文件")
                || title.contains("落盘") || title.contains("存为");
    }

    /**
     * 过滤出真实存在的知识库 ID；模型没给或给了伪造 ID 时退回可用清单的第一个。
     *
     * <p>knowledge 步骤没有知识库 ID 时执行期只会报「未配置 knowledgeIds」并降级，
     * 静默丢掉整条检索链路，因此这里必须保证落库的计划一定带可用 ID。</p>
     */
    /** 知识库 ID 校验：必须真实存在且在允许清单内（绑定智能体时允许清单即绑定范围） */
    private List<String> usableKnowledgeIds(List<String> candidate, List<String> allowed) {
        List<KnowledgeDtos.KbView> all = knowledgeService.list();
        if (all == null || all.isEmpty()) {
            return List.of();
        }
        List<String> existing = all.stream().map(KnowledgeDtos.KbView::id).toList();
        if (allowed != null && !allowed.isEmpty()) {
            existing = allowed.stream().filter(existing::contains).toList();
        }
        if (existing.isEmpty()) {
            return List.of();
        }
        List<String> hits = candidate == null ? List.of()
                : candidate.stream().filter(existing::contains).toList();
        return hits.isEmpty() ? List.of(existing.get(0)) : hits;
    }

    /** 从工具参数里取字符串数组（模型可能把知识库 ID 写在 toolArgs 里） */
    private List<String> argsStringList(Object raw) {
        if (raw instanceof List<?> list) {
            List<String> result = new ArrayList<>();
            for (Object item : list) {
                if (item != null && !item.toString().isBlank()) {
                    result.add(item.toString().strip());
                }
            }
            return result;
        }
        if (raw instanceof String text && !text.isBlank()) {
            return List.of(text.strip());
        }
        return List.of();
    }

    /** JSON 对象 → Map（工具参数） */
    private Map<String, Object> toArgs(JsonNode node) {
        if (node == null || !node.isObject() || node.isEmpty()) {
            return Map.of();
        }
        try {
            return objectMapper.convertValue(node, new TypeReference<Map<String, Object>>() {
            });
        } catch (Exception e) {
            return Map.of();
        }
    }

    /** 交付步骤默认标记为需确认：产物对外交付属于「不可逆对外动作」的前置环节 */
    private boolean isDeliverRisky(String stepType) {
        return TaskPlan.PlanStep.TYPE_DELIVER.equals(stepType);
    }

    /**
     * 校验工具入参是否真的可执行。
     *
     * <p>大模型经常把「要做什么」当成参数值填进来（例如 code 里写
     * {@code "ls -R . ; 遍历检查记录类文件…"}），这种自然语言混排的伪脚本
     * 交给 shell 执行必然报错。这里对 code_run 做最小可执行性判定：
     * 含中文描述、或以说明性字眼为主的入参一律视为不可执行。</p>
     */
    private boolean hasUsableToolArgs(String toolName, Map<String, Object> args) {
        if (args == null || args.isEmpty()) {
            return false;
        }
        // 这些参数必须是真实的路径/命令，混入自然语言说明就必然执行失败
        Object code = args.getOrDefault("code", args.get("command"));
        if ("code_run".equals(toolName)) {
            return isExecutableScript(code);
        }
        if ("file_read".equals(toolName) || "file_write".equals(toolName)) {
            return isRealPath(args.get("path"));
        }
        // 其余内置工具只要求有入参，具体参数校验由工具自身在调用时给出明确报错
        return true;
    }

    /** 判断入参是否为可直接执行的脚本（不含中文等自然语言描述） */
    private boolean isExecutableScript(Object value) {
        String script = value == null ? "" : String.valueOf(value).strip();
        if (script.isEmpty()) {
            return false;
        }
        return !containsHan(script);
    }

    /**
     * 判断入参是否为真实路径。
     *
     * <p>模型常把「要读哪个文件」写成说明性文字填进 path，例如
     * {@code /（s1 清单中的检查记录文件路径，逐个读取）}。这类值交给文件系统
     * 只会得到「文件不存在」，因此规划阶段就降级，避免白跑一步。</p>
     */
    private boolean isRealPath(Object value) {
        String path = value == null ? "" : String.valueOf(value).strip();
        if (path.isEmpty() || containsHan(path)) {
            return false;
        }
        // 含通配符、省略号或多路径描述的都不是单一可读路径
        return !path.contains("*") && !path.contains("…") && !path.contains("...")
                && !path.contains(",") && !path.contains("；");
    }

    /** 是否含中文字符（自然语言说明的判定依据） */
    private boolean containsHan(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (Character.UnicodeScript.of(text.charAt(i)) == Character.UnicodeScript.HAN) {
                return true;
            }
        }
        return false;
    }

    /** 重试次数夹紧到 0~4：过多重试只会浪费预算 */
    private int clampRetries(int retries) {
        return Math.max(0, Math.min(retries, 4));
    }

    /* ============================================================
     * 预算读取
     * ============================================================ */

    private int readInt(String json, String field, int fallback) {
        JsonNode node = taskStore.parse(json);
        return node == null ? fallback : node.path(field).asInt(fallback);
    }

    private long readLong(String json, String field, long fallback) {
        JsonNode node = taskStore.parse(json);
        return node == null ? fallback : node.path(field).asLong(fallback);
    }
}

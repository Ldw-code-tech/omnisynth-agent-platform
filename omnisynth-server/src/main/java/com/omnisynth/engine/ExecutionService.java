package com.omnisynth.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.governance.GovernanceService;
import com.omnisynth.knowledge.KnowledgeDtos;
import com.omnisynth.knowledge.KnowledgeService;
import com.omnisynth.mcp.McpDtos;
import com.omnisynth.mcp.McpGatewayService;
import com.omnisynth.model.ModelDtos;
import com.omnisynth.model.ModelRouterService;
import com.omnisynth.workflow.WorkflowDsl;
import com.omnisynth.workflow.WorkflowDslService;
import com.omnisynth.workflow.WorkflowEntity;
import com.omnisynth.workflow.WorkflowRepository;
import com.omnisynth.workflow.WorkflowService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 运行引擎核心服务（P2-A）。
 *
 * <p>职责边界：</p>
 * <ul>
 *   <li>执行编排：按 DSL 拓扑顺序推进节点，串行执行、失败重试、超时/取消检查；</li>
 *   <li>HITL 停点：遇到人工确认节点立即挂起，生成待办，未确认不推进下游；</li>
 *   <li>状态持久化：执行与节点明细落库，支持断点恢复与历史回放；</li>
 *   <li>实时推送：节点状态变化经 {@link ExecutionEventHub} 以 SSE 推送前端；</li>
 *   <li>指标回写：执行结束后回写工作流运行次数、成功率与平均耗时。</li>
 * </ul>
 *
 * <p>二期首批采用「单实例线程池 + 进程内调度」实现可运行闭环；
 * 接入 Dify / LangGraph 后，节点执行体替换为真实调用，调度骨架保持不变。</p>
 */
@Service
public class ExecutionService {

    private static final Logger log = LoggerFactory.getLogger(ExecutionService.class);
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final ExecutionRepository executionRepository;
    private final ExecutionNodeRepository nodeRepository;
    private final HitlTaskRepository hitlTaskRepository;
    private final WorkflowRepository workflowRepository;
    private final WorkflowService workflowService;
    private final WorkflowDslService dslService;
    private final AuditService auditService;
    private final ExecutionEventHub eventHub;
    private final OmniProperties properties;
    private final ObjectMapper objectMapper;
    private final TaskExecutor engineExecutor;
    private final KnowledgeService knowledgeService;
    private final McpGatewayService mcpGatewayService;
    private final ModelRouterService modelRouterService;
    private final GovernanceService governanceService;
    /** Step 级 trace 采集器（T-M10-02）：工作流节点与任务步骤共用同一套采集口径 */
    private final TraceCollector traceCollector;
    /** 成本归因（T-M10-04）：工作流节点的模型 Token 同样按租户/用户/智能体记账 */
    private final com.omnisynth.developer.DeveloperService developerService;

    public ExecutionService(ExecutionRepository executionRepository,
                            ExecutionNodeRepository nodeRepository,
                            HitlTaskRepository hitlTaskRepository,
                            WorkflowRepository workflowRepository,
                            WorkflowService workflowService,
                            WorkflowDslService dslService,
                            AuditService auditService,
                            ExecutionEventHub eventHub,
                            OmniProperties properties,
                            ObjectMapper objectMapper,
                            @Qualifier("engineExecutor") TaskExecutor engineExecutor,
                            KnowledgeService knowledgeService,
                            McpGatewayService mcpGatewayService,
                            ModelRouterService modelRouterService,
                            GovernanceService governanceService,
                            TraceCollector traceCollector,
                            com.omnisynth.developer.DeveloperService developerService) {
        this.executionRepository = executionRepository;
        this.nodeRepository = nodeRepository;
        this.hitlTaskRepository = hitlTaskRepository;
        this.workflowRepository = workflowRepository;
        this.workflowService = workflowService;
        this.dslService = dslService;
        this.auditService = auditService;
        this.eventHub = eventHub;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.engineExecutor = engineExecutor;
        this.knowledgeService = knowledgeService;
        this.mcpGatewayService = mcpGatewayService;
        this.modelRouterService = modelRouterService;
        this.governanceService = governanceService;
        this.traceCollector = traceCollector;
        this.developerService = developerService;
    }

    /* ============================================================
     * 发起执行
     * ============================================================ */

    /** 运行已保存的工作流 */
    public ExecutionDtos.ExecutionDto run(String workflowId, ExecutionDtos.RunRequest request) {
        WorkflowEntity workflow = workflowService.require(workflowId);
        WorkflowDsl dsl = dslService.read(workflow);
        String trigger = firstNonBlank(request == null ? null : request.trigger(), workflow.getTriggerType(), "手动");
        Map<String, Object> input = request == null || request.input() == null ? Map.of() : request.input();
        return start(workflow.getId(), workflow.getName(), dsl, trigger, input);
    }

    /**
     * 编辑器内联试运行。
     *
     * <p>不要求先保存，直接把当前画布 DSL 冻结到执行记录中，
     * 用于「改完立即验证」的调试场景。</p>
     */
    public ExecutionDtos.ExecutionDto runInline(ExecutionDtos.InlineRunRequest request) {
        if (request == null || request.dsl() == null) {
            throw BizException.badRequest("缺少画布 DSL");
        }
        String name = firstNonBlank(request.name(), "内联调试流程");
        Map<String, Object> input = request.input() == null ? Map.of() : request.input();
        return start("inline", name, request.dsl(), "手动", input);
    }

    /** 落库执行与节点明细，然后提交线程池异步推进 */
    private ExecutionDtos.ExecutionDto start(String workflowId, String workflowName, WorkflowDsl dsl,
                                             String trigger, Map<String, Object> input) {
        // 运行时治理：只拦用户输入，违规抛错中断本次执行，不产生执行记录
        governanceService.enforceRuntime("工作流执行", toJson(input));
        WorkflowDsl.ValidationResult validation = dslService.validate(dsl);
        if (!validation.valid()) {
            throw BizException.badRequest("流程校验未通过：" + String.join("；", validation.errors()));
        }

        List<WorkflowDsl.DslNode> ordered = dslService.orderedNodes(dsl);
        String executionId = Ids.next("ex");
        String actor = ActorContext.get();

        ExecutionEntity execution = new ExecutionEntity();
        execution.setId(executionId);
        execution.setWorkflowId(workflowId);
        execution.setWorkflowName(workflowName);
        execution.setStatus("RUNNING");
        execution.setTriggerType(trigger);
        execution.setInitiator(actor);
        execution.setInputJson(toJson(input));
        execution.setDslJson(toJson(dsl));
        execution.setTotalNodes(ordered.size());
        execution.setFinishedNodes(0);
        execution.setStartedAt(LocalDateTime.now());
        execution.setTenantId("t-1");
        executionRepository.save(execution);

        List<ExecutionNodeEntity> nodeRows = new ArrayList<>();
        int seq = 1;
        for (WorkflowDsl.DslNode node : ordered) {
            ExecutionNodeEntity row = new ExecutionNodeEntity();
            row.setId(Ids.next("exn"));
            row.setExecutionId(executionId);
            row.setNodeId(node.id());
            row.setNodeType(node.type());
            row.setNodeLabel(firstNonBlank(node.label(), node.id()));
            row.setSeq(seq++);
            row.setStatus("PENDING");
            nodeRows.add(row);
        }
        nodeRepository.saveAll(nodeRows);

        auditService.success("执行工作流", workflowName, "工作流",
                executionId + " · " + trigger + " 触发 · 共 " + ordered.size() + " 个节点");
        publish(executionId, "snapshot", detail(executionId));

        // 异步推进：HTTP 请求立即返回 executionId，前端通过 SSE / 轮询获取进度
        engineExecutor.execute(() -> execute(executionId));
        return detail(executionId);
    }

    /* ============================================================
     * 执行主循环（运行在 engineExecutor 线程）
     * ============================================================ */

    private void execute(String executionId) {
        ExecutionEntity execution = executionRepository.findById(executionId).orElse(null);
        if (execution == null) {
            return;
        }
        WorkflowDsl dsl = readDsl(execution);
        List<WorkflowDsl.DslNode> ordered = dslService.orderedNodes(dsl);

        for (WorkflowDsl.DslNode node : ordered) {
            // 每次推进前重读执行状态：用户取消或人工驳回后立即停止
            ExecutionEntity current = executionRepository.findById(executionId).orElse(null);
            if (current == null || isTerminal(current.getStatus())) {
                return;
            }
            ExecutionNodeEntity row = nodeRepository
                    .findByExecutionIdAndNodeId(executionId, node.id()).orElse(null);
            if (row == null || isFinished(row.getStatus())) {
                continue;
            }

            markRunning(current, row);
            long delay = simulateDelay(node);
            sleep(delay);

            // 模拟执行期间可能被取消，唤醒后再次确认
            current = executionRepository.findById(executionId).orElse(null);
            if (current == null || "CANCELLED".equals(current.getStatus())) {
                return;
            }

            // 人工确认节点：挂起执行，等待确认后从断点继续
            if ("hitl".equals(node.type())) {
                suspendForHitl(current, node, row);
                return;
            }

            String nodeType = node.type() == null ? "" : node.type();
            int maxRetries = intConfig(node, "maxRetries", properties.getEngine().getDefaultMaxRetries());
            int attempt = 0;
            boolean failed = false;
            String errorMessage = null;
            String outputJson = null;
            // trace 采集（T-M10-02）：本轮最后一次真实调用的记录，成功/失败都随节点行一起落库
            NodeCall call = null;

            if ("model".equals(nodeType) || "agent".equals(nodeType)) {
                // 大模型 / 智能体节点：经 P2-D 模型路由调用 LiteLLM，并复用知识库上下文
                while (true) {
                    try {
                        call = executeLlmNode(node, current);
                        outputJson = call.outputJson();
                        failed = false;
                        break;
                    } catch (Exception e) {
                        errorMessage = e.getMessage();
                        if (attempt < maxRetries) {
                            attempt++;
                            sleep(Math.max(80, delay / 3));
                            row.setRetryCount(attempt);
                            nodeRepository.save(row);
                            publish(executionId, "node", nodeDto(row));
                            continue;
                        }
                        failed = true;
                        break;
                    }
                }
            } else if ("knowledge".equals(nodeType)) {
                // 知识检索节点：调用 P2-B 知识库服务，输出命中片段与引用来源
                try {
                    call = executeKnowledgeNode(node, current);
                    outputJson = call.outputJson();
                } catch (Exception e) {
                    failed = true;
                    errorMessage = e.getMessage();
                }
            } else if ("tool".equals(nodeType)) {
                // 工具节点：经 P2-C MCP 网关调用企业系统，失败按节点配置重试
                while (true) {
                    try {
                        call = executeToolNode(node);
                        outputJson = call.outputJson();
                        failed = false;
                        break;
                    } catch (Exception e) {
                        errorMessage = e.getMessage();
                        if (attempt < maxRetries) {
                            attempt++;
                            sleep(Math.max(80, delay / 3));
                            row.setRetryCount(attempt);
                            nodeRepository.save(row);
                            publish(executionId, "node", nodeDto(row));
                            continue;
                        }
                        failed = true;
                        break;
                    }
                }
            } else {
                // 触发 / 控制 / 输出节点：暂以模拟推进为主
                failed = shouldSimulateFailure(node);
                while (failed && attempt < maxRetries) {
                    attempt++;
                    sleep(Math.max(80, delay / 3));
                    // 第二次尝试视为恢复成功：真实环境由重试策略决定
                    failed = false;
                    row.setRetryCount(attempt);
                    nodeRepository.save(row);
                    publish(executionId, "node", nodeDto(row));
                }
                if (!failed) {
                    outputJson = defaultOutput(node);
                }
            }

            // trace 与节点终态同一行落库：先写 trace 再写终态，避免终态先落导致 trace 变成「事后补写」
            applyTrace(row, call, errorMessage, current);
            if (failed) {
                markFailed(executionId, current, row,
                        errorMessage != null ? errorMessage : "节点执行失败（已重试 " + attempt + " 次）");
                return;
            }
            markSuccess(executionId, row, outputJson);
        }

        finishSuccess(executionId);
    }

    /**
     * 把一次节点调用的 trace 写入节点行（T-M10-02）。
     *
     * <p>只做「内存写入」，不单独落库：调用方紧接着会写节点终态并保存，
     * 因此不会产生第二条写入口。trace 是旁路观测，任何异常只记日志。</p>
     */
    private void applyTrace(ExecutionNodeEntity row, NodeCall call, String errorMessage,
                            ExecutionEntity execution) {
        if (row == null) {
            return;
        }
        String error = errorMessage != null ? errorMessage : (call == null ? null : call.traceCall().error());
        if (call == null && error == null) {
            return;
        }
        try {
            TraceCollector.TraceCall trace = call != null
                    ? call.toTraceCall(error)
                    : new TraceCollector.TraceCall(TraceCollector.TYPE_CONTROL, row.getNodeLabel(),
                            0, 0, null, null, error, null, 0);
            traceCollector.applyTo(row, trace, execution == null ? null : execution.getTenantId(),
                    execution == null ? null : execution.getInitiator(),
                    execution == null ? null : execution.getAgentId());
        } catch (Exception e) {
            log.warn("节点 trace 采集失败（不影响执行）：executionId={} nodeId={} 原因：{}",
                    row.getExecutionId(), row.getNodeId(), e.getMessage());
        }
        // Token 成本归因（T-M10-04）：只有模型节点带 token，失败调用同样计入（下游已扣费）
        if (call != null && (call.traceCall().promptTokens() > 0 || call.traceCall().completionTokens() > 0)) {
            try {
                String actor = execution == null ? null : execution.getInitiator();
                developerService.attributeTokens(row.getExecutionId(),
                        execution == null ? null : execution.getAgentId(),
                        developerService.userIdOf(actor),
                        execution == null ? null : execution.getTenantId(),
                        call.traceCall().promptTokens(), call.traceCall().completionTokens());
            } catch (Exception e) {
                log.warn("工作流 Token 归因失败（不影响执行）：executionId={} 原因：{}",
                        row.getExecutionId(), e.getMessage());
            }
        }
    }

    /**
     * 一次节点调用产生的 trace 载荷。
     *
     * <p>把「调用类型 + 目标 + token + 入参出参」在执行体里一并带回主循环：
     * 主循环才知道 executionId / nodeId，执行体只知道被调了什么。</p>
     *
     * @param traceCall 采集记录
     * @param outputJson 节点输出（与 trace 的 output 可能不同，后者为摘要）
     */
    private record NodeCall(TraceCollector.TraceCall traceCall, String outputJson) {

        /** 失败时补上错误信息；成功则原样返回 */
        TraceCollector.TraceCall toTraceCall(String error) {
            if (error == null) {
                return traceCall;
            }
            return new TraceCollector.TraceCall(traceCall.type(), traceCall.target(),
                    traceCall.promptTokens(), traceCall.completionTokens(), traceCall.input(),
                    traceCall.output(), error, traceCall.traceId(), traceCall.latencyMs());
        }
    }

    /** 节点进入运行态：更新节点与执行记录的当前节点，并推送事件 */
    private void markRunning(ExecutionEntity execution, ExecutionNodeEntity row) {
        row.setStatus("RUNNING");
        row.setStartedAt(LocalDateTime.now());
        nodeRepository.save(row);

        execution.setCurrentNodeId(row.getNodeId());
        execution.setCurrentNodeLabel(row.getNodeLabel());
        executionRepository.save(execution);

        publish(execution.getId(), "node", nodeDto(row));
    }

    /** 节点成功：累计完成数并推送；outputJson 由各节点类型写入（知识片段、工具返回等） */
    private void markSuccess(String executionId, ExecutionNodeEntity row, String outputJson) {
        row.setStatus("SUCCESS");
        row.setFinishedAt(LocalDateTime.now());
        row.setDurationMs(duration(row.getStartedAt(), row.getFinishedAt()));
        row.setOutputJson(outputJson == null || outputJson.isBlank()
                ? "{\"result\":\"ok\",\"node\":\"" + row.getNodeId() + "\"}"
                : outputJson);
        nodeRepository.save(row);

        ExecutionEntity execution = executionRepository.findById(executionId).orElse(null);
        if (execution != null && !isTerminal(execution.getStatus())) {
            execution.setFinishedNodes(execution.getFinishedNodes() + 1);
            executionRepository.save(execution);
            publish(executionId, "node", nodeDto(row));
            publish(executionId, "snapshot", detail(executionId));
        }
    }

    /** 节点失败：终止流程，并回写工作流失败指标 */
    private void markFailed(String executionId, ExecutionEntity execution,
                            ExecutionNodeEntity row, String message) {
        row.setStatus("FAILED");
        row.setFinishedAt(LocalDateTime.now());
        row.setDurationMs(duration(row.getStartedAt(), row.getFinishedAt()));
        row.setErrorMessage(message);
        nodeRepository.save(row);

        execution.setStatus("FAILED");
        execution.setErrorMessage(message);
        execution.setFinishedAt(LocalDateTime.now());
        execution.setDurationMs(duration(execution.getStartedAt(), execution.getFinishedAt()));
        executionRepository.save(execution);

        publish(executionId, "node", nodeDto(row));
        publish(executionId, "done", detail(executionId));
        eventHub.complete(executionId);
        updateWorkflowStats(execution, false);
        auditService.success("工作流执行失败", execution.getWorkflowName(), "工作流",
                executionId + " · " + message);
    }

    /** 全部节点完成：执行成功，回写指标并关闭事件流 */
    private void finishSuccess(String executionId) {
        ExecutionEntity execution = executionRepository.findById(executionId).orElse(null);
        if (execution == null || isTerminal(execution.getStatus())) {
            return;
        }
        execution.setStatus("SUCCESS");
        execution.setCurrentNodeId(null);
        execution.setCurrentNodeLabel("已结束");
        execution.setFinishedAt(LocalDateTime.now());
        execution.setDurationMs(duration(execution.getStartedAt(), execution.getFinishedAt()));
        execution.setFinishedNodes(execution.getTotalNodes());
        execution.setOutputJson("{\"status\":\"SUCCESS\",\"finishedNodes\":" + execution.getTotalNodes() + "}");
        executionRepository.save(execution);

        publish(executionId, "done", detail(executionId));
        eventHub.complete(executionId);
        updateWorkflowStats(execution, true);
        auditService.success("工作流执行成功", execution.getWorkflowName(), "工作流",
                executionId + " · 耗时 " + execution.getDurationMs() + "ms");
    }

    /* ============================================================
     * HITL 挂起与恢复
     * ============================================================ */

    /** 挂起：节点置 WAITING，执行置 WAITING_HITL，生成待确认任务 */
    private void suspendForHitl(ExecutionEntity execution, WorkflowDsl.DslNode node, ExecutionNodeEntity row) {
        row.setStatus("WAITING");
        nodeRepository.save(row);

        execution.setStatus("WAITING_HITL");
        execution.setHitlNodeId(node.id());
        execution.setHitlApproved(null);
        execution.setCurrentNodeId(node.id());
        execution.setCurrentNodeLabel(row.getNodeLabel());
        executionRepository.save(execution);

        int timeoutMinutes = intConfig(node, "timeout", 15);
        HitlTaskEntity task = new HitlTaskEntity();
        task.setId(Ids.next("hitl"));
        task.setExecutionId(execution.getId());
        task.setNodeId(node.id());
        task.setTitle("人工确认：" + row.getNodeLabel());
        task.setAgentName(stringConfig(node, "agentName", ""));
        task.setWorkflowName(execution.getWorkflowName());
        task.setRisk(stringConfig(node, "risk", "高"));
        task.setApplicant(execution.getInitiator());
        task.setCreatedAt(LocalDateTime.now());
        task.setDeadline(LocalDateTime.now().plusMinutes(timeoutMinutes));
        task.setPayload(buildPayload(execution, node));
        task.setStatus("待确认");
        hitlTaskRepository.save(task);

        publish(execution.getId(), "node", nodeDto(row));
        publish(execution.getId(), "hitl", toHitl(task));
        publish(execution.getId(), "snapshot", detail(execution.getId()));
        auditService.success("进入人工确认", execution.getWorkflowName(), "工作流",
                execution.getId() + " · 节点 " + row.getNodeLabel());
    }

    /**
     * 人工确认决策：通过则从断点继续，驳回则终止流程。
     *
     * <p>此处刻意不加 @Transactional：每一步 save 独立提交，
     * 保证异步线程启动时能读到最新的节点状态，避免重复挂起。</p>
     */
    public ExecutionDtos.ExecutionDto resume(String executionId, ExecutionDtos.ResumeRequest request) {
        ExecutionEntity execution = executionRepository.findById(executionId)
                .orElseThrow(() -> BizException.notFound("执行记录不存在：" + executionId));
        if (!"WAITING_HITL".equals(execution.getStatus())) {
            throw BizException.conflict("当前执行不在待确认状态，无法恢复");
        }
        String nodeId = execution.getHitlNodeId();
        ExecutionNodeEntity row = nodeRepository.findByExecutionIdAndNodeId(executionId, nodeId)
                .orElseThrow(() -> BizException.notFound("待确认节点不存在：" + nodeId));
        HitlTaskEntity task = hitlTaskRepository
                .findByExecutionIdAndNodeIdAndStatus(executionId, nodeId, "待确认")
                .orElseThrow(() -> BizException.conflict("待确认任务已被处理，请刷新后重试"));

        String opinion = request == null ? "" : firstNonBlank(request.opinion(), "");
        boolean approved = request != null && request.approved();

        task.setStatus(approved ? "已确认" : "已驳回");
        task.setOpinion(opinion);
        task.setDecidedBy(ActorContext.get());
        task.setDecidedAt(LocalDateTime.now());
        hitlTaskRepository.save(task);

        execution.setHitlApproved(approved);
        execution.setHitlOpinion(opinion);
        executionRepository.save(execution);

        if (!approved) {
            row.setStatus("FAILED");
            row.setFinishedAt(LocalDateTime.now());
            row.setDurationMs(duration(row.getStartedAt(), row.getFinishedAt()));
            row.setErrorMessage("人工确认驳回");
            nodeRepository.save(row);

            execution.setStatus("FAILED");
            execution.setErrorMessage("人工确认驳回" + (opinion.isBlank() ? "" : "：" + opinion));
            execution.setFinishedAt(LocalDateTime.now());
            execution.setDurationMs(duration(execution.getStartedAt(), execution.getFinishedAt()));
            executionRepository.save(execution);

            publish(executionId, "done", detail(executionId));
            eventHub.complete(executionId);
            updateWorkflowStats(execution, false);
            auditService.success("人工确认驳回", execution.getWorkflowName(), "工作流",
                    executionId + " · " + opinion);
            return detail(executionId);
        }

        // 通过：节点置成功，从断点继续执行剩余节点
        row.setStatus("SUCCESS");
        row.setFinishedAt(LocalDateTime.now());
        row.setDurationMs(duration(row.getStartedAt(), row.getFinishedAt()));
        nodeRepository.save(row);

        execution.setStatus("RUNNING");
        execution.setHitlNodeId(null);
        execution.setFinishedNodes(execution.getFinishedNodes() + 1);
        executionRepository.save(execution);

        publish(executionId, "node", nodeDto(row));
        publish(executionId, "snapshot", detail(executionId));
        auditService.success("人工确认通过", execution.getWorkflowName(), "工作流",
                executionId + " · " + opinion);

        engineExecutor.execute(() -> execute(executionId));
        return detail(executionId);
    }

    /** 取消执行：无论运行中还是待确认，都立即终止并清理待办 */
    public ExecutionDtos.ExecutionDto cancel(String executionId) {
        ExecutionEntity execution = executionRepository.findById(executionId)
                .orElseThrow(() -> BizException.notFound("执行记录不存在：" + executionId));
        if (isTerminal(execution.getStatus())) {
            throw BizException.conflict("执行已结束，无需取消");
        }

        execution.setStatus("CANCELLED");
        execution.setErrorMessage("发起人取消执行");
        execution.setFinishedAt(LocalDateTime.now());
        execution.setDurationMs(duration(execution.getStartedAt(), execution.getFinishedAt()));
        executionRepository.save(execution);

        for (ExecutionNodeEntity row : nodeRepository.findByExecutionIdOrderBySeqAsc(executionId)) {
            if (!isFinished(row.getStatus()) && !"FAILED".equals(row.getStatus())) {
                row.setStatus("SKIPPED");
                nodeRepository.save(row);
            }
        }
        if (execution.getHitlNodeId() != null) {
            hitlTaskRepository.findByExecutionIdAndNodeIdAndStatus(executionId, execution.getHitlNodeId(), "待确认")
                    .ifPresent(task -> {
                        task.setStatus("已取消");
                        task.setDecidedBy(ActorContext.get());
                        task.setDecidedAt(LocalDateTime.now());
                        hitlTaskRepository.save(task);
                    });
        }

        publish(executionId, "done", detail(executionId));
        eventHub.complete(executionId);
        auditService.success("取消执行", execution.getWorkflowName(), "工作流", executionId);
        return detail(executionId);
    }

    /* ============================================================
     * 查询与事件订阅
     * ============================================================ */

    /** 执行详情：节点状态 + HITL 摘要 + 进度 */
    @Transactional(readOnly = true)
    public ExecutionDtos.ExecutionDto detail(String executionId) {
        ExecutionEntity execution = executionRepository.findById(executionId)
                .orElseThrow(() -> BizException.notFound("执行记录不存在：" + executionId));
        List<ExecutionDtos.NodeDto> nodes = nodeRepository.findByExecutionIdOrderBySeqAsc(executionId)
                .stream().map(this::nodeDto).toList();
        Optional<HitlTaskEntity> hitl = execution.getHitlNodeId() == null
                ? Optional.empty()
                : hitlTaskRepository.findByExecutionIdAndNodeIdAndStatus(
                        executionId, execution.getHitlNodeId(), "待确认");

        return new ExecutionDtos.ExecutionDto(
                execution.getId(),
                execution.getWorkflowId(),
                execution.getWorkflowName(),
                execution.getStatus(),
                statusText(execution.getStatus()),
                execution.getTriggerType(),
                execution.getInitiator(),
                execution.getCurrentNodeId(),
                execution.getCurrentNodeLabel(),
                execution.progress(),
                execution.getTotalNodes(),
                execution.getFinishedNodes(),
                format(execution.getStartedAt()),
                format(execution.getFinishedAt()),
                execution.getDurationMs(),
                execution.getErrorMessage(),
                nodes,
                hitl.map(this::toHitl).orElse(null));
    }

    /**
     * 执行回放。
     *
     * <p>返回执行时冻结的 DSL 快照与按序节点轨迹，即使流程后续被修改，
     * 也能完整复现当时的执行路径与节点输出。</p>
     */
    @Transactional(readOnly = true)
    public ExecutionDtos.ReplayView replay(String executionId) {
        ExecutionEntity execution = executionRepository.findById(executionId)
                .orElseThrow(() -> BizException.notFound("执行记录不存在：" + executionId));
        List<ExecutionDtos.ReplayNode> nodes = nodeRepository.findByExecutionIdOrderBySeqAsc(executionId)
                .stream()
                .map(node -> new ExecutionDtos.ReplayNode(
                        node.getNodeId(),
                        node.getNodeType(),
                        node.getNodeLabel(),
                        node.getSeq(),
                        node.getStatus(),
                        format(node.getStartedAt()),
                        format(node.getFinishedAt()),
                        node.getDurationMs(),
                        node.getRetryCount(),
                        node.getErrorMessage(),
                        parseJson(node.getOutputJson())))
                .toList();
        return new ExecutionDtos.ReplayView(
                execution.getId(),
                execution.getWorkflowId(),
                execution.getWorkflowName(),
                execution.getStatus(),
                execution.getInitiator(),
                format(execution.getStartedAt()),
                format(execution.getFinishedAt()),
                execution.getDurationMs(),
                parseJson(execution.getDslJson()),
                nodes);
    }

    private JsonNode parseJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }

    /** 执行列表：支持按工作流、状态与「只看我的」筛选 */
    @Transactional(readOnly = true)
    public List<ExecutionDtos.ExecutionDto> list(String workflowId, String status, boolean mine, String actor) {
        List<ExecutionEntity> list;
        if (workflowId != null && !workflowId.isBlank()) {
            list = executionRepository.findTop50ByWorkflowIdOrderByStartedAtDesc(workflowId);
        } else if (status != null && !status.isBlank()) {
            list = executionRepository.findTop50ByStatusOrderByStartedAtDesc(status);
        } else if (mine) {
            list = executionRepository.findTop50ByInitiatorOrderByStartedAtDesc(actor);
        } else {
            list = executionRepository.findTop50ByOrderByStartedAtDesc();
        }
        return list.stream().map(e -> detail(e.getId())).toList();
    }

    /** 订阅执行事件：连接建立后先推一次快照，避免前端等待首个事件 */
    @Transactional(readOnly = true)
    public SseEmitter subscribe(String executionId) {
        if (!executionRepository.existsById(executionId)) {
            throw BizException.notFound("执行记录不存在：" + executionId);
        }
        SseEmitter emitter = eventHub.subscribe(executionId);
        try {
            emitter.send(SseEmitter.event().name("snapshot").data(detail(executionId)));
        } catch (Exception e) {
            // 初始快照发送失败不阻断订阅，前端可从轮询接口兜底
            log.debug("初始快照发送失败：{}", executionId);
        }
        return emitter;
    }

    /** HITL 待办列表（我的待确认） */
    @Transactional(readOnly = true)
    public List<ExecutionDtos.HitlDto> pendingHitl() {
        return hitlTaskRepository.findByStatusOrderByCreatedAtDesc("待确认")
                .stream().map(this::toHitl).toList();
    }

    /** 通过待办 ID 处理确认（供「我的工作」页面直接操作） */
    public ExecutionDtos.ExecutionDto decideHitlTask(String taskId, ExecutionDtos.ResumeRequest request) {
        HitlTaskEntity task = hitlTaskRepository.findById(taskId)
                .orElseThrow(() -> BizException.notFound("待确认任务不存在：" + taskId));
        return resume(task.getExecutionId(), request);
    }

    /* ============================================================
     * 内部工具
     * ============================================================ */

    private WorkflowDsl readDsl(ExecutionEntity execution) {
        try {
            return objectMapper.readValue(execution.getDslJson(), WorkflowDsl.class);
        } catch (Exception e) {
            throw new BizException(500, "执行快照 DSL 解析失败");
        }
    }

    private void publish(String executionId, String type, Object data) {
        eventHub.publish(executionId, type, data);
    }

    private ExecutionDtos.NodeDto nodeDto(ExecutionNodeEntity row) {
        return new ExecutionDtos.NodeDto(
                row.getNodeId(), row.getNodeType(), row.getNodeLabel(), row.getSeq(), row.getStatus(),
                format(row.getStartedAt()), format(row.getFinishedAt()), row.getDurationMs(),
                row.getRetryCount(), row.getErrorMessage());
    }

    private ExecutionDtos.HitlDto toHitl(HitlTaskEntity task) {
        return new ExecutionDtos.HitlDto(
                task.getId(), task.getNodeId(), task.getTitle(), task.getWorkflowName(),
                task.getApplicant(), task.getRisk(), format(task.getCreatedAt()),
                format(task.getDeadline()), task.getPayload(), task.getStatus(), task.getOpinion());
    }

    /** 生成确认载荷：入参 + 节点配置，便于确认人判断上下文 */
    private String buildPayload(ExecutionEntity execution, WorkflowDsl.DslNode node) {
        String input = execution.getInputJson() == null ? "{}" : execution.getInputJson();
        String config = node.config() == null ? "{}" : toJson(node.config());
        return "{\"input\":" + input + ",\"nodeConfig\":" + config + "}";
    }

    /** 模拟节点耗时：接入真实引擎后由实际调用耗时取代 */
    private long simulateDelay(WorkflowDsl.DslNode node) {
        long base = properties.getEngine().getNodeDelayMs();
        Object configured = node.config() == null ? null : node.config().get("durationMs");
        if (configured instanceof Number number) {
            return Math.max(0, number.longValue());
        }
        int jitter = Math.abs(String.valueOf(node.id()).hashCode()) % 260;
        return switch (node.type() == null ? "" : node.type()) {
            case "trigger" -> Math.max(60, base / 3);
            case "hitl" -> 0;
            case "tool", "output" -> base + jitter;
            case "model" -> base * 2 + jitter;
            default -> base + jitter / 2;
        };
    }

    /** 失败演练：节点配置 simulateFail=true 或名称含「失败演练」时触发一次失败 */
    private boolean shouldSimulateFailure(WorkflowDsl.DslNode node) {
        if (node.config() != null && Boolean.TRUE.equals(node.config().get("simulateFail"))) {
            return true;
        }
        return node.label() != null && node.label().contains("失败演练");
    }

    /* ============================================================
     * P2-B / P2-C 节点执行：知识检索与工具调用
     * ============================================================ */

    /** 知识检索节点：按配置的知识库与查询执行检索，输出命中片段与引用来源 */
    private NodeCall executeKnowledgeNode(WorkflowDsl.DslNode node, ExecutionEntity execution) {
        List<String> kbIds = knowledgeIds(node);
        String query = nodeQuery(node, execution);
        int topK = intConfig(node, "topK", properties.getKnowledge().getDefaultTopK());
        long start = System.currentTimeMillis();
        List<KnowledgeDtos.HitView> hits = knowledgeService.retrieveForRuntime(kbIds, query, topK);
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("query", query);
        output.put("knowledgeBaseIds", kbIds);
        output.put("hitCount", hits.size());
        output.put("hits", hits);
        return new NodeCall(new TraceCollector.TraceCall(TraceCollector.TYPE_KNOWLEDGE,
                String.join(",", kbIds), 0, 0, query,
                "命中 " + hits.size() + " 条：" + hits.stream().map(KnowledgeDtos.HitView::docName)
                        .distinct().limit(5).toList(),
                null, null, System.currentTimeMillis() - start),
                toJson(output));
    }

    /** 工具节点：通过 MCP 网关调用企业系统，返回调用结果（含 traceId 与耗时） */
    private NodeCall executeToolNode(WorkflowDsl.DslNode node) {
        String service = stringConfig(node, "service", "");
        if (service.isBlank()) {
            throw BizException.badRequest("tool 节点缺少 service 配置");
        }
        String tool = stringConfig(node, "tool", "");
        Map<String, Object> params = mapConfig(node, "params");
        long start = System.currentTimeMillis();
        McpDtos.InvokeResult result = mcpGatewayService.invokeByRef(service, tool, params);
        String target = service + "." + tool;
        String error = result.ok() ? null : result.error();
        long latency = result.latencyMs() > 0 ? result.latencyMs() : System.currentTimeMillis() - start;
        return new NodeCall(new TraceCollector.TraceCall(TraceCollector.TYPE_TOOL, target, 0, 0,
                params, result.ok() ? result.result() : null, error, result.traceId(), latency),
                toJson(result));
    }

    /** 大模型 / 智能体节点：经 P2-D 模型路由调用 LiteLLM，知识库上下文由路由服务统一注入 */
    private NodeCall executeLlmNode(WorkflowDsl.DslNode node, ExecutionEntity execution) {
        String nodeType = node.type() == null ? "" : node.type();
        String modelRef = stringConfig(node, "model", properties.getLlm().getDefaultModel());
        String prompt = promptOf(node, execution);
        String system = systemPromptOf(node, nodeType);
        int topK = intConfig(node, "topK", properties.getKnowledge().getDefaultTopK());
        Double temperature = doubleConfig(node, "temperature");
        Integer maxTokens = intConfigObject(node, "maxTokens");
        long start = System.currentTimeMillis();
        ModelDtos.ChatResult result = modelRouterService.chat(
                modelRef, system, prompt, knowledgeIds(node), topK, temperature, maxTokens);
        String modelName = result.modelName() == null || result.modelName().isBlank() ? modelRef : result.modelName();
        long promptTokens = result.usage() == null ? 0 : result.usage().promptTokens();
        long completionTokens = result.usage() == null ? 0 : result.usage().completionTokens();
        return new NodeCall(new TraceCollector.TraceCall(TraceCollector.TYPE_MODEL, modelName,
                promptTokens, completionTokens, prompt, result.content(), null, null,
                System.currentTimeMillis() - start),
                toJson(result));
    }

    /** 读取用户提示：优先 prompt / userPrompt，其次 query 与执行入参 */
    private String promptOf(WorkflowDsl.DslNode node, ExecutionEntity execution) {
        if (node.config() != null) {
            for (String key : List.of("prompt", "userPrompt")) {
                Object value = node.config().get(key);
                if (value != null && !value.toString().isBlank()) {
                    return value.toString();
                }
            }
        }
        String fromInput = nodeQuery(node, execution);
        return fromInput.isBlank() ? "请根据当前任务给出结果。" : fromInput;
    }

    /** 读取系统提示：智能体节点默认注入数字员工人设 */
    private String systemPromptOf(WorkflowDsl.DslNode node, String nodeType) {
        String configured = stringConfig(node, "systemPrompt", "");
        if (!configured.isBlank()) {
            return configured;
        }
        if ("agent".equals(nodeType)) {
            String agentName = stringConfig(node, "agentName", "企业数字员工");
            return "你是企业数字员工「" + agentName + "」，请用中文给出可执行、简洁的回答，涉及制度时注明依据。";
        }
        return "你是企业智能助手，请用中文回答，必要时给出结构化要点。";
    }

    /** 读取可选浮点配置，非法值返回 null 由路由层使用默认温度 */
    private Double doubleConfig(WorkflowDsl.DslNode node, String key) {
        Object value = node.config() == null ? null : node.config().get(key);
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        if (value instanceof String text) {
            try {
                return Double.parseDouble(text.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    /** 读取可选整数配置，非法值返回 null 由路由层使用默认值 */
    private Integer intConfigObject(WorkflowDsl.DslNode node, String key) {
        Object value = node.config() == null ? null : node.config().get(key);
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text) {
            try {
                return Integer.parseInt(text.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    /** 读取节点配置的知识库 ID：支持数组 knowledgeBaseIds 与单值 knowledgeBaseId */
    private List<String> knowledgeIds(WorkflowDsl.DslNode node) {
        if (node.config() == null) {
            return List.of();
        }
        Object value = node.config().get("knowledgeBaseIds");
        if (value == null) {
            value = node.config().get("knowledgeBaseId");
        }
        if (value instanceof List<?> list) {
            return list.stream().map(String::valueOf).filter(text -> !text.isBlank()).toList();
        }
        if (value instanceof String text) {
            List<String> ids = new ArrayList<>();
            for (String part : text.split(",")) {
                if (!part.isBlank()) {
                    ids.add(part.trim());
                }
            }
            return ids;
        }
        return List.of();
    }

    /** 读取检索查询：优先节点配置 query，其次从执行入参提取常见问法 */
    private String nodeQuery(WorkflowDsl.DslNode node, ExecutionEntity execution) {
        if (node.config() != null) {
            Object configured = node.config().get("query");
            if (configured != null && !configured.toString().isBlank()) {
                return configured.toString();
            }
        }
        try {
            String raw = execution.getInputJson();
            if (raw == null || raw.isBlank()) {
                return "";
            }
            JsonNode root = objectMapper.readTree(raw);
            for (String key : List.of("query", "question", "content", "input")) {
                if (root.hasNonNull(key) && !root.get(key).asText().isBlank()) {
                    return root.get(key).asText();
                }
            }
            return root.isEmpty() ? "" : root.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** 读取 Map 型节点配置，非 Map 时返回空表 */
    @SuppressWarnings("unchecked")
    private Map<String, Object> mapConfig(WorkflowDsl.DslNode node, String key) {
        Object value = node.config() == null ? null : node.config().get(key);
        if (value instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        return Map.of();
    }

    /** 普通节点默认输出：保持与原一期的结构一致 */
    private String defaultOutput(WorkflowDsl.DslNode node) {
        return "{\"result\":\"ok\",\"node\":\"" + node.id() + "\"}";
    }

    /** 读取数值型节点配置，非法值回退默认值 */
    private int intConfig(WorkflowDsl.DslNode node, String key, int fallback) {
        Object value = node.config() == null ? null : node.config().get(key);
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text) {
            try {
                return Integer.parseInt(text.trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    private String stringConfig(WorkflowDsl.DslNode node, String key, String fallback) {
        Object value = node.config() == null ? null : node.config().get(key);
        return value == null || value.toString().isBlank() ? fallback : value.toString();
    }

    /** 执行结束后回写工作流运行指标（内联调试不计数） */
    private void updateWorkflowStats(ExecutionEntity execution, boolean success) {
        if (execution.getWorkflowId() == null || execution.getWorkflowId().startsWith("inline")) {
            return;
        }
        WorkflowEntity workflow = workflowRepository.findById(execution.getWorkflowId()).orElse(null);
        if (workflow == null) {
            return;
        }
        long runs = workflow.getRuns() + 1;
        double rate = (workflow.getSuccessRate() * (runs - 1) + (success ? 100.0 : 0.0)) / runs;
        long avg = (workflow.getAvgCostMs() * (runs - 1) + execution.getDurationMs()) / runs;
        workflow.setRuns(runs);
        workflow.setSuccessRate(Math.round(rate * 10) / 10.0);
        workflow.setAvgCostMs(avg);
        workflow.setUpdatedAt(LocalDateTime.now());
        workflowRepository.save(workflow);
    }

    private boolean isFinished(String nodeStatus) {
        return "SUCCESS".equals(nodeStatus) || "SKIPPED".equals(nodeStatus);
    }

    private boolean isTerminal(String status) {
        return "SUCCESS".equals(status) || "FAILED".equals(status) || "CANCELLED".equals(status);
    }

    private String statusText(String status) {
        return switch (status) {
            case "RUNNING" -> "运行中";
            case "WAITING_HITL" -> "待确认";
            case "SUCCESS" -> "成功";
            case "FAILED" -> "失败";
            case "CANCELLED" -> "已取消";
            default -> status;
        };
    }

    private long duration(LocalDateTime start, LocalDateTime end) {
        if (start == null || end == null) {
            return 0;
        }
        return Math.max(0, java.time.Duration.between(start, end).toMillis());
    }

    private String format(LocalDateTime time) {
        return time == null ? "" : time.format(TIME_FMT);
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return "{}";
        }
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    private void sleep(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

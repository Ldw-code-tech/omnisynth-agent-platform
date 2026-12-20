package com.omnisynth.planner;

import com.omnisynth.common.Ids;
import com.omnisynth.engine.ExecutionEntity;
import com.omnisynth.engine.ExecutionNodeEntity;
import com.omnisynth.engine.ExecutionRepository;
import com.omnisynth.engine.HitlTaskEntity;
import com.omnisynth.engine.HitlTaskRepository;
import com.omnisynth.planner.tools.ToolResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 任务执行状态写入器（T-M2-04）。
 *
 * <p><b>为什么单独抽一个类</b>：执行线程本身不开启事务（一步可能要跑几分钟，
 * 长事务会拖住连接池并造成锁等待），但每次状态变更又必须立即落库，
 * 否则前端 SSE 看不到进度。因此把「开事务写一行」的职责集中在这里，
 * 由执行器按需调用 —— 这是 Spring 自调用（this.xxx）不走代理的规避写法。</p>
 *
 * <p>本类只做数据面写入，不含任何业务判断：状态是否允许迁移由
 * {@link TaskStore#transition} 的守卫负责。</p>
 */
public class TaskExecutionState {

    private static final Logger log = LoggerFactory.getLogger(TaskExecutionState.class);

    private final TaskStore taskStore;
    private final ExecutionRepository executionRepository;
    /** 步骤流推送器（T-M2-06）：每次落库后推一条事件，前端无需轮询 */
    private final TaskEventPublisher eventPublisher;
    /** 人工确认待办仓储（T-M2-08）：与一期工作流共用同一张 os_hitl_task 表 */
    private final HitlTaskRepository hitlTaskRepository;
    /** 成本归因（T-M10-04）：Token 按任务/用户/智能体/租户记账，与 trace 同事务写入 */
    private final com.omnisynth.developer.DeveloperService developerService;
    /** OTel 导出（T-M10-06）：字段符合 GenAI 语义约定，默认关闭 */
    private final com.omnisynth.engine.OtelExporter otelExporter;

    public TaskExecutionState(TaskStore taskStore, ExecutionRepository executionRepository,
                              TaskEventPublisher eventPublisher, HitlTaskRepository hitlTaskRepository,
                              com.omnisynth.developer.DeveloperService developerService,
                              com.omnisynth.engine.OtelExporter otelExporter) {
        this.taskStore = taskStore;
        this.executionRepository = executionRepository;
        this.eventPublisher = eventPublisher;
        this.hitlTaskRepository = hitlTaskRepository;
        this.developerService = developerService;
        this.otelExporter = otelExporter;
    }

    /**
     * 写入某一步骤的 trace 明细（T-M10-02）。
     *
     * <p>与 {@link #succeedNode} / {@link #failNode} 共用同一行节点数据，
     * 不新建 trace 表、不产生第二条写入口。调用方必须在本步的
     * succeed/fail 之前调用，否则节点终态写入后 trace 仍会补上，
     * 但语义上属于「补写」——执行器按「先 trace 后收口」的顺序调用即可。</p>
     *
     * <p>顺带做 Token 成本归因（T-M10-04）：只有模型调用带 token，
     * 因此在这里按「任务 / 智能体 / 用户 / 租户」四个维度各记一次，
     * 维度之间是同一批 Token 的不同切面，不是叠加计量。</p>
     *
     * @param collector 采集器（负责 JSON 组装）
     * @param call      调用记录
     * @param tenantId  归因租户
     * @param userId    归因用户
     * @param agentId   归因智能体
     */
    @Transactional
    public void traceNode(String taskId, String stepId, com.omnisynth.engine.TraceCollector collector,
                          com.omnisynth.engine.TraceCollector.TraceCall call,
                          String tenantId, String userId, String agentId) {
        if (collector == null || call == null) {
            return;
        }
        ExecutionNodeEntity row = taskStore.node(taskId, stepId).orElse(null);
        if (row == null) {
            log.debug("trace 目标节点不存在，跳过采集：taskId={} stepId={}", taskId, stepId);
            return;
        }
        collector.applyTo(row, call, tenantId, userId, agentId);
        saveNode(row);
        // OTel 导出（T-M10-06）：开关关闭时不产生任何开销
        otelExporter.export(row);
        if (call.promptTokens() > 0 || call.completionTokens() > 0) {
            developerService.attributeTokens(taskId, agentId, developerService.userIdOf(userId),
                    tenantId, call.promptTokens(), call.completionTokens());
        }
    }

    /**
     * Spring 装配入口（T-M2-04）。
     *
     * <p>本类刻意不加 {@code @Service}：执行器希望它只被当作「事务写入器」使用，
     * 由配置类显式声明 Bean，避免被其它组件误注入后绕过执行器的调用时序。</p>
     */
    public static TaskExecutionState of(TaskStore taskStore, ExecutionRepository executionRepository,
                                        TaskEventPublisher eventPublisher, HitlTaskRepository hitlTaskRepository,
                                        com.omnisynth.developer.DeveloperService developerService,
                                        com.omnisynth.engine.OtelExporter otelExporter) {
        return new TaskExecutionState(taskStore, executionRepository, eventPublisher, hitlTaskRepository,
                developerService, otelExporter);
    }

    /**
     * 标记任务进入执行态：planStatus = EXECUTING，并指定当前步骤与断点序号。
     *
     * <p>同时把主状态拉回 RUNNING（若此前因 HITL 停在 WAITING_HITL），
     * 由 {@link TaskStatus#requireTransition} 守卫合法性。</p>
     */
    @Transactional
    public void markExecuting(String taskId, int resumeSeq) {
        var task = taskStore.find(taskId).orElse(null);
        if (task == null) {
            return;
        }
        task.setPlanStatus(PlanStatus.EXECUTING);
        task.setResumeSeq(Math.max(0, resumeSeq));
        task.setHitlNodeId(null);
        task.setHitlApproved(null);
        task.setHitlOpinion(null);
        task.setErrorMessage(null);
        // 主状态：RUNNING 直接沿用；WAITING_HITL 走合法迁移回 RUNNING；终态不允许再启动（上游已拦）
        if (!TaskStatus.RUNNING.name().equals(task.getStatus())
                && !TaskStatus.parse(task.getStatus()).terminal()) {
            TaskStatus.requireTransition(task.getStatus(), TaskStatus.RUNNING.name());
            task.setStatus(TaskStatus.RUNNING.name());
        }
        if (TaskStatus.RUNNING.name().equals(task.getStatus())) {
            // 重新开跑后旧的停止原因不再成立，清空避免误导
            task.setStopReason(null);
        }
        executionRepository.save(task);
    }

    /** 写入「当前正在执行哪一步」，前端顶部进度条据此显示 */
    @Transactional
    public void currentStep(String taskId, String label) {
        taskStore.find(taskId).ifPresent(task -> {
            task.setCurrentNodeLabel(label);
            executionRepository.save(task);
        });
        // 步骤流：告知前端「现在在跑哪一步」（快照级摘要，不重发全部步骤）
        eventPublisher.task(taskId, "正在执行：" + label);
    }

    /** 累加 Token 消耗（复用 TaskStore 的口径，异常不打断执行） */
    public void addTokens(ExecutionEntity task, long tokens) {
        try {
            taskStore.addTokens(task, tokens);
        } catch (Exception e) {
            log.warn("累计任务 Token 失败，taskId={}，原因：{}", task.getId(), e.getMessage());
        }
    }

    /**
     * 推进续跑位点，使其至少跨过已完成的那一步。
     *
     * <p>任务可能在多个步骤上分别停过人工确认点：每次放行只把位点推到「该步 +1」，
     * 若后续再停一次，位点会停留在中间位置之外的正确值上，但收口时
     * {@code nextResumeSeq} 会用节点状态重算，一旦有节点没跑完整就会把位点拉回去。
     * 这里每成功一步就单调推进一次，保证位点始终不小于「已完成的最大序号 + 1」。</p>
     */
    @Transactional
    public void advanceResumeSeq(String taskId, int seq) {
        taskStore.find(taskId).ifPresent(task -> {
            if (task.getResumeSeq() < seq + 1) {
                task.setResumeSeq(seq + 1);
                taskStore.save(task);
            }
        });
    }

    /**
     * 该步骤是否已成功。人工确认放行会把挂起步骤直接置 SUCCESS，
     * 执行线程据此判断「是否还应执行这一步」。
     */
    public boolean succeeded(String taskId, String stepId) {
        return "SUCCESS".equals(taskStore.node(taskId, stepId)
                .map(ExecutionNodeEntity::getStatus).orElse(null));
    }

    /**
     * 把步骤置为执行中：分配节点行 ID（若是首次执行）、刷新开始时间。
     *
     * @return 真正落库的节点行（可能带新分配的 id）
     */
    @Transactional
    public ExecutionNodeEntity startNode(String taskId, String stepId, String label) {
        ExecutionNodeEntity row = taskStore.node(taskId, stepId).orElseGet(() -> {
            // 计划同步时理论上已建行；这里兜底，防止用户在执行中手工加了步骤
            ExecutionNodeEntity created = new ExecutionNodeEntity();
            created.setId(Ids.next("taskn"));
            created.setExecutionId(taskId);
            created.setNodeId(stepId);
            return created;
        });
        row.setNodeLabel(label);
        row.setStatus("RUNNING");
        row.setStartedAt(LocalDateTime.now());
        row.setFinishedAt(null);
        row.setDurationMs(0);
        row.setErrorMessage(null);
        ExecutionNodeEntity saved = saveNode(row);
        eventPublisher.step(taskId, stepId, "RUNNING");
        return saved;
    }

    /**
     * 把步骤置为成功：写入输出摘要（作为下游步骤的上下文来源）、产物清单与耗时。
     *
     * @param result 工具 / 模型 / 检索统一结果
     */
    @Transactional
    public ExecutionNodeEntity succeedNode(String taskId, String stepId, ToolResult result, int retryCount) {
        ExecutionNodeEntity row = requireRow(taskId, stepId);
        row.setStatus("SUCCESS");
        if (row.getErrorMessage() != null && row.getErrorMessage().contains("计划已标记为高风险步骤")) {
            // 高风险拦截原因只属于「等待确认」阶段，成功后保留会让人误以为这步失败了
            row.setErrorMessage(null);
        }
        row.setRetryCount(retryCount);
        row.setOutputJson(result.summary());
        row.setArtifactsJson(toJson(result.artifacts()));
        row.setFinishedAt(LocalDateTime.now());
        row.setDurationMs(durationOf(row.getStartedAt()));
        row.setErrorMessage(null);
        ExecutionNodeEntity saved = saveNode(row);
        refreshFinishedCount(taskId);
        eventPublisher.step(taskId, stepId, "SUCCESS");
        return saved;
    }

    /**
     * 把步骤置为失败。失败同样保留输出（便于定位），但状态明确标 FAILED，
     * 且下游步骤执行前的依赖校验会拦住它（断点续跑正确性）。
     */
    @Transactional
    public ExecutionNodeEntity failNode(String taskId, String stepId, String message, int retryCount) {
        ExecutionNodeEntity row = requireRow(taskId, stepId);
        // 已成功的步骤不能再被改回失败：并发续跑（人工确认放行）时，
        // 后到的线程会把人工放行的节点重新标成 FAILED，任务因此卡在「节点成功但主状态失败」。
        if ("SUCCESS".equals(row.getStatus())) {
            log.info("步骤已成功，忽略失败写入：taskId={} stepId={}", taskId, stepId);
            return row;
        }
        row.setStatus("FAILED");
        row.setRetryCount(retryCount);
        row.setErrorMessage(truncate(message, 480));
        row.setFinishedAt(LocalDateTime.now());
        row.setDurationMs(durationOf(row.getStartedAt()));
        ExecutionNodeEntity saved = saveNode(row);
        eventPublisher.step(taskId, stepId, "FAILED");
        return saved;
    }

    /** 跳过步骤（依赖失败 / 人工驳回后不再推进下游） */
    @Transactional
    public void skipNode(String taskId, String stepId, String reason) {
        ExecutionNodeEntity row = taskStore.node(taskId, stepId).orElse(null);
        if (row == null || "SUCCESS".equals(row.getStatus()) || "SKIPPED".equals(row.getStatus())) {
            return;
        }
        row.setStatus("SKIPPED");
        row.setErrorMessage(truncate(reason, 480));
        row.setFinishedAt(LocalDateTime.now());
        saveNode(row);
        refreshFinishedCount(taskId);
        eventPublisher.step(taskId, stepId, "SKIPPED");
    }

    /**
     * 进入人工确认停点：步骤置 WAITING、任务置 WAITING_HITL 并记录挂起步骤，
     * 同时向 {@code os_hitl_task} 写入一条待办（T-M2-08），
     * 让确认人能在一期「我的待确认」列表里看到并处理。
     *
     * <p>本方法做了四件事，放在同一事务里，避免出现「步骤等待但任务已失败」
     * 或「待办已建但任务状态没变」这类矛盾状态：</p>
     * <ol>
     *   <li>节点行置 WAITING 并写入拦截原因；</li>
     *   <li>任务主记录置 WAITING_HITL，记录挂起步骤与续跑位点；</li>
     *   <li>写 HitlTaskEntity 待办（关联 executionId=taskId、nodeId=stepId）；</li>
     *   <li>推送步骤流事件。</li>
     * </ol>
     *
     * @param reason 拦截原因（即 HitlGate 给出的风险说明，直接展示给确认人）
     */
    @Transactional
    public void waitForHitl(String taskId, TaskPlan.PlanStep step, String reason) {
        ExecutionNodeEntity row = requireRow(taskId, step.stepId());
        row.setStatus("WAITING");
        row.setErrorMessage(truncate(reason, 480));
        saveNode(row);
        taskStore.find(taskId).ifPresent(task -> {
            TaskStatus.requireTransition(task.getStatus(), TaskStatus.WAITING_HITL.name());
            task.setStatus(TaskStatus.WAITING_HITL.name());
            task.setPlanStatus(PlanStatus.CONFIRMED);
            task.setHitlNodeId(step.stepId());
            task.setHitlApproved(null);
            task.setHitlOpinion(reason);
            // 续跑位点指向挂起步骤：确认后从这里继续
            task.setResumeSeq(row.getSeq());
            executionRepository.save(task);

            // 待办落库（T-M2-08）：复用一期 os_hitl_task，文件名/表结构完全一致，
            // 只是 executionId 存放任务 ID —— 任务本身就复用 os_execution 表，
            // 因此语义天然一致，不会造成「待办指向不存在的执行」。
            createHitlTask(task, step, reason);
        });
        // 步骤流：前端据此弹出人工确认卡片
        eventPublisher.step(taskId, step.stepId(), "WAITING");
        eventPublisher.task(taskId, "等待人工确认：" + step.title());
    }

    /**
     * 写入降级执行记录（T-M2-09）。
     *
     * <p>降级是「重试耗尽后的第二次机会」，用户必须能看到「这一步原本失败了、
     * 换成了哪种方式、结果是否成功」——否则同样的失败会反复发生却无从定位。
     * 记录统一落到 {@code os_execution_node.degrade_json}，与产物清单并列。</p>
     *
     * @param fallbackType 降级后的执行方式（model / knowledge / tool）
     * @param fallbackTool 降级工具名（type=tool 时有值）
     * @param reason       降级原因（含原步骤失败原因）
     * @param succeeded    降级后是否成功
     */
    @Transactional
    public void recordDegrade(String taskId, String stepId, String fallbackType, String fallbackTool,
                              String reason, boolean succeeded) {
        ExecutionNodeEntity row = taskStore.node(taskId, stepId).orElse(null);
        if (row == null) {
            return;
        }
        java.util.Map<String, Object> record = new java.util.LinkedHashMap<>();
        record.put("type", fallbackType);
        if (fallbackTool != null && !fallbackTool.isBlank()) {
            record.put("toolName", fallbackTool);
        }
        record.put("reason", truncate(reason, 400));
        record.put("succeeded", succeeded);
        record.put("at", LocalDateTime.now().toString());
        try {
            row.setDegradeJson(taskStore.toJson(record));
        } catch (Exception e) {
            log.warn("写入降级记录失败（不影响执行），taskId={} stepId={}：{}", taskId, stepId, e.getMessage());
            return;
        }
        saveNode(row);
        eventPublisher.step(taskId, stepId, row.getStatus());
    }

    /**
     * 失败待人工决策登记（T-M2-09 第三级）。
     *
     * <p>与 {@link #escalateToHuman} 的区别是<b>不动任务状态</b>：
     * 任务仍按失败收口，只在待办里留一条「失败待决策」记录。
     * 这样无人值守的自动跑批不会被挂起，值守的人又有机会补跑。</p>
     *
     * <p>若该任务随后被人工「继续」，{@code hitl} 接口会按记录里的节点续跑；
     * 若被驳回，任务保持失败结论。重复调用只复用已有待办，不会刷出多条。</p>
     *
     * @param step          失败的步骤定义
     * @param failureReason 失败原因（作为决策依据）
     */
    @Transactional
    public void registerFailureHitl(String taskId, TaskPlan.PlanStep step, String failureReason) {
        taskStore.find(taskId).ifPresent(task -> {
            String reason = "步骤失败待人工决策：" + (failureReason == null || failureReason.isBlank()
                    ? "重试与降级均未成功" : failureReason);
            createHitlTask(task, step.stepId(), step.title(), step.stepType(), step.toolName(), step.detail(), reason);
        });
        eventPublisher.task(taskId, "步骤失败待人工决策：" + step.title());
    }

    /**
     * 失败转人工介入（T-M2-09 第三级）。
     *
     * <p>当重试耗尽且没有可用降级方案时，任务不应该「一步失败、整单判死」，
     * 而是停在人工决策点：由人决定是<b>确认继续</b>（放行该步、从下一步续跑）
     * 还是<b>驳回终止</b>。语义与高风险确认完全一致，因此复用同一张待办表与
     * 同一套决策接口（{@code POST /tasks/{id}/hitl}）。</p>
     *
     * <p>与 {@link #waitForHitl} 的差异：这里的节点是 FAILED 而不是 WAITING
     * （它确实失败过一次），任务主状态仍置 WAITING_HITL，续跑位点指向
     * <b>下一步</b> —— 人确认「继续」时不必再跑这一遍。</p>
     *
     * @param row    失败的节点行
     * @param reason 失败原因（作为人工决策依据）
     */
    @Transactional
    public void escalateToHuman(String taskId, ExecutionNodeEntity row, String reason) {
        taskStore.find(taskId).ifPresent(task -> {
            TaskStatus.requireTransition(task.getStatus(), TaskStatus.WAITING_HITL.name());
            task.setStatus(TaskStatus.WAITING_HITL.name());
            task.setPlanStatus(PlanStatus.CONFIRMED);
            task.setHitlNodeId(row.getNodeId());
            task.setHitlApproved(null);
            task.setHitlOpinion(reason);
            // 续跑位点指向「下一步」：确认放行后直接推进，不重复执行已失败步骤
            task.setResumeSeq(row.getSeq() + 1);
            executionRepository.save(task);
            createHitlTask(task, row, reason);
        });
        eventPublisher.task(taskId, "步骤失败待人工决策：" + row.getNodeLabel());
    }

    /**
     * 写入人工确认待办（T-M2-08 / T-M2-09）。
     *
     * <p>同一任务同一步骤只允许一条「待确认」记录：重复调用时直接复用已存在的
     * 那条，避免用户刷新页面或重复启动产生多条重复待办。</p>
     */
    private void createHitlTask(ExecutionEntity task, TaskPlan.PlanStep step, String reason) {
        createHitlTask(task, step.stepId(), step.title(), step.stepType(), step.toolName(), step.detail(), reason);
    }

    /** 待办落库重载：失败转人工时只有节点行、没有计划定义（计划可能已被改写） */
    private void createHitlTask(ExecutionEntity task, ExecutionNodeEntity row, String reason) {
        createHitlTask(task, row.getNodeId(), row.getNodeLabel(), row.getStepType(), null, null, reason);
    }

    private void createHitlTask(ExecutionEntity task, String stepId, String stepTitle, String stepType,
                                String toolName, String detail, String reason) {
        if (hitlTaskRepository == null) {
            return;
        }
        boolean exists = hitlTaskRepository
                .findByExecutionIdAndNodeIdAndStatus(task.getId(), stepId, "待确认")
                .isPresent();
        if (exists) {
            return;
        }
        HitlTaskEntity hitl = new HitlTaskEntity();
        hitl.setId(Ids.next("hitl"));
        hitl.setExecutionId(task.getId());
        hitl.setNodeId(stepId);
        hitl.setTitle("人工确认：" + stepTitle);
        // 任务没有「智能体名称」概念，用工作空间归属留空，靠 workflowName 承载任务目标
        hitl.setAgentName("");
        hitl.setWorkflowName(task.getGoal());
        // 所有进入这里的步骤都属于外部可见或不可逆动作，统一按「高」风险处理
        hitl.setRisk("高");
        hitl.setApplicant(task.getInitiator());
        hitl.setCreatedAt(LocalDateTime.now());
        // 待办有效期与任务超时预算解耦，给确认人留 24 小时，避免任务因等待确认而先被超时闸杀掉
        hitl.setDeadline(LocalDateTime.now().plusHours(24));
        hitl.setPayload(payloadOf(stepTitle, stepType, toolName, detail, reason));
        hitl.setStatus("待确认");
        hitlTaskRepository.save(hitl);
    }

    /**
     * 待办载荷：确认人据此判断「这一步到底要做什么」。
     *
     * <p>刻意用纯文本拼接而不是 JSON：一期确认页按文本渲染，
     * 保持格式一致才能让同一个页面同时展示工作流待办与任务待办。</p>
     */
    private String payloadOf(String stepTitle, String stepType, String toolName, String detail, String reason) {
        StringBuilder sb = new StringBuilder();
        sb.append("拦截原因：").append(reason == null ? "高风险动作" : reason).append('\n');
        sb.append("步骤：").append(stepTitle).append('\n');
        if (stepType != null && !stepType.isBlank()) {
            sb.append("类型：").append(stepType).append('\n');
        }
        if (toolName != null && !toolName.isBlank()) {
            sb.append("工具：").append(toolName).append('\n');
        }
        if (detail != null && !detail.isBlank()) {
            sb.append("说明：").append(detail).append('\n');
        }
        return sb.toString().strip();
    }

    /**
     * 任务主记录同步：已确认 / 已停止。
     *
     * <p>收口必须同时把 {@code planStatus} 从「执行中」拉回「已确认」：
     * 只改主状态会让任务停在「成功但计划仍执行中」的矛盾组合，
     * 且用户后续想改计划/重跑阶段时会被 {@code EXECUTING} 状态一直拦住。</p>
     */
    @Transactional
    public void finish(String taskId, TaskStatus target, String stopReason) {
        taskStore.find(taskId).ifPresent(task -> {
            taskStore.transition(task, target, stopReason);
            if (target.terminal() && PlanStatus.EXECUTING.equals(task.getPlanStatus())) {
                PlanStatus.requireTransition(task.getPlanStatus(), PlanStatus.CONFIRMED);
                task.setPlanStatus(PlanStatus.CONFIRMED);
                executionRepository.save(task);
            }
            if (target.terminal()) {
                // 终态下不应再残留挂起标记，否则前端仍会渲染人工确认卡片
                task.setHitlNodeId(null);
                task.setCurrentNodeLabel(null);
                executionRepository.save(task);
            }
        });
    }

    /** 手工保存任务主记录（执行器改字段后用） */
    @Transactional
    public void saveTask(ExecutionEntity task) {
        executionRepository.save(task);
    }

    /* ============================================================
     * 内部工具
     * ============================================================ */

    private ExecutionNodeEntity requireRow(String taskId, String stepId) {
        return taskStore.node(taskId, stepId).orElseThrow(() ->
                new IllegalStateException("执行节点不存在：" + taskId + "/" + stepId));
    }

    /** 节点行落库（用 merge 语义覆盖整行：节点行在计划同步时已建好，执行期只改字段） */
    private ExecutionNodeEntity saveNode(ExecutionNodeEntity row) {
        return taskStore.nodeRepository().save(row);
    }

    /**
     * 刷新任务主记录的已完成步骤数。
     *
     * <p>口径与 {@link TaskViewAssembler#progress} 对齐：SUCCESS 与 SKIPPED 都算推进，
     * FAILED / WAITING 不算，保证列表页进度条与详情页步骤流一致。</p>
     */
    private void refreshFinishedCount(String taskId) {
        taskStore.find(taskId).ifPresent(task -> {
            List<ExecutionNodeEntity> rows = taskStore.nodes(taskId);
            int finished = (int) rows.stream()
                    .filter(r -> "SUCCESS".equals(r.getStatus()) || "SKIPPED".equals(r.getStatus()))
                    .count();
            task.setFinishedNodes(finished);
            task.setTotalNodes(rows.size());
            executionRepository.save(task);
        });
    }

    private long durationOf(LocalDateTime startedAt) {
        return startedAt == null ? 0 : Math.max(0, Duration.between(startedAt, LocalDateTime.now()).toMillis());
    }

    private String truncate(String text, int limit) {
        if (text == null) {
            return null;
        }
        String normalized = text.strip();
        return normalized.length() > limit ? normalized.substring(0, limit) + "…" : normalized;
    }

    /** 产物清单序列化：失败不影响主流程（产物写不进 JSON 只是前端少个下载入口） */
    private String toJson(List<ToolResult.Artifact> artifacts) {
        if (artifacts == null || artifacts.isEmpty()) {
            return null;
        }
        try {
            return taskStore.toJson(artifacts);
        } catch (Exception e) {
            log.warn("步骤产物清单序列化失败：{}", e.getMessage());
            return null;
        }
    }
}
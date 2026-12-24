package com.omnisynth.dispatch;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.chat.ChatDtos;
import com.omnisynth.chat.ChatService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.model.ModelDtos;
import com.omnisynth.model.ModelRouterService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 多智能体自主委派运行时（T-M14-03）。
 *
 * <p>把「角色分工」从「一个智能体回一段话」升级为「一群智能体互相派活」：
 * 上游智能体通过 {@code delegate_work} 工具把子任务派给项目内的其他智能体，
 * 派出的子任务按批次栅栏等待，全部完成后唤醒上游做汇总；全部汇总结束后 run 收口。</p>
 *
 * <h3>协议要点（借鉴 DS-Bot）</h3>
 * <ul>
 *   <li>显式委派：只认 {@code delegate_work} 工具调用，正文里的 @ 仅做展示；</li>
 *   <li>批次栅栏：同一批派出的子任务全 DONE 才唤醒上游，避免半成品汇总；</li>
 *   <li>环检测：每次派活前把新边并入运行图做 DFS 检测，阻止 A→B→A；</li>
 *   <li>深度 / 人数上限：超出 maxDepth 或参与人数超 maxAgents 直接拒绝；</li>
 *   <li>停滞检测：连续 3 轮可见消息摘要不变则 run 置 STALLED，等待人工介入。</li>
 * </ul>
 *
 * <p>线程模型：每个参与智能体一个引擎线程，委派通过内存栅栏 {@link Band} 等待，
 * 不占用等待方线程池配额。所有会话走 {@link ChatService}，与单 Agent 路径同源。</p>
 */
@Service
public class DispatchAgentRuntime {

    private static final Logger log = LoggerFactory.getLogger(DispatchAgentRuntime.class);

    /** 单轮委派最多派给几个智能体 */
    private static final int MAX_DELEGATION_TARGETS = 6;
    /** 连续停滞多少轮判定卡死 */
    private static final int STALL_LIMIT = 3;
    /** 单次运行的轮次上限，防止无限互相唤醒 */
    private static final int MAX_ROUNDS = 12;
    /** 委派调用块起始标记 */
    private static final String CALL_FENCE = "```delegate_work";

    private final DispatchService dispatchService;
    private final DispatchPermissionService permission;
    private final DispatchRunRepository runRepository;
    private final DispatchDelegationRepository delegationRepository;
    private final DispatchTaskEventRepository eventRepository;
    private final DispatchProjectAgentRepository projectAgentRepository;
    private final AgentRepository agentRepository;
    private final ChatService chatService;
    private final ModelRouterService modelRouterService;
    private final TaskExecutor taskExecutor;
    private final ObjectMapper objectMapper;

    /** 运行期栅栏：runId → 批次同步器（进程内有效，重启后 run 可 resume 重建） */
    private final Map<String, Band> bands = new ConcurrentHashMap<>();

    public DispatchAgentRuntime(DispatchService dispatchService,
                                DispatchPermissionService permission,
                                DispatchRunRepository runRepository,
                                DispatchDelegationRepository delegationRepository,
                                DispatchTaskEventRepository eventRepository,
                                DispatchProjectAgentRepository projectAgentRepository,
                                AgentRepository agentRepository,
                                ChatService chatService,
                                ModelRouterService modelRouterService,
                                @Qualifier("engineExecutor") TaskExecutor taskExecutor,
                                ObjectMapper objectMapper) {
        this.dispatchService = dispatchService;
        this.permission = permission;
        this.runRepository = runRepository;
        this.delegationRepository = delegationRepository;
        this.eventRepository = eventRepository;
        this.projectAgentRepository = projectAgentRepository;
        this.agentRepository = agentRepository;
        this.chatService = chatService;
        this.modelRouterService = modelRouterService;
        this.taskExecutor = taskExecutor;
        this.objectMapper = objectMapper;
    }

    /* ============================================================
     * 启动与查询
     * ============================================================ */

    /**
     * 启动一次多智能体运行。
     *
     * @param taskId      调度任务 ID
     * @param mode        GROUP（群内自由分工）/ SUPERVISOR（主控派活，本次实现同构，主控为根智能体）
     * @param rootAgentId 根智能体，缺省取任务被指派人
     */
    public DispatchRunEntity start(String taskId, String mode, String rootAgentId) {
        DispatchTaskEntity task = dispatchService.requireTask(taskId);
        permission.requireManage(permission.requireProjectForTask(task));
        if (Set.of("review", "done", "cancelled").contains(task.getStatus())) {
            throw BizException.conflict("当前任务状态不可执行：" + task.getStatus());
        }
        String rootId = rootAgentId == null || rootAgentId.isBlank() ? task.getAssigneeId() : rootAgentId;
        if (rootId == null || rootId.isBlank()) {
            throw BizException.badRequest("多智能体运行必须指定根智能体");
        }
        requirePoolAgent(task.getProjectId(), task.getTenantId(), rootId);

        String normalizedMode = "SUPERVISOR".equalsIgnoreCase(mode) ? "SUPERVISOR" : "GROUP";
        LocalDateTime now = LocalDateTime.now();
        DispatchRunEntity run = new DispatchRunEntity();
        run.setId(Ids.next("drn"));
        run.setTenantId(task.getTenantId());
        run.setProjectId(task.getProjectId());
        run.setTaskId(task.getId());
        run.setMode(normalizedMode);
        run.setRootAgentId(rootId);
        run.setStatus("RUNNING");
        run.setBatchSeq(0);
        run.setStallCount(0);
        run.setMaxDepth(3);
        run.setMaxAgents(8);
        run.setCreatedBy(ActorContext.get());
        run.setCreatedAt(now);
        run.setUpdatedAt(now);
        runRepository.save(run);

        dispatchService.appendExecutionEvent(task.getId(), "EXECUTION", "SYSTEM", "engine",
                "启动多智能体运行（" + ("SUPERVISOR".equals(normalizedMode) ? "主控派活" : "群内分工")
                        + "），根智能体：" + agentName(rootId), write(Map.of("runId", run.getId())));
        dispatchService.markExecutionStarted(task.getId(), run.getId());

        String actor = ActorContext.get();
        String runId = run.getId();
        String starterBrief = starterBrief(task);
        taskExecutor.execute(() -> {
            ActorContext.set(actor);
            try {
                wake(runId, rootId, null, starterBrief);
                settle(runId);
            } catch (Exception error) {
                failRun(runId, error);
            } finally {
                ActorContext.clear();
            }
        });
        return run;
    }

    /** 运行详情（含委派台账摘要），供前端轮询 */
    public DispatchDtos.RunView run(String runId) {
        DispatchRunEntity run = requireRun(runId);
        permission.requireRead(permission.requireProject(run.getProjectId()));
        List<DispatchDelegationEntity> delegations = delegationRepository
                .findByRunIdAndTenantIdOrderByBatchNoAscCreatedAtAsc(runId, run.getTenantId());
        List<DispatchDtos.DelegationView> views = new ArrayList<>();
        for (DispatchDelegationEntity delegation : delegations) {
            views.add(new DispatchDtos.DelegationView(delegation.getId(), delegation.getBatchNo(),
                    delegation.getDepth(), delegation.getFromAgentId(), agentName(delegation.getFromAgentId()),
                    delegation.getToAgentId(), agentName(delegation.getToAgentId()), delegation.getStatus(),
                    truncate(delegation.getResultText(), 400), delegation.getTokens(),
                    delegation.getErrorMessage()));
        }
        return new DispatchDtos.RunView(run.getId(), run.getTaskId(), run.getProjectId(), run.getMode(),
                run.getRootAgentId(), agentName(run.getRootAgentId()), run.getStatus(), run.getBatchSeq(),
                run.getStallCount(), run.getMaxDepth(), run.getMaxAgents(), run.getSummary(), views);
    }

    /** 委派台账 */
    public List<DispatchDtos.DelegationView> delegations(String runId) {
        return run(runId).delegations();
    }

    /** 取消运行：把未完成委派置 FAILED，run 置 CANCELLED */
    public DispatchDtos.RunView cancel(String runId) {
        DispatchRunEntity run = requireRun(runId);
        permission.requireManage(permission.requireProject(run.getProjectId()));
        if (Set.of("DONE", "CANCELLED").contains(run.getStatus())) {
            return run(runId);
        }
        closeOpenDelegations(run, "FAILED", "运行被取消");
        run.setStatus("CANCELLED");
        run.setSummary("运行被人工取消");
        run.setUpdatedAt(LocalDateTime.now());
        runRepository.save(run);
        Band band = bands.get(runId);
        if (band != null) {
            band.abort();
        }
        dispatchService.appendExecutionEvent(run.getTaskId(), "BLOCK", "USER", ActorContext.get(),
                "多智能体运行被取消", write(Map.of("runId", runId)));
        return run(runId);
    }

    /** 恢复运行：从根智能体重新唤醒一次，历史委派保留在台账供追溯 */
    public DispatchDtos.RunView resume(String runId) {
        DispatchRunEntity run = requireRun(runId);
        permission.requireManage(permission.requireProject(run.getProjectId()));
        if (!"STALLED".equals(run.getStatus())) {
            throw BizException.conflict("仅停滞的运行可以恢复，当前状态：" + run.getStatus());
        }
        run.setStatus("RUNNING");
        run.setStallCount(0);
        run.setUpdatedAt(LocalDateTime.now());
        runRepository.save(run);
        String actor = ActorContext.get();
        String taskId = run.getTaskId();
        String rootId = run.getRootAgentId();
        dispatchService.appendExecutionEvent(taskId, "EXECUTION", "SYSTEM", "engine",
                "多智能体运行已恢复", write(Map.of("runId", runId)));
        taskExecutor.execute(() -> {
            ActorContext.set(actor);
            try {
                wake(runId, rootId, null, "继续此前未完成的工作，先汇总已有进展再决定是否有新的子任务要委派。");
                settle(runId);
            } catch (Exception error) {
                failRun(runId, error);
            } finally {
                ActorContext.clear();
            }
        });
        return run(runId);
    }

    /* ============================================================
     * 委派入口（由 DelegateWorkTool 调用）
     * ============================================================ */

    /**
     * 执行一次委派：校验 → 落台账 → 并发唤醒被派方 → 按批次栅栏等待。
     *
     * @return 本次委派的批次号、委派 ID 与汇总文本
     */
    public DelegationOutcome delegate(String runId, String fromAgentId, List<String> agentIds,
                                      String brief, boolean waitAll) {
        DispatchRunEntity run = requireRun(runId);
        if (!"RUNNING".equals(run.getStatus()) && !"SETTLING".equals(run.getStatus())) {
            throw new RuntimeException("运行已结束，不能继续委派：" + run.getStatus());
        }
        String from = fromAgentId == null || fromAgentId.isBlank() ? run.getRootAgentId() : fromAgentId;
        List<String> targets = new ArrayList<>(new LinkedHashSet<>(agentIds)).stream()
                .filter(id -> !id.equals(from)).toList();
        if (targets.isEmpty()) {
            throw new RuntimeException("委派目标不能为空，也不能派给自己");
        }
        if (targets.size() > MAX_DELEGATION_TARGETS) {
            throw new RuntimeException("单次委派最多 " + MAX_DELEGATION_TARGETS + " 个智能体");
        }
        for (String target : targets) {
            requirePoolAgent(run.getProjectId(), run.getTenantId(), target);
        }
        int depth = currentDepth(runId, from) + 1;
        if (depth > run.getMaxDepth()) {
            throw new RuntimeException("委派层级已超过上限 " + run.getMaxDepth() + "，请自行完成");
        }
        enforceAgentLimit(run, targets);
        enforceNoCycle(run, from, targets);

        int batchNo = nextBatch(run);
        LocalDateTime now = LocalDateTime.now();
        List<DispatchDelegationEntity> created = new ArrayList<>();
        for (String target : targets) {
            DispatchDelegationEntity delegation = new DispatchDelegationEntity();
            delegation.setId(Ids.next("ddl"));
            delegation.setTenantId(run.getTenantId());
            delegation.setRunId(runId);
            delegation.setTaskId(run.getTaskId());
            delegation.setBatchNo(batchNo);
            delegation.setDepth(depth);
            delegation.setFromAgentId(from);
            delegation.setToAgentId(target);
            delegation.setPayloadJson(write(Map.of("brief", brief, "depth", depth, "batchNo", batchNo)));
            delegation.setStatus("PENDING");
            delegation.setTokens(0);
            delegation.setCreatedAt(now);
            created.add(delegation);
        }
        delegationRepository.saveAll(created);

        dispatchService.appendExecutionEvent(run.getTaskId(), "DELEGATE", "AGENT", from,
                "委派给 " + targets.size() + " 位智能体：" + String.join("、", targets.stream()
                        .map(this::agentName).toList()) + "\n任务：" + truncate(brief, 300),
                write(Map.of("runId", runId, "batchNo", batchNo, "targets", targets, "depth", depth)));

        Band band = bands.computeIfAbsent(runId, key -> new Band());
        band.expect(batchNo, created.size());
        for (DispatchDelegationEntity delegation : created) {
            String delegationId = delegation.getId();
            String target = delegation.getToAgentId();
            String actor = ActorContext.get();
            taskExecutor.execute(() -> {
                ActorContext.set(actor);
                try {
                    markRunning(delegationId);
                    String result = wake(runId, target, delegationId, brief);
                    markDone(delegationId, result);
                    dispatchService.appendExecutionEvent(run.getTaskId(), "DELEGATE_DONE", "AGENT", target,
                            "已完成委派任务：" + truncate(result, 400),
                            write(Map.of("runId", runId, "batchNo", batchNo, "delegationId", delegationId)));
                } catch (Exception error) {
                    log.warn("委派执行失败 run={} delegation={}", runId, delegationId, error);
                    markFailed(delegationId, error.getMessage());
                } finally {
                    band.arrive(batchNo);
                    ActorContext.clear();
                }
            });
        }

        List<String> ids = created.stream().map(DispatchDelegationEntity::getId).toList();
        String summary;
        if (waitAll) {
            boolean finished = band.await(batchNo, run.getMaxAgents() * 120L + 600L);
            summary = summarizeBatch(runId, batchNo, finished);
        } else {
            summary = "已派出 " + ids.size() + " 个委派任务（批次 " + batchNo + "），无需等待即可继续";
        }
        return new DelegationOutcome(batchNo, ids, summary);
    }

    /** 委派结果 */
    public record DelegationOutcome(int batchNo, List<String> delegationIds, String summary) {
    }

    /* ============================================================
     * 智能体唤醒（多轮工具循环）
     * ============================================================ */

    /**
     * 唤醒一个智能体执行一段任务，返回其最终结论。
     *
     * <p>内部是「模型 → 委派工具 → 子任务结果 → 模型」的循环：模型每轮可以调用
     * {@code delegate_work} 派出子任务，工具返回汇总后模型继续推理，直到不再委派为止。</p>
     */
    String wake(String runId, String agentId, String delegationId, String brief) {
        DispatchRunEntity run = requireRun(runId);
        if ("CANCELLED".equals(run.getStatus())) {
            throw new RuntimeException("运行已取消");
        }
        ChatService.AgentConfig config = chatService.loadAgentConfig(agentId);
        String systemPrompt = systemPromptOf(run, agentId, config);
        List<ModelDtos.ChatMessage> messages = new ArrayList<>();
        messages.add(new ModelDtos.ChatMessage("user", brief));
        StringBuilder accumulated = new StringBuilder();
        int totalTokens = 0;

        for (int round = 0; round < MAX_ROUNDS; round++) {
            ModelDtos.ChatResult result = modelRouterService.chatMessages(
                    config.modelId(), systemPrompt, messages, brief, config.knowledgeIds(), 5, (Double) null);
            String content = result == null || result.content() == null ? "" : result.content();
            totalTokens += result == null || result.usage() == null ? 0 : result.usage().totalTokens();
            accumulated.append(content).append('\n');
            messages.add(new ModelDtos.ChatMessage("assistant", content));

            List<DelegateIntent> intents = parseIntents(content);
            if (intents.isEmpty()) {
                dispatchService.appendExecutionEvent(run.getTaskId(), "COMMENT", "AGENT", agentId,
                        content.isBlank() ? "（无输出）" : stripCallBlocks(content),
                        write(Map.of("runId", runId, "delegationId", delegationId == null ? "" : delegationId,
                                "tokens", totalTokens)));
                break;
            }
            StringBuilder toolFeedback = new StringBuilder("【子任务执行结果】\n");
            for (DelegateIntent intent : intents) {
                DelegationOutcome outcome;
                try {
                    outcome = delegate(runId, agentId, intent.agents(), intent.brief(), true);
                } catch (RuntimeException rejected) {
                    toolFeedback.append("委派被拒绝：").append(rejected.getMessage()).append('\n');
                    continue;
                }
                toolFeedback.append(outcome.summary()).append('\n');
            }
            toolFeedback.append("请基于以上结果继续；若已完成全部工作，直接给出最终结论，不要再输出 delegate_work 调用块。");
            // 工具结果作为新的用户消息追加；上下文只保留结论文本，避免调用块污染后续轮次
            messages.add(new ModelDtos.ChatMessage("user", toolFeedback.toString()));
            if (stopAfterSettle(runId)) {
                break;
            }
        }
        int tokens = totalTokens;
        if (delegationId != null) {
            delegationRepository.findById(delegationId).ifPresent(entity -> {
                entity.setTokens(tokens);
                delegationRepository.save(entity);
            });
        }
        String finalText = accumulated.toString().trim();
        checkStall(runId);
        return finalText;
    }

    /** 系统提示词：智能体原提示词 + 项目成员池（直接注入，不让模型查库） */
    private String systemPromptOf(DispatchRunEntity run, String agentId, ChatService.AgentConfig config) {
        StringBuilder builder = new StringBuilder();
        if (config.prompt() != null && !config.prompt().isBlank()) {
            builder.append(config.prompt()).append("\n\n");
        }
        builder.append("【协作协议】\n")
                .append("你正在多智能体协作场景中工作。若要把子任务交给其他智能体，必须单独输出下面这种调用块，")
                .append("正文里写 @名字 不会产生任何实际委派：\n")
                .append("```delegate_work\n")
                .append("{\"tool\":\"delegate_work\",\"agents\":[\"成员ID\"],\"brief\":\"子任务的具体要求\"}\n")
                .append("```\n")
                .append("写出调用块后请停止输出，系统会执行委派并把结果追加给你，你再继续汇总。")
                .append("一次可以派给多个智能体；不需要委派时不要输出该块，直接给结论。\n\n")
                .append("【项目成员池】\n");
        for (DispatchProjectAgentEntity member : projectAgentRepository
                .findByProjectIdAndTenantIdAndStatus(run.getProjectId(), run.getTenantId(), "active")) {
            builder.append("- ").append(member.getAgentId())
                    .append("（").append(member.getRoleName()).append("）");
            if (member.getAgentId().equals(agentId)) {
                builder.append(" ← 你自己");
            }
            if (member.getResponsibility() != null && !member.getResponsibility().isBlank()) {
                builder.append("：").append(member.getResponsibility());
            }
            builder.append('\n');
        }
        builder.append("\n委派时 agents 参数必须填写上面的智能体 ID，不要编造。");
        return builder.toString();
    }

    /* ============================================================
     * 收口与汇总
     * ============================================================ */

    /** 根智能体结束后判断是否还有在途委派，有则进入 SETTLING 等待 */
    private void settle(String runId) {
        DispatchRunEntity run = requireRun(runId);
        if ("CANCELLED".equals(run.getStatus())) {
            return;
        }
        long inflight = delegationRepository.findByRunIdAndTenantId(runId, run.getTenantId()).stream()
                .filter(row -> "PENDING".equals(row.getStatus()) || "RUNNING".equals(row.getStatus()))
                .count();
        if (inflight > 0) {
            run.setStatus("SETTLING");
            run.setUpdatedAt(LocalDateTime.now());
            runRepository.save(run);
            return;
        }
        long failed = delegationRepository.findByRunIdAndTenantId(runId, run.getTenantId()).stream()
                .filter(row -> "FAILED".equals(row.getStatus())).count();
        run.setStatus("DONE");
        run.setUpdatedAt(LocalDateTime.now());
        String summary = "多智能体运行结束，共 " + delegationRepository
                .findByRunIdAndTenantIdOrderByBatchNoAscCreatedAtAsc(runId, run.getTenantId()).size()
                + " 次委派" + (failed > 0 ? "（失败 " + failed + " 次）" : "");
        run.setSummary(summary);
        runRepository.save(run);
        dispatchService.markExecutionFinished(run.getTaskId(), "review", summary,
                write(Map.of("runId", runId, "tokens", delegationRepository.sumTokens(runId, run.getTenantId()))));
    }

    private boolean stopAfterSettle(String runId) {
        DispatchRunEntity run = requireRun(runId);
        return "CANCELLED".equals(run.getStatus());
    }

    /**
     * 停滞检测：把所有可见消息拼成摘要，连续 STALL_LIMIT 轮不变即判定卡死。
     * 变化时清零，避免偶发重复回答被误判。
     */
    private void checkStall(String runId) {
        DispatchRunEntity run = requireRun(runId);
        String digest = digestOf(runId);
        if (digest.equals(run.getDigest())) {
            int count = (run.getStallCount() == null ? 0 : run.getStallCount()) + 1;
            run.setStallCount(count);
            if (count >= STALL_LIMIT) {
                run.setStatus("STALLED");
                run.setUpdatedAt(LocalDateTime.now());
                runRepository.save(run);
                dispatchService.appendExecutionEvent(run.getTaskId(), "STALL", "SYSTEM", "engine",
                        "检测到连续 " + count + " 轮无新进展，运行已暂停，可人工恢复或取消",
                        write(Map.of("runId", runId)));
                return;
            }
        } else {
            run.setDigest(digest);
            run.setStallCount(0);
        }
        run.setUpdatedAt(LocalDateTime.now());
        runRepository.save(run);
    }

    private String digestOf(String runId) {
        DispatchRunEntity run = requireRun(runId);
        StringBuilder builder = new StringBuilder();
        // 摘要口径：全部智能体可见发言 + 委派台账结果长度，任一进展都会改变摘要
        for (DispatchTaskEventEntity event : eventRepository
                .findByTaskIdAndTenantIdOrderByCreatedAtAsc(run.getTaskId(), run.getTenantId())) {
            if (!"AGENT".equals(event.getActorType()) && !"DELEGATE".equals(event.getType())
                    && !"DELEGATE_DONE".equals(event.getType())) {
                continue;
            }
            String content = event.getContent() == null ? "" : event.getContent();
            builder.append(event.getType()).append('|').append(event.getActorId()).append('|')
                    .append(content.length()).append('\n');
        }
        for (DispatchDelegationEntity delegation : delegationRepository
                .findByRunIdAndTenantIdOrderByBatchNoAscCreatedAtAsc(runId, run.getTenantId())) {
            builder.append('|').append(delegation.getToAgentId()).append(':')
                    .append(delegation.getResultText() == null ? "" : delegation.getResultText().length());
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(builder.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 8; i++) {
                hex.append(String.format("%02x", hash[i]));
            }
            return hex.toString();
        } catch (Exception e) {
            return Integer.toHexString(builder.toString().hashCode());
        }
    }

    private void failRun(String runId, Exception error) {
        try {
            DispatchRunEntity run = requireRun(runId);
            run.setStatus("STALLED");
            run.setSummary("运行异常：" + error.getMessage());
            run.setUpdatedAt(LocalDateTime.now());
            runRepository.save(run);
            dispatchService.appendExecutionEvent(run.getTaskId(), "BLOCK", "SYSTEM", "engine",
                    "多智能体运行异常：" + error.getMessage(), write(Map.of("runId", runId)));
            dispatchService.markExecutionFinished(run.getTaskId(), "blocked",
                    "多智能体运行异常，请排查后恢复", write(Map.of("runId", runId)));
        } catch (Exception nested) {
            log.error("回写运行失败状态时再次异常 run={}", runId, nested);
        }
    }

    /* ============================================================
     * 校验：成员池 / 深度 / 人数 / 环
     * ============================================================ */

    private void requirePoolAgent(String projectId, String tenantId, String agentId) {
        DispatchProjectAgentEntity member = projectAgentRepository
                .findByProjectIdAndAgentIdAndTenantId(projectId, agentId, tenantId)
                .orElseThrow(() -> BizException.badRequest("智能体不在项目池中：" + agentId));
        if (!"active".equals(member.getStatus())) {
            throw BizException.conflict("智能体已移出项目：" + agentId);
        }
        AgentEntity agent = agentRepository.findById(agentId)
                .orElseThrow(() -> BizException.notFound("智能体不存在：" + agentId));
        if (!"已上线".equals(agent.getStatus())) {
            throw BizException.conflict("智能体未上架，无法参与运行：" + agent.getStatus());
        }
    }

    /** 现有边集合里从 from 出发能到达任一 target，说明新边会成环 */
    private void enforceNoCycle(DispatchRunEntity run, String from, List<String> targets) {
        Map<String, Set<String>> graph = new HashMap<>();
        for (DispatchDelegationEntity row : delegationRepository.findByRunIdAndTenantId(run.getId(), run.getTenantId())) {
            graph.computeIfAbsent(row.getFromAgentId(), key -> new LinkedHashSet<>()).add(row.getToAgentId());
        }
        for (String target : targets) {
            if (target.equals(from) || reachable(graph, target, from)) {
                throw new RuntimeException("委派链路会形成环（" + from + " → " + target + "），已被拒绝");
            }
        }
    }

    private boolean reachable(Map<String, Set<String>> graph, String from, String goal) {
        Set<String> visited = new LinkedHashSet<>();
        List<String> stack = new ArrayList<>(graph.getOrDefault(from, Set.of()));
        while (!stack.isEmpty()) {
            String node = stack.remove(stack.size() - 1);
            if (node.equals(goal)) {
                return true;
            }
            if (!visited.add(node)) {
                continue;
            }
            stack.addAll(graph.getOrDefault(node, Set.of()));
        }
        return false;
    }

    private void enforceAgentLimit(DispatchRunEntity run, List<String> targets) {
        Set<String> joined = new LinkedHashSet<>(
                delegationRepository.findDistinctToAgentIds(run.getId(), run.getTenantId()));
        joined.add(run.getRootAgentId());
        joined.addAll(targets);
        if (joined.size() > run.getMaxAgents()) {
            throw new RuntimeException("参与运行的智能体数量超过上限 " + run.getMaxAgents());
        }
    }

    private int currentDepth(String runId, String agentId) {
        DispatchRunEntity run = requireRun(runId);
        int depth = 0;
        for (DispatchDelegationEntity row : delegationRepository.findByRunIdAndTenantId(runId, run.getTenantId())) {
            if (agentId.equals(row.getToAgentId())) {
                depth = Math.max(depth, row.getDepth() == null ? 0 : row.getDepth());
            }
        }
        return depth;
    }

    /* ============================================================
     * 内部工具
     * ============================================================ */

    private DispatchRunEntity requireRun(String runId) {
        return runRepository.findByIdAndTenantId(runId, permission.currentTenantId())
                .orElseThrow(() -> BizException.notFound("多智能体运行不存在或无权访问：" + runId));
    }

    private synchronized int nextBatch(DispatchRunEntity run) {
        int seq = (run.getBatchSeq() == null ? 0 : run.getBatchSeq()) + 1;
        run.setBatchSeq(seq);
        run.setUpdatedAt(LocalDateTime.now());
        runRepository.save(run);
        return seq;
    }

    private void markRunning(String delegationId) {
        delegationRepository.findById(delegationId).ifPresent(entity -> {
            entity.setStatus("RUNNING");
            entity.setTokens(0);
            delegationRepository.save(entity);
        });
    }

    private void markDone(String delegationId, String result) {
        delegationRepository.findById(delegationId).ifPresent(entity -> {
            entity.setStatus("DONE");
            entity.setResultText(result);
            entity.setFinishedAt(LocalDateTime.now());
            delegationRepository.save(entity);
        });
    }

    private void markFailed(String delegationId, String message) {
        delegationRepository.findById(delegationId).ifPresent(entity -> {
            entity.setStatus("FAILED");
            entity.setErrorMessage(truncate(message, 480));
            entity.setFinishedAt(LocalDateTime.now());
            delegationRepository.save(entity);
        });
    }

    private void closeOpenDelegations(DispatchRunEntity run, String status, String reason) {
        for (DispatchDelegationEntity row : delegationRepository.findByRunIdAndTenantId(run.getId(), run.getTenantId())) {
            if ("PENDING".equals(row.getStatus()) || "RUNNING".equals(row.getStatus())) {
                row.setStatus(status);
                row.setErrorMessage(reason);
                row.setFinishedAt(LocalDateTime.now());
                delegationRepository.save(row);
            }
        }
    }

    private String summarizeBatch(String runId, int batchNo, boolean finished) {
        DispatchRunEntity run = requireRun(runId);
        List<DispatchDelegationEntity> rows = delegationRepository
                .findByRunIdAndTenantIdAndBatchNo(runId, run.getTenantId(), batchNo);
        StringBuilder builder = new StringBuilder();
        builder.append(finished ? "本批次全部子任务已完成：\n" : "本批次等待超时，以下是已回执的部分：\n");
        for (DispatchDelegationEntity row : rows) {
            builder.append("- ").append(agentName(row.getToAgentId()))
                    .append("（").append(row.getStatus()).append("）：");
            if (row.getResultText() != null && !row.getResultText().isBlank()) {
                builder.append(truncate(row.getResultText(), 1200));
            } else if (row.getErrorMessage() != null) {
                builder.append("失败 - ").append(row.getErrorMessage());
            } else {
                builder.append("仍在处理中");
            }
            builder.append('\n');
        }
        return builder.toString();
    }

    private String starterBrief(DispatchTaskEntity task) {
        StringBuilder builder = new StringBuilder();
        builder.append("【项目任务】").append(task.getTitle()).append('\n');
        if (task.getPayloadJson() != null && !task.getPayloadJson().isBlank()) {
            builder.append("【任务输入】").append(task.getPayloadJson()).append('\n');
        }
        builder.append("请判断是否需要把部分工作委派给项目内其他智能体：")
                .append("需要时调用 delegate_work，不需要时直接给出结论。");
        return builder.toString();
    }

    private String agentName(String agentId) {
        if (agentId == null || agentId.isBlank()) {
            return "-";
        }
        return agentRepository.findById(agentId).map(AgentEntity::getName).orElse(agentId);
    }

    /**
     * 从模型回复里解析 delegate_work 调用块。
     *
     * <p>平台模型接入没有原生 function calling，委派协议退化为「受控文本块」：
     * 模型按提示词要求输出 {@code ```delegate_work {...}```}，运行时解析后执行。
     * 只有完整的代码块才被识别，正文里随口提到的 delegate_work 不会触发动作。</p>
     */
    private List<DelegateIntent> parseIntents(String content) {
        List<DelegateIntent> intents = new ArrayList<>();
        if (content == null || !content.contains("delegate_work")) {
            return intents;
        }
        int cursor = 0;
        while (true) {
            int fence = content.indexOf(CALL_FENCE, cursor);
            if (fence < 0) {
                break;
            }
            int bodyStart = fence + CALL_FENCE.length();
            int bodyEnd = content.indexOf("```", bodyStart);
            if (bodyEnd < 0) {
                break;
            }
            cursor = bodyEnd + 3;
            String body = content.substring(bodyStart, bodyEnd).trim();
            try {
                Map<String, Object> node = objectMapper.readValue(body, new TypeReference<Map<String, Object>>() {
                });
                List<String> agents = new ArrayList<>();
                Object rawAgents = node.get("agents");
                if (rawAgents instanceof List<?> list) {
                    list.forEach(item -> agents.add(String.valueOf(item).strip()));
                } else if (rawAgents != null) {
                    agents.add(String.valueOf(rawAgents).strip());
                }
                agents.removeIf(String::isBlank);
                String brief = node.get("brief") == null ? "" : String.valueOf(node.get("brief"));
                if (!agents.isEmpty() && !brief.isBlank()) {
                    intents.add(new DelegateIntent(agents, brief));
                }
            } catch (Exception ignored) {
                // 非合法 JSON 的块按普通文本处理，不触发委派
            }
        }
        return intents;
    }

    /** 写沟通记录前剥掉调用块，群聊里只保留人类可读的结论 */
    private String stripCallBlocks(String content) {
        if (content == null) {
            return "";
        }
        String text = content;
        int cursor = 0;
        while (true) {
            int fence = text.indexOf(CALL_FENCE, cursor);
            if (fence < 0) {
                break;
            }
            int bodyEnd = text.indexOf("```", fence + CALL_FENCE.length());
            if (bodyEnd < 0) {
                break;
            }
            text = text.substring(0, fence) + text.substring(bodyEnd + 3);
            cursor = fence;
        }
        return text.trim();
    }

    private int matchBrace(String text, int start) {
        int depth = 0;
        for (int i = start; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    private record DelegateIntent(List<String> agents, String brief) {
    }

    private String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max) + "…";
    }

    private String write(Object value) {
        try {
            return objectMapper.writeValueAsString(value == null ? Map.of() : value);
        } catch (Exception e) {
            return "{}";
        }
    }

    /**
     * 批次栅栏：同一批次被派方全部到达后才放行。
     *
     * <p>用内存计数而非线程 join，避免等待方长期占用执行线程池；
     * 运行被取消时 {@link #abort()} 立即唤醒所有等待者。</p>
     */
    private static final class Band {

        private final Map<Integer, int[]> remaining = new ConcurrentHashMap<>();
        private final Map<Integer, List<String>> notes = new ConcurrentHashMap<>();
        private volatile boolean aborted;
        private final List<String> events = new CopyOnWriteArrayList<>();

        void expect(int batchNo, int count) {
            remaining.put(batchNo, new int[]{count});
            notes.put(batchNo, new CopyOnWriteArrayList<>());
        }

        void arrive(int batchNo) {
            int[] counter = remaining.get(batchNo);
            if (counter != null) {
                synchronized (counter) {
                    counter[0] = Math.max(0, counter[0] - 1);
                    counter.notifyAll();
                }
            }
            synchronized (events) {
                events.notifyAll();
            }
        }

        /** 等待整批到达；超时返回 false，由调用方按已有回执汇总 */
        boolean await(int batchNo, long timeoutSeconds) {
            int[] counter = remaining.get(batchNo);
            if (counter == null) {
                return true;
            }
            long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
            synchronized (counter) {
                while (counter[0] > 0 && !aborted) {
                    long wait = deadline - System.currentTimeMillis();
                    if (wait <= 0) {
                        return false;
                    }
                    try {
                        counter.wait(Math.min(wait, 1000L));
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        return false;
                    }
                }
            }
            return !aborted;
        }

        void abort() {
            aborted = true;
            remaining.values().forEach(counter -> {
                synchronized (counter) {
                    counter.notifyAll();
                }
            });
        }
    }
}

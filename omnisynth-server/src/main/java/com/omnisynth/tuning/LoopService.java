package com.omnisynth.tuning;

import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.common.TenantScope;
import com.omnisynth.eval.entity.EvalCaseEntity;
import com.omnisynth.eval.entity.EvalCaseRepository;
import com.omnisynth.tuning.entity.TuningFinetuneJobEntity;
import com.omnisynth.tuning.entity.TuningFinetuneJobRepository;
import com.omnisynth.tuning.entity.TuningSampleEntity;
import com.omnisynth.tuning.entity.TuningSampleRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 闭环联动服务（T-M13-05）。
 *
 * <p>把「回流 → 评测集 → 版本迭代 → 灰度验证」四步串成一条可追踪的链路。
 * 链路 id 即微调任务 id，每一步都落审计（AuditService），因此任意一步都能反查
 * 是谁、在什么时间、基于哪批语料推进的。</p>
 *
 * <p>与 M9 / M15 的真实接线：</p>
 * <ul>
 *   <li>评测集：已入库样本可按 sourceId 幂等同步为评测用例（写入既有 os_eval_case，
 *       不新建并行表），同步后回归门禁即可用这批用例校验新版本；</li>
 *   <li>灰度：读取智能体当前的灰度状态（M15 落库字段），已进入灰度则本步完成，
 *       否则如实标注「等待中」并给出下一步动作，不伪造放量结果。</li>
 * </ul>
 */
@Service
public class LoopService {

    private static final Logger log = LoggerFactory.getLogger(LoopService.class);

    private static final String STEP_FEEDBACK = "feedback";
    private static final String STEP_EVAL = "eval";
    private static final String STEP_VERSION = "version";
    private static final String STEP_GRAY = "gray";

    /** 回流样本同步出的评测用例来源类型，用于幂等与追溯 */
    static final String SOURCE_TUNING = "tuning";
    static final String STATUS_ENABLED = "启用";
    /** 视为已走完灰度环节的智能体状态（M15 状态机） */
    private static final java.util.Set<String> GRAY_STATUSES = java.util.Set.of("灰度中", "已上线");

    private final TuningFinetuneJobRepository jobRepository;
    private final TuningSampleRepository sampleRepository;
    private final AgentRepository agentRepository;
    private final EvalCaseRepository evalCaseRepository;
    private final TenantScope tenantScope;
    private final AuditService auditService;

    public LoopService(TuningFinetuneJobRepository jobRepository,
                       TuningSampleRepository sampleRepository,
                       AgentRepository agentRepository,
                       EvalCaseRepository evalCaseRepository,
                       TenantScope tenantScope,
                       AuditService auditService) {
        this.jobRepository = jobRepository;
        this.sampleRepository = sampleRepository;
        this.agentRepository = agentRepository;
        this.evalCaseRepository = evalCaseRepository;
        this.tenantScope = tenantScope;
        this.auditService = auditService;
    }

    /** 查询某个微调任务的闭环进度 */
    @Transactional(readOnly = true)
    public TuningDtos.LoopView trace(String jobId) {
        TuningFinetuneJobEntity job = jobRepository.findById(jobId)
                .orElseThrow(() -> BizException.notFound("微调任务不存在：" + jobId));
        long ready = sampleRepository.countByStatus("已入库");
        List<TuningDtos.LoopStepView> steps = new ArrayList<>();

        // 第一步：数据回流——有已入库样本即视为完成
        steps.add(new TuningDtos.LoopStepView(STEP_FEEDBACK, "数据回流",
                ready > 0 ? "已完成" : "进行中",
                "已入库样本 " + ready + " 条，本任务圈定 " + job.getSampleCount() + " 条（范围 "
                        + job.getSampleScope() + "）"));

        // 第二步：评测集更新——已同步的样本数即评测覆盖度，未同步时给出同步入口
        long synced = evalCaseRepository.countBySourceTypeAndSourceId(SOURCE_TUNING, job.getId());
        steps.add(new TuningDtos.LoopStepView(STEP_EVAL, "评测集更新",
                synced > 0 ? "已完成" : "进行中",
                synced > 0
                        ? "已同步 " + synced + " 条回流样本为评测用例，回归门禁将据此校验新版本"
                        : "尚未同步评测用例；调用 /tuning/loop/" + job.getId()
                                + "/sync-eval 可把已入库样本一键转为评测用例（幂等，重复同步不重复建）"));

        // 第三步：版本迭代——真实训练完成（非降级）才可产出新版本
        boolean trained = "已完成".equals(job.getStage());
        String versionDetail;
        if (trained) {
            versionDetail = "训练完成，可基于 " + job.getBaseModel() + " 产出候选版本";
        } else if ("已降级".equals(job.getStage())) {
            versionDetail = "本次走提示词优化路径（" + job.getFailureReason() + "），版本号由提示词版本承载";
        } else {
            versionDetail = "训练未完成（当前阶段：" + job.getStage() + "）";
        }
        steps.add(new TuningDtos.LoopStepView(STEP_VERSION, "版本迭代",
                trained ? "已完成" : ("已降级".equals(job.getStage()) ? "降级通过" : "等待中"), versionDetail));

        // 第四步：灰度验证——三个条件同时满足才算完成：训练/降级可用、评测已同步、智能体已进灰度
        boolean grayReady = trained || "已降级".equals(job.getStage());
        boolean inGray = grayReady && synced > 0 && grayStarted(job);
        steps.add(new TuningDtos.LoopStepView(STEP_GRAY, "灰度验证",
                inGray ? "已完成" : (grayReady ? "等待中" : "未就绪"),
                grayDetail(job, synced, inGray)));

        boolean finished = steps.stream().allMatch(step -> "已完成".equals(step.status())
                || "降级通过".equals(step.status()));
        auditService.success("查看调优闭环", jobId, "调优", "闭环可追踪");
        return new TuningDtos.LoopView(jobId, Ids.next("loop"), steps, finished);
    }

    /**
     * 把回流样本同步为评测用例（T-M13-05 第二步的真实落地）。
     *
     * <p>幂等键 {@code tuning:任务ID:样本ID}：同一批样本重复同步只跳过不重复建，
     * 与 MCP 导入、手工创建共用同一张用例表与去重机制，避免出现「训练用的期望」
     * 和「评测用的期望」两套口径。</p>
     *
     * @return 本次新增的用例数
     */
    @Transactional
    public synchronized int syncEvalCases(String jobId) {
        TuningFinetuneJobEntity job = jobRepository.findById(jobId)
                .orElseThrow(() -> BizException.notFound("微调任务不存在：" + jobId));
        String signal = normalizeSignal(job.getSampleScope());
        List<TuningSampleEntity> samples = sampleRepository.findByStatus("已入库").stream()
                .filter(row -> signal == null || signal.equals(row.getFeedbackType()))
                .toList();
        int created = 0;
        for (TuningSampleEntity sample : samples) {
            String dedupKey = SOURCE_TUNING + ":" + jobId + ":" + sample.getId();
            if (evalCaseRepository.existsByDedupKey(dedupKey)) {
                continue;
            }
            if (sample.getInputText() == null || sample.getInputText().isBlank()) {
                continue;
            }
            EvalCaseEntity entity = new EvalCaseEntity();
            entity.setId(Ids.next("evalcase"));
            entity.setName(limit(sample.getInputText(), 200));
            entity.setCategory("调优回流");
            entity.setInputText(sample.getInputText());
            // 用户填写的期望输出是唯一可信的参考，没有期望时退化为「包含」并留待人工补充
            boolean hasExpect = sample.getExpectText() != null && !sample.getExpectText().isBlank();
            entity.setExpectText(hasExpect ? sample.getExpectText() : null);
            entity.setScoring(hasExpect ? "精确" : "包含");
            entity.setWeight(1);
            entity.setDifficulty("中等");
            entity.setSourceType(SOURCE_TUNING);
            entity.setSourceId(jobId);
            entity.setStatus(STATUS_ENABLED);
            entity.setDedupKey(dedupKey);
            entity.setOwner(ActorContext.get());
            entity.setTenantId(tenantScope.currentTenantId());
            entity.setCreatedAt(LocalDateTime.now());
            entity.setUpdatedAt(LocalDateTime.now());
            evalCaseRepository.save(entity);
            created++;
        }
        auditService.success("回流样本同步为评测用例", jobId, "调优",
                "新增 " + created + " 条，语料 " + samples.size() + " 条");
        log.info("回流样本同步评测用例：jobId={} 新增 {} / {}", jobId, created, samples.size());
        return created;
    }

    /**
     * 把微调产物挂到指定智能体上：更新版本号并留痕，作为「版本迭代」的落地动作。
     *
     * <p>只改版本号与提示词版本标记，不修改智能体的上线状态——是否上线由灰度环节决定，
     * 避免调优链路绕过发布审批。</p>
     */
    @Transactional
    public TuningDtos.LoopStepView applyToAgent(String jobId, String agentId) {
        TuningFinetuneJobEntity job = jobRepository.findById(jobId)
                .orElseThrow(() -> BizException.notFound("微调任务不存在：" + jobId));
        if (!"已完成".equals(job.getStage()) && !"已降级".equals(job.getStage())) {
            throw BizException.conflict("任务尚未产出可用结果（当前阶段：" + job.getStage() + "）");
        }
        AgentEntity agent = agentRepository.findById(agentId)
                .orElseThrow(() -> BizException.notFound("智能体不存在：" + agentId));
        String nextVersion = nextVersion(agent.getVersion());
        agent.setVersion(nextVersion);
        agent.setUpdatedAt(LocalDateTime.now());
        agentRepository.save(agent);
        auditService.success("调优结果应用到智能体", agent.getId(), "智能体",
                "任务 " + jobId + "，版本 " + nextVersion + "，操作人 " + ActorContext.get());
        return new TuningDtos.LoopStepView(STEP_VERSION, "版本迭代", "已完成",
                "智能体 " + agent.getName() + " 版本已迭代至 " + nextVersion);
    }

    /* ============================================================
     * 灰度状态判定
     * ============================================================ */

    /**
     * 判定该调优产物是否已在灰度中。
     *
     * <p>依据 M15 的智能体状态机：审批通过后进入「灰度中」，放量完成才是「已上线」，
     * 两者都算走完了灰度环节。没有关联智能体时无从判断，如实返回 false，
     * 由详情文案提示先绑定智能体。</p>
     */
    private boolean grayStarted(TuningFinetuneJobEntity job) {
        AgentEntity agent = linkedAgent(job);
        if (agent == null) {
            return false;
        }
        return GRAY_STATUSES.contains(agent.getStatus());
    }

    private String grayDetail(TuningFinetuneJobEntity job, long synced, boolean inGray) {
        AgentEntity agent = linkedAgent(job);
        if (agent == null) {
            return "尚未关联智能体；先执行「应用到智能体」完成版本迭代，再进入灰度。"
                    + "（如需在闭环中关联，创建微调任务时带上 agentId）";
        }
        if (inGray) {
            return "智能体「" + agent.getName() + "」当前状态 " + agent.getStatus() + "，评测集 " + synced
                    + " 条已在回归门禁中生效";
        }
        if (synced == 0) {
            return "评测集尚未同步，先同步回流样本再进入灰度，否则放量没有回归依据";
        }
        return "评测已就绪，等待在智能体发布页提交审核并进入灰度（当前状态 " + agent.getStatus() + "）";
    }

    /**
     * 找到与本任务关联的智能体：闭环里用「最近一次应用到智能体」的审计不足以定位，
     * 这里按评测用例来源反查——同步评测用例时若指定了智能体则优先使用该绑定。
     * 没有绑定信息时返回 null，由调用方给出「未关联」的如实提示。
     */
    private AgentEntity linkedAgent(TuningFinetuneJobEntity job) {
        if (job.getAgentId() == null || job.getAgentId().isBlank()) {
            return null;
        }
        return agentRepository.findById(job.getAgentId()).orElse(null);
    }

    /** 样本范围归一化为回流信号；全量返回 null */
    private String normalizeSignal(String scope) {
        if (scope == null || scope.isBlank() || "已入库".equals(scope)) {
            return null;
        }
        return switch (scope.toLowerCase()) {
            case "like", "点赞" -> "点赞";
            case "adopt", "采纳" -> "采纳";
            case "correction", "纠错" -> "纠错";
            default -> null;
        };
    }

    private String limit(String text, int max) {
        if (text == null) {
            return "";
        }
        String trimmed = text.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }

    /** v1.2 → v1.3；无法解析时追加 .1，保证版本号单调递增且可读 */
    private String nextVersion(String current) {
        if (current == null || current.isBlank()) {
            return "v1.0";
        }
        String body = current.startsWith("v") ? current.substring(1) : current;
        String[] parts = body.split("\\.");
        try {
            int major = Integer.parseInt(parts[0]);
            int minor = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
            return "v" + major + "." + (minor + 1);
        } catch (NumberFormatException e) {
            return current + ".1";
        }
    }
}

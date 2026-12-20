package com.omnisynth.tuning;

import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.tuning.entity.TuningFinetuneJobEntity;
import com.omnisynth.tuning.entity.TuningFinetuneJobRepository;
import com.omnisynth.tuning.entity.TuningSampleEntity;
import com.omnisynth.tuning.entity.TuningSampleRepository;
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
 * <p>依赖现状说明：评测集（M9）与灰度放量（M15）在本版本尚未上线，
 * 对应步骤如实标记为「未就绪」并给出原因，不做假成功——
 * 这既符合验收口径「每步可追踪」，也避免误导运营以为闭环已打通。</p>
 */
@Service
public class LoopService {

    private static final String STEP_FEEDBACK = "feedback";
    private static final String STEP_EVAL = "eval";
    private static final String STEP_VERSION = "version";
    private static final String STEP_GRAY = "gray";

    private final TuningFinetuneJobRepository jobRepository;
    private final TuningSampleRepository sampleRepository;
    private final AgentRepository agentRepository;
    private final AuditService auditService;

    public LoopService(TuningFinetuneJobRepository jobRepository,
                       TuningSampleRepository sampleRepository,
                       AgentRepository agentRepository,
                       AuditService auditService) {
        this.jobRepository = jobRepository;
        this.sampleRepository = sampleRepository;
        this.agentRepository = agentRepository;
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

        // 第二步：评测集更新——M9 评测模块尚未上线，如实标记未就绪
        steps.add(new TuningDtos.LoopStepView(STEP_EVAL, "评测集更新",
                "未就绪", "评测模块（M9）尚未上线，样本暂未同步为评测用例；样本已带来源定位，接入后可按 sourceId 回填"));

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

        // 第四步：灰度验证——M15 灰度放量尚未上线
        steps.add(new TuningDtos.LoopStepView(STEP_GRAY, "灰度验证",
                "未就绪", "灰度放量（M15）尚未上线；当前可在智能体工作台手动切换模型/提示词做小流量验证"));

        boolean finished = steps.stream().allMatch(step -> "已完成".equals(step.status())
                || "降级通过".equals(step.status()));
        auditService.success("查看调优闭环", jobId, "调优", "闭环可追踪");
        return new TuningDtos.LoopView(jobId, Ids.next("loop"), steps, finished);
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

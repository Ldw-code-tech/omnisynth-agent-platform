package com.omnisynth.tuning;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.common.TenantScope;
import com.omnisynth.notification.NotificationService;
import com.omnisynth.tuning.entity.TuningAnnotationEntity;
import com.omnisynth.tuning.entity.TuningAnnotationRepository;
import com.omnisynth.tuning.entity.TuningSampleEntity;
import com.omnisynth.tuning.entity.TuningSampleRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 标注服务（T-M13-03）。
 *
 * <p>标注流转：</p>
 * <pre>
 * 运营分配 ──▶ 待分配 ──▶ 标注中 ──提交──▶ 待质检 ──通过──▶ 已完成（样本置「已入库」）
 *                                          └──驳回──▶ 标注中（rejectCount+1，可重标）
 * </pre>
 *
 * <p>质检驳回必须能回退：驳回时样本状态退回「标注中」，同一份样本可再次被分配或由原标注人重标，
 * 历史任务保留而不是覆盖，保证「谁改了什么、被打回几次」都可追溯。</p>
 */
@Service
public class AnnotationService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final TuningAnnotationRepository annotationRepository;
    private final TuningSampleRepository sampleRepository;
    private final NotificationService notificationService;
    private final AuditService auditService;
    private final TenantScope tenantScope;

    public AnnotationService(TuningAnnotationRepository annotationRepository,
                             TuningSampleRepository sampleRepository,
                             NotificationService notificationService,
                             AuditService auditService,
                             TenantScope tenantScope) {
        this.annotationRepository = annotationRepository;
        this.sampleRepository = sampleRepository;
        this.notificationService = notificationService;
        this.auditService = auditService;
        this.tenantScope = tenantScope;
    }

    /** 分配标注任务：样本状态置「标注中」，并通知被分配人 */
    @Transactional
    public TuningDtos.AnnotationView assign(TuningDtos.AssignRequest request) {
        if (request.assignee() == null || request.assignee().isBlank()) {
            throw BizException.badRequest("请指定标注人");
        }
        TuningSampleEntity sample = sampleRepository.findById(request.sampleId())
                .orElseThrow(() -> BizException.notFound("样本不存在：" + request.sampleId()));
        if ("已入库".equals(sample.getStatus())) {
            throw BizException.conflict("样本已入库，无需再标注");
        }
        TuningAnnotationEntity entity = new TuningAnnotationEntity();
        entity.setId(Ids.next("ann"));
        entity.setSampleId(sample.getId());
        entity.setAssignee(request.assignee().trim());
        entity.setAssignedBy(ActorContext.get());
        entity.setStatus("标注中");
        entity.setRejectCount(0);
        entity.setDeadline(parseDeadline(request.deadline()));
        entity.setOwner(ActorContext.get());
        entity.setTenantId(tenantScope.currentTenantId());
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        annotationRepository.save(entity);

        sample.setStatus("标注中");
        sample.setUpdatedAt(LocalDateTime.now());
        sampleRepository.save(sample);

        notificationService.notify(entity.getAssignee(), "新的调优标注任务",
                "样本「" + abbreviate(sample.getInputText()) + "」已分配给你，请在标注台完成标注。",
                "待办", "tuning", entity.getId());
        auditService.success("分配标注任务", sample.getId(), "调优", "标注人 " + entity.getAssignee());
        return toView(entity, sample);
    }

    /** 标注人提交：进入待质检 */
    @Transactional
    public TuningDtos.AnnotationView submit(TuningDtos.SubmitRequest request) {
        TuningAnnotationEntity entity = require(request.annotationId());
        if (!"标注中".equals(entity.getStatus()) && !"待分配".equals(entity.getStatus())) {
            throw BizException.conflict("当前状态「" + entity.getStatus() + "」不可提交标注");
        }
        String actor = ActorContext.get();
        if (entity.getAssignee() != null && !entity.getAssignee().isBlank()
                && !entity.getAssignee().equals(actor) && !"系统".equals(actor)) {
            throw new BizException(403, "该标注任务已分配给 " + entity.getAssignee() + "，请勿代提交");
        }
        String judge = request.judge() == null || request.judge().isBlank() ? "修正" : request.judge();
        if (!List.of("好", "差", "修正").contains(judge)) {
            throw BizException.badRequest("标注结论仅支持：好 / 差 / 修正");
        }
        entity.setAssignee(actor);
        entity.setResultText(request.resultText());
        entity.setJudge(judge);
        entity.setStatus("待质检");
        entity.setUpdatedAt(LocalDateTime.now());
        annotationRepository.save(entity);
        auditService.success("提交标注结果", entity.getSampleId(), "调优", "结论 " + judge);
        return toView(entity, sampleOf(entity));
    }

    /**
     * 质检：通过则样本入库可直接用于微调；驳回则回退到「标注中」并通知标注人重标。
     */
    @Transactional
    public TuningDtos.AnnotationView review(TuningDtos.ReviewRequest request) {
        TuningAnnotationEntity entity = require(request.annotationId());
        if (!"待质检".equals(entity.getStatus())) {
            throw BizException.conflict("仅待质检状态可质检，当前为「" + entity.getStatus() + "」");
        }
        TuningSampleEntity sample = sampleOf(entity);
        entity.setReviewer(ActorContext.get());
        entity.setReviewComment(request.comment());
        entity.setUpdatedAt(LocalDateTime.now());
        if (request.approved()) {
            entity.setStatus("已完成");
            sample.setStatus("已入库");
            // 质检通过时把标注答案固化为样本的期望输出，微调任务取的就是这一份
            if (entity.getResultText() != null && !entity.getResultText().isBlank()) {
                sample.setExpectText(entity.getResultText());
            }
            sample.setQualityScore(Math.min(100, Math.max(sample.getQualityScore(), 95)));
        } else {
            if (request.comment() == null || request.comment().isBlank()) {
                throw BizException.badRequest("驳回必须填写原因，便于标注人修正");
            }
            entity.setStatus("标注中");
            entity.setRejectCount(entity.getRejectCount() + 1);
            sample.setStatus("标注中");
            notificationService.notify(entity.getAssignee(), "调优标注被驳回",
                    "样本「" + abbreviate(sample.getInputText()) + "」被驳回：" + request.comment(),
                    "待办", "tuning", entity.getId());
        }
        annotationRepository.save(entity);
        sample.setUpdatedAt(LocalDateTime.now());
        sampleRepository.save(sample);
        auditService.success(request.approved() ? "标注质检通过" : "标注质检驳回",
                sample.getId(), "调优", request.comment() == null ? "" : request.comment());
        return toView(entity, sample);
    }

    /** scope=mine 只看分配给我的；all 看全部（运营/管理员） */
    @Transactional(readOnly = true)
    public List<TuningDtos.AnnotationView> list(String scope, String status) {
        String actor = ActorContext.get();
        boolean mine = "mine".equalsIgnoreCase(scope);
        List<TuningAnnotationEntity> rows;
        // 待分配任务没有 assignee，必须同时出现在「我的」列表里，否则标注人永远领不到活
        if (status != null && !status.isBlank()) {
            rows = annotationRepository.findByStatusOrderByCreatedAtDesc(status);
        } else {
            rows = annotationRepository.findAllByOrderByCreatedAtDesc();
        }
        return rows.stream()
                .filter(row -> !mine || actor.equals(row.getAssignee()) || "待分配".equals(row.getStatus()))
                .map(row -> toView(row, sampleOf(row)))
                .toList();
    }

    /** 标注工作量：用于运营判断分配是否均衡 */
    @Transactional(readOnly = true)
    public List<TuningDtos.AnnotationView> backlog() {
        return annotationRepository.findByStatusOrderByCreatedAtDesc("待分配").stream()
                .map(row -> toView(row, sampleOf(row)))
                .toList();
    }

    private TuningAnnotationEntity require(String id) {
        return annotationRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("标注任务不存在：" + id));
    }

    private TuningSampleEntity sampleOf(TuningAnnotationEntity entity) {
        return sampleRepository.findById(entity.getSampleId())
                .orElseThrow(() -> BizException.notFound("样本不存在：" + entity.getSampleId()));
    }

    private LocalDateTime parseDeadline(String deadline) {
        if (deadline == null || deadline.isBlank()) {
            // 默认 3 天，避免任务无限期挂着
            return LocalDateTime.now().plusDays(3);
        }
        try {
            return LocalDate.parse(deadline).atTime(23, 59, 59);
        } catch (Exception e) {
            throw BizException.badRequest("截止日期格式应为 yyyy-MM-dd");
        }
    }

    private String abbreviate(String text) {
        if (text == null || text.isBlank()) {
            return "（空输入）";
        }
        return text.length() <= 30 ? text : text.substring(0, 30) + "…";
    }

    private TuningDtos.AnnotationView toView(TuningAnnotationEntity entity, TuningSampleEntity sample) {
        return new TuningDtos.AnnotationView(entity.getId(), entity.getSampleId(),
                sample == null ? null : sample.getInputText(),
                sample == null ? null : sample.getOutputText(),
                sample == null ? null : sample.getExpectText(),
                sample == null ? null : sample.getFeedbackType(),
                entity.getAssignee(), entity.getAssignedBy(), entity.getResultText(), entity.getJudge(),
                entity.getStatus(), entity.getReviewer(), entity.getReviewComment(), entity.getRejectCount(),
                entity.getDeadline() == null ? "" : entity.getDeadline().format(TIME_FMT),
                entity.getCreatedAt() == null ? "" : entity.getCreatedAt().format(TIME_FMT));
    }
}

package com.omnisynth.approval;

import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.audit.AuditService;
import com.omnisynth.auth.UserEntity;
import com.omnisynth.auth.UserRepository;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.catalog.ComponentRepository;
import com.omnisynth.notification.NotificationService;
import com.omnisynth.prompt.ExpertRepository;
import com.omnisynth.prompt.PromptTemplateRepository;
import com.omnisynth.workflow.WorkflowEntity;
import com.omnisynth.workflow.WorkflowRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;

/**
 * 发布审批服务。
 *
 * <p>统一处理智能体 / 工作流的上架审批：提交、待办、通过、驳回、撤回。
 * 审批通过后才允许进入灰度；审批人限定为平台管理员与运营角色，除平台管理员外不能审批自己提交的申请。</p>
 */
@Service
public class ApprovalService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    /** 具备发布审批权限的角色 */
    private static final Set<String> REVIEWER_ROLES = Set.of("admin", "operator");

    private final ApprovalRepository repository;
    private final AgentRepository agentRepository;
    private final WorkflowRepository workflowRepository;
    private final ComponentRepository componentRepository;
    /** 提示词模板上架审批（M6） */
    private final PromptTemplateRepository promptTemplateRepository;
    /** 专家上架审批（M6） */
    private final ExpertRepository expertRepository;
    /** 连接器上架审批（M8） */
    private final com.omnisynth.mcp.connector.ConnectorRepository connectorRepository;
    private final UserRepository userRepository;
    private final AuditService auditService;
    private final NotificationService notificationService;
    /** 灰度治理：审批通过进入灰度时初始化放量策略（M15） */
    private final com.omnisynth.governance.gray.GrayReleaseService grayReleaseService;

    public ApprovalService(ApprovalRepository repository,
                           AgentRepository agentRepository,
                           WorkflowRepository workflowRepository,
                           ComponentRepository componentRepository,
                           PromptTemplateRepository promptTemplateRepository,
                           ExpertRepository expertRepository,
                           com.omnisynth.mcp.connector.ConnectorRepository connectorRepository,
                           UserRepository userRepository,
                           AuditService auditService,
                           NotificationService notificationService,
                           com.omnisynth.governance.gray.GrayReleaseService grayReleaseService) {
        this.repository = repository;
        this.agentRepository = agentRepository;
        this.workflowRepository = workflowRepository;
        this.componentRepository = componentRepository;
        this.promptTemplateRepository = promptTemplateRepository;
        this.expertRepository = expertRepository;
        this.connectorRepository = connectorRepository;
        this.userRepository = userRepository;
        this.auditService = auditService;
        this.notificationService = notificationService;
        this.grayReleaseService = grayReleaseService;
    }

    /** 提交审核时创建审批单；同一对象不允许存在多张待审批单 */
    @Transactional
    public void createRequest(String targetType, String targetId, String targetName,
                              String targetVersion, String snapshotJson) {
        createRequest(targetType, targetId, targetName, targetVersion, snapshotJson, ActorContext.get());
    }

    /** 以指定申请人创建审批单：供种子数据补齐等无请求上下文的场景使用 */
    @Transactional
    public void createRequest(String targetType, String targetId, String targetName,
                              String targetVersion, String snapshotJson, String applicant) {
        if (repository.existsByTargetTypeAndTargetIdAndStatus(targetType, targetId, "待审批")) {
            throw BizException.conflict("该对象已有待审批申请，请勿重复提交");
        }
        ApprovalEntity entity = new ApprovalEntity();
        entity.setId(Ids.next("ap"));
        entity.setTargetType(targetType);
        entity.setTargetId(targetId);
        entity.setTargetName(targetName);
        entity.setTargetVersion(targetVersion);
        entity.setApplicant(applicant);
        entity.setStatus("待审批");
        entity.setSnapshotJson(snapshotJson);
        entity.setCreatedAt(LocalDateTime.now());
        entity.setTenantId("t-1");
        repository.save(entity);
        // 站内通知：提醒所有具备审批权限的角色及时处理
        userRepository.findAll().stream()
                .filter(user -> REVIEWER_ROLES.contains(user.getRole()))
                .filter(user -> !applicant.equals(user.getName()))
                .forEach(user -> notificationService.notify(user.getName(),
                        "新的发布审批待处理",
                        "「" + targetName + "」版本 " + targetVersion + " 由 " + applicant + " 提交，请及时审批",
                        "审批", "APPROVAL", entity.getId()));
    }

    /** 服务端分页 + 关键词检索：关键词匹配对象名称、申请人与审批人 */
    @Transactional(readOnly = true)
    public ApprovalDtos.PageView page(String scope, int page, int size, String keyword) {
        int pageNo = Math.max(1, page);
        int pageSize = size <= 0 ? 10 : Math.min(size, 100);
        String kw = keyword == null ? "" : keyword.trim().toLowerCase(java.util.Locale.ROOT);
        List<ApprovalDtos.View> rows = list(scope).stream()
                .filter(row -> kw.isEmpty()
                        || contains(row.targetName(), kw)
                        || contains(row.applicant(), kw)
                        || contains(row.reviewer(), kw))
                .toList();
        int from = Math.min((pageNo - 1) * pageSize, rows.size());
        int to = Math.min(from + pageSize, rows.size());
        return new ApprovalDtos.PageView(rows.subList(from, to), rows.size(), pageNo, pageSize);
    }

    private boolean contains(String value, String keyword) {
        return value != null && value.toLowerCase(java.util.Locale.ROOT).contains(keyword);
    }

    /**
     * 审批列表。
     *
     * @param scope pending 待我审批 / processed 我已处理 / mine 我发起的 / all 全部（仅管理员）
     */
    @Transactional(readOnly = true)
    public List<ApprovalDtos.View> list(String scope) {
        String actor = ActorContext.get();
        String role = roleOf(actor);
        String normalized = scope == null || scope.isBlank() ? "pending" : scope;
        List<ApprovalEntity> rows = switch (normalized) {
            case "processed" -> repository.findByReviewerOrderByReviewedAtDesc(actor);
            case "mine" -> repository.findByApplicantOrderByCreatedAtDesc(actor);
            case "all" -> {
                if (!"admin".equals(role)) {
                    throw new BizException(403, "仅平台管理员可查看全部审批单");
                }
                yield repository.findAllByOrderByCreatedAtDesc();
            }
            default -> REVIEWER_ROLES.contains(role)
                    ? repository.findByStatusOrderByCreatedAtDesc("待审批").stream()
                    .filter(a -> !actor.equals(a.getApplicant()))
                    .toList()
                    : List.of();
        };
        return rows.stream().map(this::toView).toList();
    }

    /** 审批通过：对象进入灰度中，由灰度观察后再全量发布 */
    @Transactional
    public ApprovalDtos.View approve(String id, String opinion) {
        ApprovalEntity entity = requirePending(id);
        ensureReviewer(entity);
        entity.setStatus("已通过");
        markReviewed(entity, opinion);
        updateTargetStatus(entity, "灰度中");
        // M15：进入灰度即写入放量策略（从 5% 起），后续在灰度治理页调档/全量/回滚
        initGrayRelease(entity);
        auditService.success("审批通过", entity.getTargetName(), "发布审批",
                "版本 " + entity.getTargetVersion() + detailOf(opinion));
        notificationService.notify(entity.getApplicant(), "发布审批已通过",
                "「" + entity.getTargetName() + "」版本 " + entity.getTargetVersion() + " 已通过审批，"
                        + ("SKILL".equals(entity.getTargetType()) ? "技能已上架，可在技能广场使用"
                        : "进入灰度"),
                "审批", "APPROVAL", entity.getId());
        return toView(entity);
    }

    /** 审批驳回：必须填写意见，对象退回草稿 */
    @Transactional
    public ApprovalDtos.View reject(String id, String opinion) {
        if (opinion == null || opinion.isBlank()) {
            throw BizException.badRequest("驳回必须填写审批意见");
        }
        ApprovalEntity entity = requirePending(id);
        ensureReviewer(entity);
        entity.setStatus("已驳回");
        markReviewed(entity, opinion);
        updateTargetStatus(entity, "草稿");
        auditService.success("审批驳回", entity.getTargetName(), "发布审批",
                "版本 " + entity.getTargetVersion() + detailOf(opinion));
        notificationService.notify(entity.getApplicant(), "发布审批被驳回",
                "「" + entity.getTargetName() + "」版本 " + entity.getTargetVersion()
                        + " 被驳回" + ("SKILL".equals(entity.getTargetType()) ? "，技能已退回待上架" : "")
                        + "，原因：" + opinion,
                "审批", "APPROVAL", entity.getId());
        return toView(entity);
    }

    /** 申请人撤回：仅限本人待审批的申请 */
    @Transactional
    public ApprovalDtos.View withdraw(String id) {
        ApprovalEntity entity = requirePending(id);
        String actor = ActorContext.get();
        if (!actor.equals(entity.getApplicant())) {
            throw new BizException(403, "只能撤回自己提交的审批申请");
        }
        entity.setStatus("已撤回");
        entity.setReviewer(actor);
        entity.setReviewedAt(LocalDateTime.now());
        repository.save(entity);
        updateTargetStatus(entity, "草稿");
        auditService.success("撤回审批", entity.getTargetName(), "发布审批", "版本 " + entity.getTargetVersion());
        return toView(entity);
    }

    private ApprovalEntity requirePending(String id) {
        ApprovalEntity entity = repository.findById(id)
                .orElseThrow(() -> BizException.notFound("审批单不存在：" + id));
        if (!"待审批".equals(entity.getStatus())) {
            throw BizException.conflict("审批单已处理，不能重复操作");
        }
        return entity;
    }

    /** 审批人约束：具备审核角色；平台管理员可审批本人提交的申请（避免单管理员环境审批链中断） */
    private void ensureReviewer(ApprovalEntity entity) {
        String actor = ActorContext.get();
        String role = roleOf(actor);
        if (!REVIEWER_ROLES.contains(role)) {
            throw new BizException(403, "当前角色无发布审批权限");
        }
        if (actor.equals(entity.getApplicant()) && !"admin".equals(role)) {
            throw new BizException(403, "不能审批自己提交的申请");
        }
    }

    private void markReviewed(ApprovalEntity entity, String opinion) {
        entity.setReviewer(ActorContext.get());
        entity.setReviewedAt(LocalDateTime.now());
        entity.setOpinion(opinion == null ? "" : opinion.trim());
        repository.save(entity);
    }

    /**
     * 同步对象状态：Agent / 工作流走灰度语义，技能走组件上架语义。
     *
     * <p>技能复用组件记录，审批通过即「已上架」、驳回退回「待上架」；
     * 若沿用 Agent 的「灰度中」，技能会被卡在组件广场筛不到的中间态（T-M3-11）。</p>
     */
    private void updateTargetStatus(ApprovalEntity approval, String status) {
        LocalDateTime now = LocalDateTime.now();
        if ("AGENT".equals(approval.getTargetType())) {
            agentRepository.findById(approval.getTargetId()).ifPresent(agent -> {
                agent.setStatus(status);
                agent.setUpdatedAt(now);
                agentRepository.save(agent);
            });
            return;
        }
        if ("WORKFLOW".equals(approval.getTargetType())) {
            workflowRepository.findById(approval.getTargetId()).ifPresent(workflow -> {
                workflow.setStatus(status);
                workflow.setUpdatedAt(now);
                workflowRepository.save(workflow);
            });
            return;
        }        // 技能上架审核（T-M3-11）：技能复用组件记录，审批通过即「已上架」，驳回退回「待上架」
        // 组件没有「灰度中」这个语义状态，直接沿用旧逻辑会让技能卡在灰度中无法被检索到
        if ("SKILL".equals(approval.getTargetType())) {
            String targetStatus = "灰度中".equals(status) ? "已上架" : "待上架";
            componentRepository.findById(approval.getTargetId()).ifPresent(component -> {
                component.setStatus(targetStatus);
                component.setUpdatedAt(now);
                componentRepository.save(component);
            });
            return;
        }
        // 提示词模板与专家上架（T-M6-07）：没有灰度语义，通过即「已发布」，其余（驳回/撤回）回「草稿」
        if ("PROMPT".equals(approval.getTargetType())) {
            String targetStatus = "灰度中".equals(status) ? "已发布" : "草稿";
            promptTemplateRepository.findById(approval.getTargetId()).ifPresent(template -> {
                template.setStatus(targetStatus);
                template.setUpdatedAt(now);
                promptTemplateRepository.save(template);
            });
            return;
        }
        // 连接器上架审核（T-M8-08）：没有灰度语义，通过即「已上架」，驳回/撤回回「调试中」
        if ("CONNECTOR".equals(approval.getTargetType())) {
            String targetStatus = "灰度中".equals(status) ? "已上架" : "调试中";
            connectorRepository.findById(approval.getTargetId()).ifPresent(connector -> {
                connector.setStatus(targetStatus);
                connector.setUpdatedAt(now);
                connectorRepository.save(connector);
            });
            return;
        }
        if ("EXPERT".equals(approval.getTargetType())) {
            String targetStatus = "灰度中".equals(status) ? "已发布" : "草稿";
            expertRepository.findById(approval.getTargetId()).ifPresent(expert -> {
                expert.setStatus(targetStatus);
                expert.setUpdatedAt(now);
                expertRepository.save(expert);
            });
            return;
        }
        throw BizException.badRequest("不支持的审批对象类型：" + approval.getTargetType());
    }

    /**
     * 进入灰度时初始化放量策略（M15）。
     *
     * <p>只为 AGENT / WORKFLOW 初始化；技能在审批通过时直接上架，不存在灰度放量阶段。
     * 版本号取审批单上的目标版本，作为灰度版本；基线版本留空由灰度治理页在首次全量时补齐。</p>
     */
    private void initGrayRelease(ApprovalEntity approval) {
        String type = approval.getTargetType();
        if (!"AGENT".equals(type) && !"WORKFLOW".equals(type)) {
            return;
        }
        grayReleaseService.onEnterGray(type, approval.getTargetId(), approval.getTargetName(),
                approval.getTargetVersion(), null);
    }

    private String roleOf(String actor) {
        return userRepository.findFirstByName(actor).map(UserEntity::getRole).orElse("");
    }

    private String detailOf(String opinion) {
        return opinion == null || opinion.isBlank() ? "" : " · " + opinion.trim();
    }

    private ApprovalDtos.View toView(ApprovalEntity entity) {
        return new ApprovalDtos.View(
                entity.getId(),
                entity.getTargetType(),
                entity.getTargetId(),
                entity.getTargetName(),
                entity.getTargetVersion(),
                entity.getApplicant(),
                entity.getStatus(),
                entity.getReviewer(),
                entity.getReviewedAt() == null ? null : TIME_FMT.format(entity.getReviewedAt()),
                entity.getOpinion(),
                entity.getSnapshotJson(),
                TIME_FMT.format(entity.getCreatedAt()));
    }
}

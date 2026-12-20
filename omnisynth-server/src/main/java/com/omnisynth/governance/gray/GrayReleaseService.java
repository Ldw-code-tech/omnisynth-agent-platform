package com.omnisynth.governance.gray;

import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.common.TenantScope;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;

/**
 * 灰度放量治理服务（M15 / T-M15-01、T-M15-05、T-M15-06）。
 *
 * <p>职责边界：本服务只管理「放量比例 + 人群白名单 + 放量阶段」，
 * 对象的生命周期状态（灰度中 / 已上线）仍由 {@code AgentService} /
 * {@code WorkflowService} 负责，二者通过 {@code targetType + targetId} 关联，
 * 不复制对象配置，避免出现两个真相源。</p>
 */
@Service
public class GrayReleaseService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /** 放量档位：PRD 6.6 的五档，禁止任意比例（避免绕过评审悄悄放量） */
    public static final Set<Integer> RATIOS = Set.of(0, 5, 20, 50, 100);

    public static final String TYPE_AGENT = "AGENT";
    public static final String TYPE_WORKFLOW = "WORKFLOW";

    private static final String STATUS_GRAY = "灰度中";
    private static final String STATUS_FULL = "已全量";
    private static final String STATUS_ROLLBACK = "已回滚";

    private final GrayReleaseRepository releaseRepository;
    private final GrayReleaseLogRepository logRepository;
    private final AgentRepository agentRepository;
    private final AuditService auditService;
    private final TenantScope tenantScope;

    public GrayReleaseService(GrayReleaseRepository releaseRepository, GrayReleaseLogRepository logRepository,
                              AgentRepository agentRepository, AuditService auditService,
                              TenantScope tenantScope) {
        this.releaseRepository = releaseRepository;
        this.logRepository = logRepository;
        this.agentRepository = agentRepository;
        this.auditService = auditService;
        this.tenantScope = tenantScope;
    }

    /* ============================================================
     * 查询
     * ============================================================ */

    @Transactional(readOnly = true)
    public List<GrayDtos.ReleaseView> list(String status) {
        List<GrayReleaseEntity> rows = status == null || status.isBlank()
                ? releaseRepository.findAllByOrderByUpdatedAtDesc()
                : releaseRepository.findByStatusOrderByUpdatedAtDesc(status);
        return rows.stream()
                .filter(r -> tenantScope.canAccess(r.getTenantId()))
                .map(this::toView)
                .toList();
    }

    /**
     * 读取对象的放量策略。
     *
     * <p>首次访问时按当前状态惰性生成：灰度中从 5% 起、已上线直接 100%，
     * 这样存量对象不需要回填数据就能被界面正常展示（存量平滑）。</p>
     */
    @Transactional
    public GrayDtos.ReleaseView detail(String targetType, String targetId) {
        GrayReleaseEntity entity = releaseRepository
                .findByTargetTypeAndTargetId(normalizeType(targetType), targetId)
                .orElseGet(() -> initFromTarget(targetType, targetId));
        return toView(entity);
    }

    @Transactional(readOnly = true)
    public List<GrayDtos.LogView> logs(String targetType, String targetId) {
        return logRepository.findByTargetTypeAndTargetIdOrderByCreatedAtDesc(
                        normalizeType(targetType), targetId).stream()
                .map(this::toLogView)
                .toList();
    }

    /* ============================================================
     * 调档 / 白名单
     * ============================================================ */

    /**
     * 调整放量策略：比例与三级白名单都是「传了才改」。
     *
     * <p>每次变更同时写三条留痕：流水表（比例/人群前后值）、审计日志（谁做了什么）、
     * 以及实体上的 operator / lastAdjustedAt（面板展示）。</p>
     */
    @Transactional
    public GrayDtos.ReleaseView adjust(String targetType, String targetId, GrayDtos.ReleaseRequest request) {
        GrayReleaseEntity entity = requireOrInit(targetType, targetId);
        requireGray(entity);
        Integer before = entity.getRatio();
        String audienceBefore = audienceOf(entity);

        if (request.ratio() != null) {
            int ratio = request.ratio();
            if (!RATIOS.contains(ratio)) {
                throw BizException.badRequest("放量比例仅支持 0 / 5 / 20 / 50 / 100，当前传值：" + ratio);
            }
            entity.setRatio(ratio);
        }
        if (request.whiteTenants() != null) {
            entity.setWhiteTenants(GrayReleaseRouter.join(request.whiteTenants()));
        }
        if (request.whiteRoles() != null) {
            entity.setWhiteRoles(GrayReleaseRouter.join(request.whiteRoles()));
        }
        if (request.whiteUsers() != null) {
            entity.setWhiteUsers(GrayReleaseRouter.join(request.whiteUsers()));
        }
        String audienceAfter = audienceOf(entity);
        entity.setOperator(ActorContext.get());
        entity.setLastAdjustedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        releaseRepository.save(entity);

        Integer after = entity.getRatio();
        String action = (after != null && after == 0 && (before == null || before > 0)) ? "暂停"
                : (before != null && before == 0 && after > 0) ? "恢复" : "调档";
        recordLog(entity, action, before, after, audienceBefore, audienceAfter, request.reason());
        auditService.success("调整灰度放量", entity.getTargetName(), "灰度治理",
                "比例 " + before + "% → " + after + "%，人群 " + audienceAfter);
        return toView(entity);
    }

    /**
     * 一键全量：灰度版本放量到 100%，放量阶段置为已全量。
     *
     * <p>与「调节比例到 100」的区别在于：本动作是发布确认，必须写明理由，
     * 且在审计里单独成为一条动作，便于复盘「什么时候正式放全量」。</p>
     */
    @Transactional
    public GrayDtos.ReleaseView fullRelease(String targetType, String targetId, String reason) {
        GrayReleaseEntity entity = requireOrInit(targetType, targetId);
        requireGray(entity);
        if (reason == null || reason.isBlank()) {
            throw BizException.badRequest("一键全量必须填写发布说明");
        }
        Integer before = entity.getRatio();
        String audienceBefore = audienceOf(entity);
        entity.setRatio(100);
        entity.setStatus(STATUS_FULL);
        entity.setOperator(ActorContext.get());
        entity.setLastAdjustedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        releaseRepository.save(entity);

        recordLog(entity, "全量", before, 100, audienceBefore, audienceOf(entity), reason);
        auditService.success("灰度一键全量", entity.getTargetName(), "灰度治理",
                "版本 " + entity.getGrayVersion() + " 放量 100%：" + reason.trim());
        return toView(entity);
    }

    /**
     * 一键回滚：比例归 0，放量阶段置为已回滚，并把对象状态退回灰度中。
     *
     * <p>回滚只切流量，不改提示词/模型等配置——配置回退走版本回滚，
     * 两者语义必须分开，否则「回滚」会同时改配置与流量，无法定位问题来源。</p>
     */
    @Transactional
    public GrayDtos.ReleaseView rollback(String targetType, String targetId, String reason) {
        GrayReleaseEntity entity = requireOrInit(targetType, targetId);
        if (STATUS_ROLLBACK.equals(entity.getStatus())) {
            throw BizException.conflict("当前已是回滚状态，无需重复回滚");
        }
        if (reason == null || reason.isBlank()) {
            throw BizException.badRequest("回滚必须填写原因");
        }
        Integer before = entity.getRatio();
        String audienceBefore = audienceOf(entity);
        entity.setRatio(0);
        entity.setStatus(STATUS_ROLLBACK);
        entity.setOperator(ActorContext.get());
        entity.setLastAdjustedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        releaseRepository.save(entity);

        recordLog(entity, "回滚", before, 0, audienceBefore, audienceOf(entity), reason);
        // 对象状态同步退回灰度中，避免 os_agent 仍显示已上线但流量已归零的矛盾
        if (TYPE_AGENT.equals(entity.getTargetType())) {
            agentRepository.findById(entity.getTargetId()).ifPresent(agent -> {
                agent.setStatus(STATUS_GRAY);
                agent.setUpdatedAt(LocalDateTime.now());
                agentRepository.save(agent);
            });
        }
        auditService.success("灰度一键回滚", entity.getTargetName(), "灰度治理",
                "回滚到基线版本 " + entity.getBaselineVersion() + "：" + reason.trim());
        return toView(entity);
    }

    /**
     * 审批通过进入灰度时调用：初始化放量策略，从 5% 起放量。
     *
     * <p>幂等：对象已有策略且处于灰度中时只更新版本号，不重置已调好的比例，
     * 避免重新审批一次就把放量进度打回 5%。</p>
     */
    @Transactional
    public void onEnterGray(String targetType, String targetId, String targetName, String version, String baseline) {
        String type = normalizeType(targetType);
        GrayReleaseEntity entity = releaseRepository.findByTargetTypeAndTargetId(type, targetId)
                .orElseGet(() -> newRelease(type, targetId));
        entity.setTargetName(targetName);
        entity.setGrayVersion(version);
        if (entity.getBaselineVersion() == null || entity.getBaselineVersion().isBlank()) {
            entity.setBaselineVersion(baseline);
        }
        if (!STATUS_GRAY.equals(entity.getStatus())) {
            entity.setRatio(5);
            entity.setStatus(STATUS_GRAY);
        }
        entity.setUpdatedAt(LocalDateTime.now());
        releaseRepository.save(entity);
    }

    /* ============================================================
     * 内部
     * ============================================================ */

    /** 惰性初始化：按对象当前状态推断放量阶段与比例 */
    private GrayReleaseEntity initFromTarget(String targetType, String targetId) {
        String type = normalizeType(targetType);
        AgentEntity agent = TYPE_AGENT.equals(type) ? agentRepository.findById(targetId).orElse(null) : null;
        String status = agent == null ? null : agent.getStatus();
        GrayReleaseEntity entity = newRelease(type, targetId);
        if (agent != null) {
            entity.setTargetName(agent.getName());
            entity.setOwner(agent.getOwner());
            entity.setTenantId(agent.getTenantId() == null ? "t-1" : agent.getTenantId());
            entity.setGrayVersion(agent.getVersion());
        }
        if (STATUS_GRAY.equals(status)) {
            entity.setRatio(5);
            entity.setStatus(STATUS_GRAY);
        } else {
            // 已上线 / 草稿 / 已下线：不属于灰度放量阶段，按已全量解释（存量平滑）
            entity.setRatio(100);
            entity.setStatus(STATUS_FULL);
        }
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        entity.setOperator(ActorContext.get());
        entity.setLastAdjustedAt(LocalDateTime.now());
        releaseRepository.save(entity);
        return entity;
    }

    private GrayReleaseEntity requireOrInit(String targetType, String targetId) {
        String type = normalizeType(targetType);
        return releaseRepository.findByTargetTypeAndTargetId(type, targetId)
                .orElseGet(() -> initFromTarget(type, targetId));
    }

    private GrayReleaseEntity newRelease(String type, String targetId) {
        GrayReleaseEntity entity = new GrayReleaseEntity();
        entity.setId(Ids.next("gray"));
        entity.setTargetType(type);
        entity.setTargetId(targetId);
        entity.setTenantId(tenantScope.currentTenantId());
        entity.setRatio(100);
        entity.setStatus(STATUS_FULL);
        return entity;
    }

    /** 只有灰度中的对象可以调档；已全量/已回滚需先重新进入灰度 */
    private void requireGray(GrayReleaseEntity entity) {
        if (!STATUS_GRAY.equals(entity.getStatus())) {
            throw BizException.conflict("当前放量阶段为「" + entity.getStatus() + "」，只有灰度中的对象可以调档");
        }
    }

    private String normalizeType(String targetType) {
        String type = targetType == null ? "" : targetType.trim().toUpperCase(java.util.Locale.ROOT);
        if (!TYPE_AGENT.equals(type) && !TYPE_WORKFLOW.equals(type)) {
            throw BizException.badRequest("不支持的发布对象类型：" + targetType);
        }
        return type;
    }

    private void recordLog(GrayReleaseEntity entity, String action, Integer before, Integer after,
                           String audienceBefore, String audienceAfter, String reason) {
        GrayReleaseLogEntity logEntity = new GrayReleaseLogEntity();
        logEntity.setId(Ids.next("grlog"));
        logEntity.setReleaseId(entity.getId());
        logEntity.setTargetType(entity.getTargetType());
        logEntity.setTargetId(entity.getTargetId());
        logEntity.setTargetName(entity.getTargetName());
        logEntity.setTenantId(entity.getTenantId());
        logEntity.setAction(action);
        logEntity.setRatioBefore(before);
        logEntity.setRatioAfter(after);
        logEntity.setAudienceBefore(audienceBefore);
        logEntity.setAudienceAfter(audienceAfter);
        logEntity.setOperator(ActorContext.get());
        logEntity.setReason(reason == null || reason.isBlank() ? null : reason.trim());
        logEntity.setCreatedAt(LocalDateTime.now());
        logRepository.save(logEntity);
    }

    /** 人群快照：三级合并成一行文本存入流水，回看时能还原当时放给了谁 */
    private String audienceOf(GrayReleaseEntity entity) {
        String text = "租户=" + nullIfEmpty(entity.getWhiteTenants())
                + ";角色=" + nullIfEmpty(entity.getWhiteRoles())
                + ";用户=" + nullIfEmpty(entity.getWhiteUsers());
        return text.length() > 1000 ? text.substring(0, 1000) : text;
    }

    private String nullIfEmpty(String text) {
        return text == null || text.isBlank() ? "无" : text;
    }

    private GrayDtos.ReleaseView toView(GrayReleaseEntity entity) {
        return new GrayDtos.ReleaseView(
                entity.getId(),
                entity.getTargetType(),
                entity.getTargetId(),
                entity.getTargetName(),
                entity.getStatus(),
                entity.getGrayVersion(),
                entity.getBaselineVersion(),
                entity.getRatio(),
                GrayReleaseRouter.split(entity.getWhiteTenants()),
                GrayReleaseRouter.split(entity.getWhiteRoles()),
                GrayReleaseRouter.split(entity.getWhiteUsers()),
                entity.getOperator(),
                entity.getLastAdjustedAt() == null ? "" : entity.getLastAdjustedAt().format(TIME_FMT),
                entity.getUpdatedAt() == null ? "" : entity.getUpdatedAt().format(TIME_FMT));
    }

    private GrayDtos.LogView toLogView(GrayReleaseLogEntity entity) {
        return new GrayDtos.LogView(
                entity.getId(),
                entity.getAction(),
                entity.getRatioBefore(),
                entity.getRatioAfter(),
                GrayReleaseRouter.split(entity.getAudienceBefore()),
                GrayReleaseRouter.split(entity.getAudienceAfter()),
                entity.getOperator(),
                entity.getReason(),
                entity.getCreatedAt() == null ? "" : entity.getCreatedAt().format(TIME_FMT));
    }
}

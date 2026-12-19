package com.omnisynth.square;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.developer.DevAppEntity;
import com.omnisynth.developer.DevAppRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Comparator;

/**
 * 试用额度服务（T-M12-07）。
 *
 * <p>额度上限配置在开发者应用上（{@code trialCalls / trialTokens}），用量按
 * 「用户 × 资产」记录在 {@code os_square_trial}。资产与应用通过责任人关联：
 * 资产责任人名下的应用即该资产的试用额度来源，避免再建一张资产-应用映射表。</p>
 *
 * <p>0 表示不限制；超额时抛出 409 并给出具体用量，让前端能直接提示剩余额度。</p>
 */
@Service
public class SquareTrialService {

    private final SquareTrialRepository trialRepository;
    private final DevAppRepository appRepository;
    private final SquareSubjectResolver subjectResolver;
    private final AuditService auditService;

    public SquareTrialService(SquareTrialRepository trialRepository, DevAppRepository appRepository,
                              SquareSubjectResolver subjectResolver, AuditService auditService) {
        this.trialRepository = trialRepository;
        this.appRepository = appRepository;
        this.subjectResolver = subjectResolver;
        this.auditService = auditService;
    }

    /**
     * 资产当前的试用额度。
     *
     * @param subjectType 资产类型
     * @param subjectId   资产 ID
     * @param appId       可选，指定应用；不传时取资产责任人最新的应用
     */
    @Transactional(readOnly = true)
    public SquareDtos.TrialQuota quota(String subjectType, String subjectId, String appId) {
        String type = subjectResolver.normalizeType(subjectType);
        SquareSubjectResolver.SubjectInfo info = subjectResolver.require(type, subjectId);
        DevAppEntity app = resolveApp(info.owner(), appId);
        SquareTrialEntity usage = trialRepository
                .findBySubjectTypeAndSubjectIdAndOwner(type, subjectId, ActorContext.get())
                .orElse(null);
        int usedCalls = usage == null ? 0 : usage.getUsedCount();
        long usedTokens = usage == null ? 0 : usage.getUsedTokens();
        int limitCalls = app == null ? 0 : app.getTrialCalls();
        long limitTokens = app == null ? 0 : app.getTrialTokens();
        boolean exhausted = (limitCalls > 0 && usedCalls >= limitCalls)
                || (limitTokens > 0 && usedTokens >= limitTokens);
        return new SquareDtos.TrialQuota(type, subjectId, limitCalls, usedCalls, limitTokens, usedTokens,
                exhausted);
    }

    /**
     * 消耗一次试用额度。
     *
     * <p>先校验再累加，保证超额请求不会写入用量；Token 用量按实际消耗累加，
     * 与次数额度独立判定。</p>
     *
     * @param tokens 本次消耗 Token 数，未知时传 0
     */
    @Transactional
    public SquareDtos.TrialQuota consume(String subjectType, String subjectId, String appId, long tokens) {
        SquareDtos.TrialQuota current = quota(subjectType, subjectId, appId);
        if (current.exhausted()) {
            throw BizException.conflict("试用额度已用尽（次数 " + current.usedCalls() + "/" + current.limitCalls()
                    + "，Token " + current.usedTokens() + "/" + current.limitTokens() + "），请联系开发者开通正式调用");
        }
        SquareTrialEntity usage = trialRepository
                .findBySubjectTypeAndSubjectIdAndOwner(current.subjectType(), subjectId, ActorContext.get())
                .orElseGet(() -> {
                    SquareTrialEntity created = new SquareTrialEntity();
                    created.setId(Ids.next("tri"));
                    created.setSubjectType(current.subjectType());
                    created.setSubjectId(subjectId);
                    created.setOwner(ActorContext.get());
                    created.setCreatedAt(LocalDateTime.now());
                    return created;
                });
        usage.setUsedCount(usage.getUsedCount() + 1);
        usage.setUsedTokens(usage.getUsedTokens() + Math.max(0, tokens));
        usage.setUpdatedAt(LocalDateTime.now());
        trialRepository.save(usage);
        auditService.success("试用资产", subjectId, current.subjectType(),
                usage.getUsedCount() + " 次 / " + usage.getUsedTokens() + " tokens");
        return quota(subjectType, subjectId, appId);
    }

    /** 取责任人名下应用；指定 appId 时校验归属，避免借用他人额度 */
    private DevAppEntity resolveApp(String owner, String appId) {
        if (appId != null && !appId.isBlank()) {
            DevAppEntity app = appRepository.findById(appId)
                    .orElseThrow(() -> BizException.notFound("开发者应用不存在：" + appId));
            if (owner != null && !owner.equals(app.getOwner())) {
                throw BizException.badRequest("该应用不属于此资产的开发者，无法作为试用额度来源");
            }
            return app;
        }
        if (owner == null) {
            return null;
        }
        return appRepository.findByOwnerOrderByUpdatedAtDesc(owner).stream()
                .filter(app -> app.getTrialCalls() > 0 || app.getTrialTokens() > 0)
                .max(Comparator.comparing(DevAppEntity::getUpdatedAt,
                        Comparator.nullsFirst(Comparator.naturalOrder())))
                .orElse(null);
    }
}

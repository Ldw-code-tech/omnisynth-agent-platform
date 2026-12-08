package com.omnisynth.audit;

import com.omnisynth.common.ActorContext;
import com.omnisynth.common.Ids;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 审计留痕服务。
 *
 * <p>约定：所有管理类与高风险动作（保存、发布、执行、确认、驳回、取消）必须留痕。
 * 这里使用独立事务（REQUIRES_NEW），保证主流程回滚时审计记录仍然保留。</p>
 */
@Service
public class AuditService {

    private final AuditRepository auditRepository;
    private final com.omnisynth.common.TenantScope tenantScope;

    public AuditService(AuditRepository auditRepository, com.omnisynth.common.TenantScope tenantScope) {
        this.auditRepository = auditRepository;
        this.tenantScope = tenantScope;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(String action, String resource, String resourceType, String result, String detail) {
        AuditEntity entity = new AuditEntity();
        entity.setId(Ids.next("log"));
        entity.setTime(LocalDateTime.now());
        entity.setActor(ActorContext.get());
        entity.setTenantId(tenantScope.currentTenantId());
        entity.setAction(action);
        entity.setResource(resource);
        entity.setResourceType(resourceType);
        entity.setResult(result);
        entity.setIp("127.0.0.1");
        entity.setDetail(detail);
        auditRepository.save(entity);
    }

    public void success(String action, String resource, String resourceType, String detail) {
        record(action, resource, resourceType, "成功", detail);
    }

    public List<AuditEntity> latest(int limit) {
        return auditRepository.latest(limit);
    }
}

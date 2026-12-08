package com.omnisynth.common;

import com.omnisynth.system.TenantEntity;
import com.omnisynth.system.TenantRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 租户调用量计量与配额拦截。
 *
 * <p>在大模型调用、MCP 工具调用等计费动作前调用 {@link #consume()}：
 * 先过配额再真正调用，计数在前、调用失败不回滚（一次调用请求即一次计量，
 * 保持计量口径简单可靠）。只依赖租户仓储与租户上下文，不引用业务服务，避免循环依赖。</p>
 */
@Service
public class TenantQuotaService {

    private final TenantRepository tenantRepository;
    private final TenantScope tenantScope;

    public TenantQuotaService(TenantRepository tenantRepository, TenantScope tenantScope) {
        this.tenantRepository = tenantRepository;
        this.tenantScope = tenantScope;
    }

    /**
     * 计量一次调用：未超配额则调用量 +1 落库放行，超限抛 429 中断调用。
     *
     * <p>配额口径与「系统管理 · 租户」一致：callQuota 为 0 时按席位自动估算（席位 × 10000），
     * 估算后仍为 0（未配置席位）视为不限量；租户不存在（平台级数据）时直接跳过，不做拦截。</p>
     */
    @Transactional
    public void consume() {
        TenantEntity tenant = tenantRepository.findById(tenantScope.currentTenantId()).orElse(null);
        if (tenant == null) {
            // 平台级数据 / 无租户归属：跳过计量，保持简单
            return;
        }
        long quota = tenant.getCallQuota() > 0 ? tenant.getCallQuota() : (long) tenant.getSeats() * 10000;
        if (quota > 0 && tenant.getCalls() >= quota) {
            throw new BizException(429, "租户调用配额已用尽，请联系管理员调整配额");
        }
        tenant.setCalls(tenant.getCalls() + 1);
        tenantRepository.save(tenant);
    }
}

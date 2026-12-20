package com.omnisynth.authz;

import com.omnisynth.config.OmniProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 授权决策路由与降级（T-M16-11）。
 *
 * <p>裁决链：</p>
 * <ol>
 *   <li>未配置 OPA → 直接走内置 RBAC；</li>
 *   <li>配置了 OPA 且未熔断 → 以 {@code omnisynth.opa.timeout-ms}（默认 200ms）请求，
 *       成功即返回；</li>
 *   <li>超时/报错 → 连续失败计数 +1，达到 {@code breaker-threshold} 后熔断
 *       {@code breaker-open-seconds} 秒，期间直接走内置 RBAC，避免每个请求都等满超时；</li>
 *   <li>降级时若 {@code opa.fail-open=false}（默认），回落内置 RBAC 真实判定，
 *       保证「OPA 断连功能权限不失效」而不是无脑放行。</li>
 * </ol>
 *
 * <p>统计数据供设置页「策略引擎」行展示：降级次数、最近降级时间、当前是否熔断。</p>
 */
@Service
public class AuthorizationRouter {

    private static final Logger log = LoggerFactory.getLogger(AuthorizationRouter.class);
    private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final OmniProperties properties;
    private final BuiltinRbacDecisionPoint builtin;
    private final OpaDecisionPoint opa;

    private final AtomicLong degradedCount = new AtomicLong();
    private final AtomicLong totalCount = new AtomicLong();
    private final AtomicInteger consecutiveFailures = new AtomicInteger();
    private volatile long breakerOpenUntil = 0L;
    private volatile String lastDegradeReason = "";
    private volatile String lastDegradeAt = "";

    public AuthorizationRouter(OmniProperties properties, BuiltinRbacDecisionPoint builtin,
                               OpaDecisionPoint opa) {
        this.properties = properties;
        this.builtin = builtin;
        this.opa = opa;
    }

    /**
     * 裁决入口。
     *
     * @param request 裁决输入
     * @return 裁决结果；{@code degraded=true} 表示本次经历了降级
     */
    public AuthorizationDecisionPoint.Decision decide(AuthorizationDecisionPoint.Request request) {
        totalCount.incrementAndGet();
        if (!opa.configured()) {
            return builtin.decide(request);
        }
        if (breakerOpen()) {
            return degrade(request, "OPA 熔断中（连续失败 " + consecutiveFailures.get() + " 次）");
        }
        AuthorizationDecisionPoint.Decision decision = opa.decide(request);
        if ("unconfigured".equals(decision.decision())) {
            return builtin.decide(request);
        }
        if (decision.degraded()) {
            consecutiveFailures.incrementAndGet();
            int threshold = Math.max(1, properties.getOpa().getBreakerThreshold());
            if (consecutiveFailures.get() >= threshold) {
                breakerOpenUntil = System.currentTimeMillis()
                        + Math.max(1, properties.getOpa().getBreakerOpenSeconds()) * 1000L;
                log.warn("OPA 连续失败 {} 次，熔断 {} 秒", consecutiveFailures.get(),
                        properties.getOpa().getBreakerOpenSeconds());
            }
            return degrade(request, decision.reason());
        }
        consecutiveFailures.set(0);
        return decision;
    }

    /** 是否允许执行；拒绝时抛出 403（口径与治理中心一致） */
    public void require(AuthorizationDecisionPoint.Request request) {
        AuthorizationDecisionPoint.Decision decision = decide(request);
        if (!decision.allowed()) {
            throw new com.omnisynth.common.BizException(403,
                    "无权执行该操作：" + decision.reason());
        }
    }

    public boolean opaConfigured() {
        return opa.configured();
    }

    public boolean breakerOpen() {
        return System.currentTimeMillis() < breakerOpenUntil;
    }

    public long degradedCount() {
        return degradedCount.get();
    }

    public long totalCount() {
        return totalCount.get();
    }

    public String lastDegradeReason() {
        return lastDegradeReason;
    }

    public String lastDegradeAt() {
        return lastDegradeAt;
    }

    public int consecutiveFailures() {
        return consecutiveFailures.get();
    }

    /** 当前生效的决策方：熔断或未配置时为 builtin */
    public String activeDecisionPoint() {
        if (!opa.configured()) {
            return "builtin";
        }
        return breakerOpen() ? "builtin" : "opa";
    }

    private AuthorizationDecisionPoint.Decision degrade(
            AuthorizationDecisionPoint.Request request, String reason) {
        degradedCount.incrementAndGet();
        lastDegradeReason = reason;
        lastDegradeAt = LocalDateTime.now().format(FORMAT);
        if (properties.getOpa().isFailOpen()) {
            return new AuthorizationDecisionPoint.Decision(true, "allow",
                    "OPA 不可用（" + reason + "），已按 fail-open 放行", "fail-open", true, builtin.name());
        }
        AuthorizationDecisionPoint.Decision fallback = builtin.decide(request);
        return new AuthorizationDecisionPoint.Decision(fallback.allowed(), fallback.decision(),
                "OPA 不可用（" + reason + "），已回落内置 RBAC：" + fallback.reason(),
                fallback.policy(), true, builtin.name());
    }
}

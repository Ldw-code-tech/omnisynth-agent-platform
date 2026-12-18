package com.omnisynth.observe;

import com.omnisynth.common.ActorContext;
import com.omnisynth.common.ApiResult;
import com.omnisynth.common.Ids;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 可观测中心接口（T-M10-03 / T-M10-04 / T-M10-05）。
 *
 * <p>路径统一挂在 {@code /api/v1/observe} 下，与前端「运营 · 全链路追踪」页面一一对应。</p>
 */
@RestController
@RequestMapping("/api/v1/observe")
public class ObserveController {

    /** 支持订阅的告警主题；新增主题时在这里登记说明文案 */
    private static final String TOPIC_QUOTA = "quota";

    private final ObserveService observeService;
    private final ObserveSubscriptionRepository subscriptionRepository;

    public ObserveController(ObserveService observeService,
                             ObserveSubscriptionRepository subscriptionRepository) {
        this.observeService = observeService;
        this.subscriptionRepository = subscriptionRepository;
    }

    /**
     * 执行列表（时间轴入口）。
     *
     * @param kind   维度：task / workflow
     * @param status 状态过滤
     */
    @GetMapping("/runs")
    public ApiResult<List<ObserveDtos.TraceRun>> runs(@RequestParam(required = false) String kind,
                                                      @RequestParam(required = false) String status) {
        return ApiResult.ok(observeService.runs(kind, status));
    }

    /** 单个执行的步骤明细（展开到单步输入输出） */
    @GetMapping("/runs/{id}")
    public ApiResult<ObserveDtos.TraceRun> detail(@PathVariable String id) {
        return ApiResult.ok(observeService.detail(id));
    }

    /**
     * 成本归因看板。
     *
     * @param period    账期，格式 yyyy-MM
     * @param dimension 维度：tenant / user / agent / task
     */
    @GetMapping("/cost")
    public ApiResult<ObserveDtos.CostSummary> cost(@RequestParam(required = false) String period,
                                                    @RequestParam(required = false) String dimension) {
        return ApiResult.ok(observeService.cost(period, dimension));
    }

    /** 我的告警订阅状态 */
    @GetMapping("/subscriptions")
    public ApiResult<List<ObserveDtos.SubscriptionView>> subscriptions() {
        String actor = ActorContext.get();
        boolean subscribed = subscriptionRepository.findByUserIdAndTopic(actor, TOPIC_QUOTA).isPresent();
        return ApiResult.ok(List.of(new ObserveDtos.SubscriptionView(TOPIC_QUOTA, subscribed,
                "租户调用配额使用率达到阈值时通知我")));
    }

    /**
     * 订阅 / 退订告警。
     *
     * <p>幂等：重复订阅不报错，退订不存在的订阅也不报错。</p>
     */
    @PostMapping("/subscriptions/{topic}")
    public ApiResult<ObserveDtos.SubscriptionView> toggleSubscription(
            @PathVariable String topic, @RequestParam boolean subscribed) {
        String actor = ActorContext.get();
        var existing = subscriptionRepository.findByUserIdAndTopic(actor, topic);
        if (subscribed && existing.isEmpty()) {
            ObserveSubscriptionEntity entity = new ObserveSubscriptionEntity();
            entity.setId(Ids.next("osub"));
            entity.setUserId(actor);
            entity.setTopic(topic);
            entity.setCreatedAt(LocalDateTime.now());
            subscriptionRepository.save(entity);
        } else if (!subscribed) {
            existing.ifPresent(subscriptionRepository::delete);
        }
        return ApiResult.ok(new ObserveDtos.SubscriptionView(topic, subscribed,
                "租户调用配额使用率达到阈值时通知我"));
    }
}

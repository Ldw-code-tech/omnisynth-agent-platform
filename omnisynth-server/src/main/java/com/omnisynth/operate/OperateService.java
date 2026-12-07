package com.omnisynth.operate;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.engine.ExecutionEntity;
import com.omnisynth.engine.ExecutionRepository;
import com.omnisynth.mcp.McpServiceEntity;
import com.omnisynth.mcp.McpServiceRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 运营中心服务：公告发布与 SLA 指标。
 *
 * <p>SLA 数据全部来自真实执行记录与 MCP 调用统计，不做任何模拟。</p>
 */
@Service
public class OperateService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final AnnouncementRepository announcementRepository;
    private final ExecutionRepository executionRepository;
    private final McpServiceRepository mcpServiceRepository;
    private final AuditService auditService;

    public OperateService(AnnouncementRepository announcementRepository,
                          ExecutionRepository executionRepository,
                          McpServiceRepository mcpServiceRepository,
                          AuditService auditService) {
        this.announcementRepository = announcementRepository;
        this.executionRepository = executionRepository;
        this.mcpServiceRepository = mcpServiceRepository;
        this.auditService = auditService;
    }

    /* ============================================================
     * 公告
     * ============================================================ */

    @Transactional(readOnly = true)
    public List<OperateDtos.AnnouncementView> listAnnouncements() {
        return announcementRepository.findAllByOrderByPublishedAtDesc().stream()
                .map(a -> new OperateDtos.AnnouncementView(a.getId(), a.getTitle(), a.getType(),
                        a.getPublishedAt() == null ? "" : a.getPublishedAt().format(TIME_FMT),
                        a.getPublisher(), a.getContent()))
                .toList();
    }

    @Transactional
    public OperateDtos.AnnouncementView createAnnouncement(OperateDtos.AnnouncementRequest request) {
        AnnouncementEntity entity = new AnnouncementEntity();
        entity.setId(Ids.next("notice"));
        entity.setTitle(request.title().trim());
        entity.setType(request.type() == null || request.type().isBlank() ? "平台公告" : request.type().trim());
        entity.setContent(request.content());
        entity.setPublisher(ActorContext.get());
        entity.setPublishedAt(LocalDateTime.now());
        announcementRepository.save(entity);
        auditService.success("发布公告", entity.getTitle(), "公告", entity.getType());
        return new OperateDtos.AnnouncementView(entity.getId(), entity.getTitle(), entity.getType(),
                entity.getPublishedAt().format(TIME_FMT), entity.getPublisher(), entity.getContent());
    }

    @Transactional
    public void deleteAnnouncement(String id) {
        AnnouncementEntity entity = announcementRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("公告不存在：" + id));
        announcementRepository.delete(entity);
        auditService.success("删除公告", entity.getTitle(), "公告", id);
    }

    /* ============================================================
     * SLA 指标
     * ============================================================ */

    @Transactional(readOnly = true)
    public OperateDtos.SlaView sla() {
        List<ExecutionEntity> executions = executionRepository.findAll();
        long success = executions.stream().filter(e -> "SUCCESS".equals(e.getStatus())).count();
        long failed = executions.stream().filter(e -> "FAILED".equals(e.getStatus())).count();
        long running = executions.stream().filter(e -> "RUNNING".equals(e.getStatus())).count();
        long waiting = executions.stream().filter(e -> "WAITING_HITL".equals(e.getStatus())).count();
        long finished = success + failed;
        double successRate = finished == 0 ? 0 : round(success * 100.0 / finished);

        List<Long> durations = executions.stream()
                .filter(e -> e.getDurationMs() > 0)
                .map(ExecutionEntity::getDurationMs)
                .sorted()
                .toList();
        long avg = durations.isEmpty() ? 0 : Math.round(durations.stream().mapToLong(Long::longValue).average().orElse(0));
        long p95 = durations.isEmpty() ? 0 : durations.get(Math.min(durations.size() - 1,
                (int) Math.floor(durations.size() * 0.95)));

        List<McpServiceEntity> services = mcpServiceRepository.findAll();
        long mcpCalls = services.stream().mapToLong(McpServiceEntity::getCalls).sum();
        double mcpSuccess = services.isEmpty() ? 0
                : round(services.stream().mapToDouble(McpServiceEntity::getSuccessRate).average().orElse(0));

        return new OperateDtos.SlaView(executions.size(), success, failed, running, waiting,
                successRate, avg, p95, mcpCalls, mcpSuccess, topWorkflows(executions));
    }

    /** 按执行次数聚合工作流排行，最多返回 5 条 */
    private List<OperateDtos.WorkflowRank> topWorkflows(List<ExecutionEntity> executions) {
        // 计数数组：[0]=总次数，[1]=成功次数
        Map<String, long[]> counters = new LinkedHashMap<>();
        Map<String, String> names = new LinkedHashMap<>();
        for (ExecutionEntity execution : executions) {
            String id = execution.getWorkflowId();
            long[] counter = counters.computeIfAbsent(id, key -> new long[2]);
            counter[0]++;
            if ("SUCCESS".equals(execution.getStatus())) {
                counter[1]++;
            }
            names.putIfAbsent(id, execution.getWorkflowName());
        }
        List<OperateDtos.WorkflowRank> ranks = new ArrayList<>();
        counters.forEach((id, counter) -> {
            double rate = counter[0] == 0 ? 0 : round(counter[1] * 100.0 / counter[0]);
            ranks.add(new OperateDtos.WorkflowRank(id, names.getOrDefault(id, id), counter[0], rate));
        });
        ranks.sort(Comparator.comparingLong(OperateDtos.WorkflowRank::runs).reversed());
        return ranks.stream().limit(5).toList();
    }

    private double round(double value) {
        return Math.round(value * 10) / 10.0;
    }
}

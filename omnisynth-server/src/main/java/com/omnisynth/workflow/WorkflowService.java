package com.omnisynth.workflow;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.approval.ApprovalService;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.workflow.dto.WorkflowCardDto;
import com.omnisynth.workflow.dto.WorkflowDetailDto;
import com.omnisynth.workflow.dto.WorkflowRequests;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 工作流管理服务。
 *
 * <p>负责工作流的创建、保存、校验、发布与查询。运行相关逻辑在
 * {@code com.omnisynth.engine} 中，二者通过 DSL 契约解耦。</p>
 */
@Service
public class WorkflowService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final WorkflowRepository workflowRepository;
    private final WorkflowDslService dslService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final ApprovalService approvalService;
    private final com.omnisynth.common.TenantScope tenantScope;
    private final com.omnisynth.dispatch.WorkflowScheduleSyncService scheduleTaskService;
    private final com.omnisynth.square.SubscriptionService subscriptionService;

    public WorkflowService(WorkflowRepository workflowRepository, WorkflowDslService dslService,
                           AuditService auditService, ObjectMapper objectMapper,
                           ApprovalService approvalService,
                           com.omnisynth.common.TenantScope tenantScope,
                           com.omnisynth.dispatch.WorkflowScheduleSyncService scheduleTaskService,
                           com.omnisynth.square.SubscriptionService subscriptionService) {
        this.workflowRepository = workflowRepository;
        this.dslService = dslService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.approvalService = approvalService;
        this.tenantScope = tenantScope;
        this.scheduleTaskService = scheduleTaskService;
        this.subscriptionService = subscriptionService;
    }

    /** 按条件检索工作流（广场、列表共用） */
    @Transactional(readOnly = true)
    public List<WorkflowCardDto> list(String status, String domain, String kw) {
        return workflowRepository.search(blankToNull(status), blankToNull(domain), blankToNull(kw))
                .stream()
                .filter(entity -> tenantScope.canAccess(entity.getTenantId()))
                .map(this::toCard).toList();
    }

    /** 查询单个工作流实体，不存在时抛 404 */
    @Transactional(readOnly = true)
    public WorkflowEntity require(String id) {
        return workflowRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("工作流不存在：" + id));
    }

    /** 工作流详情：卡片 + DSL + 版本链 */
    @Transactional(readOnly = true)
    public WorkflowDetailDto detail(String id) {
        WorkflowEntity entity = require(id);
        WorkflowDsl dsl = dslService.read(entity);
        return new WorkflowDetailDto(toCard(entity), dsl.nodes(), dsl.edges(), readVersions(entity));
    }

    /**
     * 新建工作流。
     *
     * <p>初始骨架固定为「触发器 → 输出」，让用户进入编辑器即可看到可运行的最小流程。</p>
     */
    @Transactional
    public WorkflowCardDto create(WorkflowRequests.CreateRequest request) {
        String id = Ids.next("wf");
        String owner = ActorContext.get();
        WorkflowEntity entity = new WorkflowEntity();
        entity.setId(id);
        entity.setName(request.name().trim());
        entity.setDescription(request.description() == null ? "新建流程，待完善节点配置" : request.description());
        entity.setDomain(request.domain() == null || request.domain().isBlank() ? "会议全流程智能保障" : request.domain());
        entity.setOwner(owner);
        entity.setPriority("P1");
        entity.setStatus("草稿");
        entity.setVersion("v0.1");
        entity.setTriggerType("手动");
        entity.setHitl(false);
        entity.setRuns(0);
        entity.setSuccessRate(0);
        entity.setAvgCostMs(0);
        entity.setTenantId("t-1");
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());

        WorkflowDsl skeleton = new WorkflowDsl(entity.getName(), "v0.1", List.of(
                new WorkflowDsl.DslNode("start", "trigger", "手动触发", 80.0, 200.0,
                        Map.of("triggerType", "手动")),
                new WorkflowDsl.DslNode("end", "output", "返回结果", 360.0, 200.0, Map.of())
        ), List.of(new WorkflowDsl.DslEdge("e-start-end", "start", "end", "")));
        dslService.write(entity, skeleton);
        entity.setVersionsJson(versionsOf(List.of(
                new WorkflowDetailDto.VersionItem("v0.1", nowText(), owner, "初始版本"))));
        entity.setVersionsSnapshotJson(snapshotOf(capture(entity, "v0.1", "初始版本", owner, nowText())));

        workflowRepository.save(entity);
        auditService.success("创建工作流", entity.getName(), "工作流", "初始版本 v0.1");
        return toCard(entity);
    }

    /**
     * 保存画布。
     *
     * <p>保存前强制 DSL 校验：校验不通过直接返回 400 与具体原因，
     * 避免把非法流程写入数据库造成运行期故障。</p>
     */
    @Transactional
    public WorkflowDetailDto save(String id, WorkflowRequests.SaveRequest request) {
        if (request.dsl() == null) {
            throw BizException.badRequest("缺少工作流 DSL");
        }
        WorkflowEntity entity = require(id);
        requireStatus(entity, Set.of("草稿", "已下线"), "保存画布");
        WorkflowDsl.ValidationResult validation = dslService.validate(request.dsl());
        if (!validation.valid()) {
            throw BizException.badRequest("DSL 校验失败：" + String.join("；", validation.errors()));
        }

        dslService.write(entity, request.dsl());
        if (request.dsl().name() != null && !request.dsl().name().isBlank()) {
            entity.setName(request.dsl().name().trim());
        }
        entity.setHitl(request.dsl().nodes().stream().anyMatch(n -> "hitl".equals(n.type())));
        entity.setTriggerType(resolveTrigger(request.dsl()));
        entity.setUpdatedAt(LocalDateTime.now());

        if (request.newVersion()) {
            String next = nextVersion(entity.getVersion());
            entity.setVersion(next);
            String note = request.note() == null || request.note().isBlank() ? "编辑器保存" : request.note();
            List<WorkflowDetailDto.VersionItem> versions = new ArrayList<>(readVersions(entity));
            versions.add(0, new WorkflowDetailDto.VersionItem(next, nowText(), ActorContext.get(), note));
            entity.setVersionsJson(versionsOf(versions));
            // 同步保存该版本完整 DSL 快照，支持后续对比与回滚
            Map<String, Snapshot> snapshots = readSnapshots(entity);
            snapshots.put(next, capture(entity, next, note, ActorContext.get(), nowText()));
            entity.setVersionsSnapshotJson(writeSnapshots(snapshots));
            auditService.success("保存工作流版本", entity.getName(), "工作流", next);
        } else {
            auditService.success("保存工作流", entity.getName(), "工作流", entity.getId());
        }

        workflowRepository.save(entity);
        // T-M7-04：触发器选「定时」时真正登记调度任务，不再只是写一个展示字段
        syncScheduleTask(entity, request.dsl());
        return detail(entity.getId());
    }

    /**
     * T-M7-04：工作流定时触发接线。
     *
     * <p>触发器节点配置 {@code triggerType=定时} 且填了 {@code schedule}（Cron）时，
     * 在工作流所属租户下维护一条 DAG 调度任务（os_dispatch_task，mode=DAG），
     * 由调度中心按 Cron 触发并经既有 ExecutionService 执行本工作流；输出节点上的
     * {@code workspace} 配置作为调度产物落点，与手动执行保持同一工作空间。</p>
     *
     * <p>改成手动 / Webhook 时把已有调度任务停机，避免残留后台空转。</p>
     */
    private void syncScheduleTask(WorkflowEntity entity, WorkflowDsl dsl) {
        ScheduleTrigger trigger = readScheduleTrigger(dsl);
        scheduleTaskService.syncWorkflowSchedule(entity, trigger.enabled(), trigger.cron(), trigger.workspaceId());
    }

    /** 从 DSL 里读出定时触发配置（触发节点 schedule + 输出节点 workspace） */
    private ScheduleTrigger readScheduleTrigger(WorkflowDsl dsl) {
        String type = "手动";
        String cron = null;
        String workspace = null;
        for (WorkflowDsl.DslNode node : dsl.nodes()) {
            if (node.config() == null) {
                continue;
            }
            if ("trigger".equals(node.type())) {
                Object value = node.config().get("triggerType");
                if (value != null && !value.toString().isBlank()) {
                    type = value.toString();
                }
                Object schedule = node.config().get("schedule");
                if (schedule != null && !schedule.toString().isBlank()) {
                    cron = schedule.toString().trim();
                }
            }
            if ("output".equals(node.type()) && node.config().get("workspace") != null) {
                workspace = node.config().get("workspace").toString();
            }
        }
        return new ScheduleTrigger("定时".equals(type) && cron != null, cron, workspace);
    }

    /** 定时触发配置快照 */
    private record ScheduleTrigger(boolean enabled, String cron, String workspaceId) {
    }

    /** 提交审核：草稿 / 已下线可提交，并生成统一审批单 */
    @Transactional
    public WorkflowCardDto submitReview(String id) {
        WorkflowEntity entity = require(id);
        requireStatus(entity, Set.of("草稿", "已下线"), "提交审核");
        WorkflowDsl.ValidationResult validation = dslService.validate(dslService.read(entity));
        if (!validation.valid()) {
            throw BizException.badRequest("提交审核前校验未通过：" + String.join("；", validation.errors()));
        }
        entity.setStatus("待审核");
        entity.setUpdatedAt(LocalDateTime.now());
        workflowRepository.save(entity);
        approvalService.createRequest("WORKFLOW", entity.getId(), entity.getName(),
                entity.getVersion(), snapshot(entity));
        auditService.success("提交审核", entity.getName(), "工作流", "版本 " + entity.getVersion() + " 进入待审核");
        return toCard(entity);
    }

    /** 全量发布：审批通过进入灰度后，才允许正式上线 */
    @Transactional
    public WorkflowCardDto publish(String id) {
        WorkflowEntity entity = require(id);
        requireStatus(entity, Set.of("灰度中"), "发布上线");
        WorkflowDsl.ValidationResult validation = dslService.validate(dslService.read(entity));
        if (!validation.valid()) {
            throw BizException.badRequest("发布前校验未通过：" + String.join("；", validation.errors()));
        }
        entity.setStatus("已上线");
        entity.setUpdatedAt(LocalDateTime.now());
        workflowRepository.save(entity);
        auditService.success("发布工作流", entity.getName(), "工作流", "状态变更为 已上线");
        // 订阅推送（T-M12-06）：上线即通知订阅者
        subscriptionService.notifySubscribers("WORKFLOW", id,
                "你订阅的工作流已上线", "「" + entity.getName() + "」已正式上线，可直接使用");
        return toCard(entity);
    }

    /** 下线：灰度中 / 已上线可下线 */
    @Transactional
    public WorkflowCardDto offline(String id) {
        WorkflowEntity entity = require(id);
        requireStatus(entity, Set.of("灰度中", "已上线"), "下线");
        entity.setStatus("已下线");
        entity.setUpdatedAt(LocalDateTime.now());
        workflowRepository.save(entity);
        auditService.success("下线工作流", entity.getName(), "工作流", "状态变更为 已下线");
        return toCard(entity);
    }

    /** 状态守卫：工作流与智能体共用同一套生命周期约束 */
    private void requireStatus(WorkflowEntity entity, Set<String> allowed, String action) {
        if (!allowed.contains(entity.getStatus())) {
            throw BizException.conflict("当前状态为「" + entity.getStatus() + "」，不能" + action);
        }
    }

    /** 审批快照：完整 DSL 与版本信息，供审批人核对 */
    private String snapshot(WorkflowEntity entity) {
        try {
            return objectMapper.writeValueAsString(detail(entity.getId()));
        } catch (Exception e) {
            return "{}";
        }
    }

    /** 校验接口：编辑器保存前预检，不落库 */
    public WorkflowDsl.ValidationResult validate(WorkflowDsl dsl) {
        return dslService.validate(dsl);
    }

    /* ============================================================
     * 版本历史：查看 / 对比 / 回滚
     * ============================================================ */

    @Transactional(readOnly = true)
    public WorkflowDetailDto.VersionSnapshot version(String id, String version) {
        Snapshot snapshot = readSnapshots(require(id)).get(version);
        if (snapshot == null) {
            throw BizException.notFound("版本快照不存在：" + version);
        }
        return new WorkflowDetailDto.VersionSnapshot(snapshot.version(), snapshot.name(),
                snapshot.savedAt(), snapshot.operator(), snapshot.note(), snapshot.nodes(), snapshot.edges());
    }

    /** 版本对比：按节点 id 与连线端点点位比较，输出可读的变更清单 */
    @Transactional(readOnly = true)
    public WorkflowDetailDto.VersionDiff compare(String id, String left, String right) {
        Map<String, Snapshot> snapshots = readSnapshots(require(id));
        Snapshot l = snapshots.get(left);
        Snapshot r = snapshots.get(right);
        if (l == null || r == null) {
            throw BizException.notFound("版本快照不存在：" + (l == null ? left : right));
        }
        Map<String, WorkflowDsl.DslNode> leftNodes = index(l.nodes());
        Map<String, WorkflowDsl.DslNode> rightNodes = index(r.nodes());
        List<String> addedNodes = rightNodes.keySet().stream().filter(k -> !leftNodes.containsKey(k)).toList();
        List<String> removedNodes = leftNodes.keySet().stream().filter(k -> !rightNodes.containsKey(k)).toList();
        List<String> changedNodes = leftNodes.keySet().stream()
                .filter(rightNodes::containsKey)
                .filter(k -> !sameNode(leftNodes.get(k), rightNodes.get(k)))
                .toList();
        Set<String> leftEdges = edgeKeys(l.edges());
        Set<String> rightEdges = edgeKeys(r.edges());
        List<String> addedEdges = rightEdges.stream().filter(k -> !leftEdges.contains(k)).toList();
        List<String> removedEdges = leftEdges.stream().filter(k -> !rightEdges.contains(k)).toList();
        String summary = String.format("节点 +%d / -%d / 变更 %d；连线 +%d / -%d",
                addedNodes.size(), removedNodes.size(), changedNodes.size(),
                addedEdges.size(), removedEdges.size());
        return new WorkflowDetailDto.VersionDiff(left, right, addedNodes, removedNodes, changedNodes,
                addedEdges, removedEdges, summary);
    }

    /** 回滚：把历史快照恢复为最新画布，并生成一个新版本记录，保留完整追溯链 */
    @Transactional
    public WorkflowDetailDto rollback(String id, String version) {
        WorkflowEntity entity = require(id);
        requireStatus(entity, Set.of("草稿", "已下线"), "回滚版本");
        Snapshot snapshot = readSnapshots(entity).get(version);
        if (snapshot == null) {
            throw BizException.notFound("版本快照不存在：" + version);
        }
        WorkflowDsl dsl = new WorkflowDsl(snapshot.name(), entity.getVersion(), snapshot.nodes(), snapshot.edges());
        WorkflowDsl.ValidationResult validation = dslService.validate(dsl);
        if (!validation.valid()) {
            throw BizException.badRequest("历史版本校验未通过：" + String.join("；", validation.errors()));
        }
        dslService.write(entity, dsl);
        if (snapshot.name() != null && !snapshot.name().isBlank()) {
            entity.setName(snapshot.name());
        }
        String next = nextVersion(entity.getVersion());
        entity.setVersion(next);
        entity.setHitl(snapshot.nodes() != null && snapshot.nodes().stream().anyMatch(n -> "hitl".equals(n.type())));
        entity.setTriggerType(resolveTrigger(dsl));
        entity.setUpdatedAt(LocalDateTime.now());
        String note = "回滚自 " + version;
        List<WorkflowDetailDto.VersionItem> versions = new ArrayList<>(readVersions(entity));
        versions.add(0, new WorkflowDetailDto.VersionItem(next, nowText(), ActorContext.get(), note));
        entity.setVersionsJson(versionsOf(versions));
        Map<String, Snapshot> snapshots = readSnapshots(entity);
        snapshots.put(next, capture(entity, next, note, ActorContext.get(), nowText()));
        entity.setVersionsSnapshotJson(writeSnapshots(snapshots));
        workflowRepository.save(entity);
        auditService.success("回滚工作流版本", entity.getName(), "工作流", "回滚自 " + version + " → " + next);
        return detail(entity.getId());
    }

    private Map<String, WorkflowDsl.DslNode> index(List<WorkflowDsl.DslNode> nodes) {
        Map<String, WorkflowDsl.DslNode> map = new LinkedHashMap<>();
        if (nodes != null) {
            nodes.forEach(node -> map.put(node.id(), node));
        }
        return map;
    }

    private boolean sameNode(WorkflowDsl.DslNode left, WorkflowDsl.DslNode right) {
        return Objects.equals(left.type(), right.type())
                && Objects.equals(left.label(), right.label())
                && Objects.equals(writeJson(left.config()), writeJson(right.config()));
    }

    private Set<String> edgeKeys(List<WorkflowDsl.DslEdge> edges) {
        java.util.LinkedHashSet<String> keys = new java.util.LinkedHashSet<>();
        if (edges != null) {
            edges.forEach(edge -> keys.add(edge.source() + "->" + edge.target()));
        }
        return keys;
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return String.valueOf(value);
        }
    }

    /** 版本快照载体 */
    private record Snapshot(String version, String name, String savedAt, String operator, String note,
                            List<WorkflowDsl.DslNode> nodes, List<WorkflowDsl.DslEdge> edges) {
    }

    private Snapshot capture(WorkflowEntity entity, String version, String note, String operator, String savedAt) {
        WorkflowDsl dsl = dslService.read(entity);
        return new Snapshot(version, entity.getName(), savedAt, operator, note, dsl.nodes(), dsl.edges());
    }

    private Map<String, Snapshot> readSnapshots(WorkflowEntity entity) {
        if (entity.getVersionsSnapshotJson() == null || entity.getVersionsSnapshotJson().isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            return objectMapper.readValue(entity.getVersionsSnapshotJson(),
                    new TypeReference<LinkedHashMap<String, Snapshot>>() {
                    });
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    private String writeSnapshots(Map<String, Snapshot> snapshots) {
        try {
            return objectMapper.writeValueAsString(snapshots);
        } catch (Exception e) {
            return "{}";
        }
    }

    private String snapshotOf(Snapshot snapshot) {
        Map<String, Snapshot> map = new HashMap<>();
        map.put(snapshot.version(), snapshot);
        return writeSnapshots(map);
    }

    /** 我的草稿：按当前操作人与草稿状态查询，按更新时间倒序 */
    @Transactional(readOnly = true)
    public List<WorkflowCardDto> myDrafts() {
        return workflowRepository.findByOwnerAndStatusOrderByUpdatedAtDesc(ActorContext.get(), "草稿")
                .stream().map(this::toCard).toList();
    }

    /** 删除草稿：只允许本人删除自己的草稿，避免越权 */
    @Transactional
    public void deleteDraft(String workflowId) {
        WorkflowEntity entity = require(workflowId);
        if (!ActorContext.get().equals(entity.getOwner())) {
            throw new BizException(403, "只能删除自己创建的草稿");
        }
        if (!"草稿".equals(entity.getStatus())) {
            throw BizException.conflict("仅草稿状态可删除，请先下线");
        }
        workflowRepository.delete(entity);
    }

    /** 实体 → 卡片视图 */
    public WorkflowCardDto toCard(WorkflowEntity entity) {
        int nodeCount = 0;
        int edgeCount = 0;
        try {
            WorkflowDsl dsl = dslService.read(entity);
            nodeCount = dsl.nodes() == null ? 0 : dsl.nodes().size();
            edgeCount = dsl.edges() == null ? 0 : dsl.edges().size();
        } catch (RuntimeException ignored) {
            // 脏数据不影响列表展示，计数保持 0
        }
        return new WorkflowCardDto(
                entity.getId(),
                entity.getName(),
                entity.getDescription(),
                entity.getDomain(),
                entity.getOwner(),
                entity.getPriority(),
                entity.getStatus(),
                entity.getVersion(),
                nodeCount,
                edgeCount,
                entity.isHitl(),
                entity.getRuns(),
                entity.getSuccessRate(),
                entity.getAvgCostMs(),
                entity.getTriggerType(),
                entity.getUpdatedAt() == null ? "" : entity.getUpdatedAt().format(TIME_FMT),
                false);
    }

    /** 读取版本链；JSON 异常时返回空列表，保证详情页仍可打开 */
    public List<WorkflowDetailDto.VersionItem> readVersions(WorkflowEntity entity) {
        if (entity.getVersionsJson() == null || entity.getVersionsJson().isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(entity.getVersionsJson(),
                    new TypeReference<List<WorkflowDetailDto.VersionItem>>() {
                    });
        } catch (Exception e) {
            return List.of();
        }
    }

    private String versionsOf(List<WorkflowDetailDto.VersionItem> versions) {
        try {
            return objectMapper.writeValueAsString(versions);
        } catch (Exception e) {
            return "[]";
        }
    }

    /** 次版本号自增：v2.1 → v2.2 */
    private String nextVersion(String version) {
        if (version == null || !version.startsWith("v")) {
            return "v0.2";
        }
        String[] parts = version.substring(1).split("\\.");
        try {
            int major = Integer.parseInt(parts[0]);
            int minor = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
            return "v" + major + "." + (minor + 1);
        } catch (NumberFormatException e) {
            return "v0.2";
        }
    }

    /** 从触发器节点读取触发方式，用于列表与广场展示 */
    private String resolveTrigger(WorkflowDsl dsl) {
        for (WorkflowDsl.DslNode node : dsl.nodes()) {
            if ("trigger".equals(node.type()) && node.config() != null) {
                Object value = node.config().get("triggerType");
                if (value != null && !value.toString().isBlank()) {
                    return value.toString();
                }
            }
        }
        return "手动";
    }

    private String nowText() {
        return LocalDateTime.now().format(TIME_FMT);
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}

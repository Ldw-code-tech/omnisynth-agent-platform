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
import java.util.List;
import java.util.Map;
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

    public WorkflowService(WorkflowRepository workflowRepository, WorkflowDslService dslService,
                           AuditService auditService, ObjectMapper objectMapper,
                           ApprovalService approvalService) {
        this.workflowRepository = workflowRepository;
        this.dslService = dslService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.approvalService = approvalService;
    }

    /** 按条件检索工作流（广场、列表共用） */
    @Transactional(readOnly = true)
    public List<WorkflowCardDto> list(String status, String domain, String kw) {
        return workflowRepository.search(blankToNull(status), blankToNull(domain), blankToNull(kw))
                .stream().map(this::toCard).toList();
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
            List<WorkflowDetailDto.VersionItem> versions = new ArrayList<>(readVersions(entity));
            versions.add(0, new WorkflowDetailDto.VersionItem(next, nowText(), ActorContext.get(),
                    request.note() == null || request.note().isBlank() ? "编辑器保存" : request.note()));
            entity.setVersionsJson(versionsOf(versions));
            auditService.success("保存工作流版本", entity.getName(), "工作流", next);
        } else {
            auditService.success("保存工作流", entity.getName(), "工作流", entity.getId());
        }

        workflowRepository.save(entity);
        return detail(entity.getId());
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

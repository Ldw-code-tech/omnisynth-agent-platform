package com.omnisynth.square;

import com.omnisynth.agent.AgentDtos;
import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.agent.AgentService;
import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.workflow.WorkflowDsl;
import com.omnisynth.workflow.WorkflowDslService;
import com.omnisynth.workflow.WorkflowEntity;
import com.omnisynth.workflow.WorkflowRepository;
import com.omnisynth.workflow.dto.WorkflowCardDto;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 一键复制为草稿（T-M12-05）。
 *
 * <p>把广场里他人的智能体 / 工作流复制成自己的草稿，便于在其基础上二次开发。
 * 复制结果一律是「草稿」状态，且描述里保留原作署名，符合「保留原作署名」的验收口径。</p>
 *
 * <p>技能（组件）不作为复制对象：技能的执行体是 SKILL.md 与原子能力，
 * 直接复制会绕过上架审批与安全扫描，因此明确拒绝。</p>
 */
@Service
public class SquareCloneService {

    private static final String CREDIT_PREFIX = "（复制自 ";

    private final AgentService agentService;
    private final AgentRepository agentRepository;
    private final WorkflowDslService dslService;
    private final WorkflowRepository workflowRepository;
    private final SquareSubjectResolver subjectResolver;
    private final AuditService auditService;

    public SquareCloneService(AgentService agentService, AgentRepository agentRepository,
                              WorkflowDslService dslService, WorkflowRepository workflowRepository,
                              SquareSubjectResolver subjectResolver, AuditService auditService) {
        this.agentService = agentService;
        this.agentRepository = agentRepository;
        this.dslService = dslService;
        this.workflowRepository = workflowRepository;
        this.subjectResolver = subjectResolver;
        this.auditService = auditService;
    }

    /** 复制资产为当前用户的草稿 */
    @Transactional
    public SquareDtos.CloneResult cloneToDraft(String subjectType, String subjectId) {
        String type = subjectResolver.normalizeType(subjectType);
        return switch (type) {
            case SquareDtos.SUBJECT_AGENT -> cloneAgent(subjectId);
            case SquareDtos.SUBJECT_WORKFLOW -> cloneWorkflow(subjectId);
            default -> throw BizException.badRequest("该类型资产不支持复制为草稿，请从技能广场直接添加使用");
        };
    }

    /** 复制智能体：技能与知识库引用一并沿用，责任人改为当前用户 */
    private SquareDtos.CloneResult cloneAgent(String id) {
        AgentDtos.AgentView source = agentService.detail(id);
        String credit = creditOf(source.owner(), source.name());
        AgentDtos.AgentRequest request = new AgentDtos.AgentRequest(
                uniqueName(source.name()), source.domain(), source.group(), source.form(),
                source.agentType(), ActorContext.get(), source.priority(),
                appendCredit(source.description(), credit),
                source.hitl(), source.workflowId(), source.inputs(), source.capabilities(),
                source.visibleTo(), source.usageScopes(), source.manageScopes(), source.prompt(),
                source.modelId(), source.tools(), source.knowledgeIds(), null,
                source.accessMode(), source.externalUrl(), source.apiBaseUrl(),
                source.apiProtocol(), source.apiModel(), source.apiHeaders(), null, null,
                source.temperature(), source.topP(), source.maxTokens(), source.frequencyPenalty());
        AgentEntity created = createAgent(request);
        auditService.success("复制智能体为草稿", created.getName(), "智能体", id);
        return new SquareDtos.CloneResult(SquareDtos.SUBJECT_AGENT, created.getId(), created.getName(), credit);
    }

    /** 复制工作流：DSL 原样写入新建草稿，触发器强制回到手动，避免定时任务被意外复制 */
    private SquareDtos.CloneResult cloneWorkflow(String id) {
        WorkflowEntity source = workflowRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("工作流不存在：" + id));
        String credit = creditOf(source.getOwner(), source.getName());
        WorkflowEntity target = new WorkflowEntity();
        target.setId(Ids.next("wf"));
        target.setName(uniqueWorkflowName(source.getName()));
        target.setDescription(appendCredit(source.getDescription(), credit));
        target.setDomain(source.getDomain());
        target.setOwner(ActorContext.get());
        target.setPriority(source.getPriority());
        target.setStatus("草稿");
        target.setVersion("v0.1");
        target.setTriggerType("手动");
        target.setHitl(source.isHitl());
        target.setRuns(0);
        target.setSuccessRate(0);
        target.setAvgCostMs(0);
        target.setTenantId("t-1");
        target.setCreatedAt(LocalDateTime.now());
        target.setUpdatedAt(LocalDateTime.now());
        // 复制节点与连线，并把触发器节点改回手动——复制品不能被残留的 Cron 自动调度
        WorkflowDsl sourceDsl = dslService.read(source);
        List<WorkflowDsl.DslNode> nodes = (sourceDsl.nodes() == null
                ? List.<WorkflowDsl.DslNode>of() : sourceDsl.nodes())
                .stream()
                .map(node -> "trigger".equals(node.type())
                        ? new WorkflowDsl.DslNode(node.id(), node.type(), node.label(), node.x(), node.y(),
                        Map.of("triggerType", "手动"))
                        : node)
                .toList();
        dslService.write(target, new WorkflowDsl(target.getName(), "v0.1", nodes, sourceDsl.edges()));
        workflowRepository.save(target);
        auditService.success("复制工作流为草稿", target.getName(), "工作流", id);
        return new SquareDtos.CloneResult(SquareDtos.SUBJECT_WORKFLOW, target.getId(), target.getName(), credit);
    }

    /** 走 AgentService 的创建链路，保证版本链、审计与校验口径一致 */
    private AgentEntity createAgent(AgentDtos.AgentRequest request) {
        AgentDtos.AgentView view = agentService.create(request);
        return agentRepository.findById(view.id())
                .orElseThrow(() -> BizException.notFound("复制后的智能体丢失：" + view.id()));
    }

    /** 名称追加「副本」并保证不重名 */
    private String uniqueName(String base) {
        Set<String> existing = new HashSet<>();
        agentService.list(null, null, null, null).forEach(a -> existing.add(a.name()));
        String name = base + " 副本";
        int index = 2;
        while (existing.contains(name)) {
            name = base + " 副本" + index++;
        }
        return name;
    }

    private String uniqueWorkflowName(String base) {
        String name = base + " 副本";
        int index = 2;
        while (workflowNameExists(name)) {
            name = base + " 副本" + index++;
        }
        return name;
    }

    private boolean workflowNameExists(String name) {
        return workflowRepository.findAll().stream().anyMatch(w -> name.equals(w.getName()));
    }

    private String creditOf(String owner, String name) {
        return CREDIT_PREFIX + (owner == null ? "匿名" : owner) + " · " + name + "）";
    }

    private String appendCredit(String description, String credit) {
        String base = description == null ? "" : description.trim();
        return base.isEmpty() ? credit : base + credit;
    }
}

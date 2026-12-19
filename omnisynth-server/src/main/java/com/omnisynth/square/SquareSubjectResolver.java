package com.omnisynth.square;

import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.catalog.ComponentEntity;
import com.omnisynth.catalog.ComponentRepository;
import com.omnisynth.common.BizException;
import com.omnisynth.knowledge.KnowledgeBaseEntity;
import com.omnisynth.knowledge.KnowledgeBaseRepository;
import com.omnisynth.workflow.WorkflowEntity;
import com.omnisynth.workflow.WorkflowRepository;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * 广场资产定位器（M12）。
 *
 * <p>评分、评论、复制、试用、场景包都只认 {@code subjectType + subjectId}，
 * 由本类统一判断资产是否真实存在以及当前操作人能否使用，避免各处口径不一。</p>
 *
 * <p>不新建任何并行资产表：AGENT / WORKFLOW / SKILL 直接读既有实体，
 * KB 仅用于场景包清单展示与安装时的说明。</p>
 */
@Component
public class SquareSubjectResolver {

    /** 场景包与复制支持的资产类型（含知识库模板） */
    private static final Set<String> KNOWN_TYPES = Set.of(SquareDtos.SUBJECT_AGENT,
            SquareDtos.SUBJECT_WORKFLOW, SquareDtos.SUBJECT_SKILL, "KB");

    private final AgentRepository agentRepository;
    private final WorkflowRepository workflowRepository;
    private final ComponentRepository componentRepository;
    private final KnowledgeBaseRepository knowledgeBaseRepository;

    public SquareSubjectResolver(AgentRepository agentRepository, WorkflowRepository workflowRepository,
                                 ComponentRepository componentRepository,
                                 KnowledgeBaseRepository knowledgeBaseRepository) {
        this.agentRepository = agentRepository;
        this.workflowRepository = workflowRepository;
        this.componentRepository = componentRepository;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
    }

    /** 资产摘要：名称、业务域、责任人；用于场景包清单与详情回显 */
    public record SubjectInfo(String type, String id, String name, String domain, String owner) {
    }

    /** 校验类型是否受支持，非法时返回 400 而不是静默忽略 */
    public String normalizeType(String type) {
        String value = type == null ? "" : type.trim().toUpperCase(java.util.Locale.ROOT);
        if (!KNOWN_TYPES.contains(value)) {
            throw BizException.badRequest("不支持的资产类型：" + type);
        }
        return value;
    }

    /** 资产必须存在，否则 404 */
    public SubjectInfo require(String type, String id) {
        String value = normalizeType(type);
        return switch (value) {
            case SquareDtos.SUBJECT_AGENT -> agentRepository.findById(id)
                    .map(this::ofAgent)
                    .orElseThrow(() -> BizException.notFound("智能体不存在：" + id));
            case SquareDtos.SUBJECT_WORKFLOW -> workflowRepository.findById(id)
                    .map(this::ofWorkflow)
                    .orElseThrow(() -> BizException.notFound("工作流不存在：" + id));
            case SquareDtos.SUBJECT_SKILL -> componentRepository.findById(id)
                    .map(this::ofComponent)
                    .orElseThrow(() -> BizException.notFound("技能不存在：" + id));
            default -> knowledgeBaseRepository.findById(id)
                    .map(this::ofKnowledge)
                    .orElseThrow(() -> BizException.notFound("知识库不存在：" + id));
        };
    }

    /** 宽松查找：不存在时返回 null，供榜单等批量场景使用 */
    public SubjectInfo find(String type, String id) {
        try {
            return require(type, id);
        } catch (BizException e) {
            return null;
        }
    }

    /** 资产责任人，用于「开发者能否回复」与「是否本人资产」判断 */
    public String ownerOf(String type, String id) {
        SubjectInfo info = find(type, id);
        return info == null ? null : info.owner();
    }

    private SubjectInfo ofAgent(AgentEntity entity) {
        return new SubjectInfo(SquareDtos.SUBJECT_AGENT, entity.getId(), entity.getName(),
                entity.getDomain(), entity.getOwner());
    }

    private SubjectInfo ofWorkflow(WorkflowEntity entity) {
        return new SubjectInfo(SquareDtos.SUBJECT_WORKFLOW, entity.getId(), entity.getName(),
                entity.getDomain(), entity.getOwner());
    }

    private SubjectInfo ofComponent(ComponentEntity entity) {
        return new SubjectInfo(SquareDtos.SUBJECT_SKILL, entity.getId(), entity.getName(),
                entity.getCategory(), null);
    }

    private SubjectInfo ofKnowledge(KnowledgeBaseEntity entity) {
        return new SubjectInfo("KB", entity.getId(), entity.getName(), entity.getDepartment(),
                entity.getOwner());
    }
}

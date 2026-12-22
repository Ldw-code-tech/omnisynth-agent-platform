package com.omnisynth.dispatch;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.audit.AuditService;
import com.omnisynth.auth.UserEntity;
import com.omnisynth.auth.UserRepository;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.common.TenantScope;
import com.omnisynth.notification.NotificationService;
import com.omnisynth.model.ModelDtos;
import com.omnisynth.model.ModelRouterService;
import com.omnisynth.workflow.WorkflowDsl;
import com.omnisynth.workflow.WorkflowDslService;
import com.omnisynth.workflow.WorkflowEntity;
import com.omnisynth.workflow.WorkflowRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 智能体调度中心领域服务。
 *
 * <p>负责项目、成员、智能体池、任务与事件流的编排；真实执行交由
 * {@link DispatchExecutionService}。所有读写入口均带 tenantId，
 * 状态流转强制写事件，保证沟通记录完整可追溯。</p>
 */
@Service
public class DispatchService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter TASK_DATE_FMT = DateTimeFormatter.ofPattern("yyMMdd");
    private static final String[] AVATAR_SHAPES = {"penguin", "bear", "seal", "fox", "owl", "rabbit"};
    private static final String[] AVATAR_PALETTES = {"sky", "mint", "coral", "lilac", "sand"};

    private final DispatchProjectRepository projectRepository;
    private final DispatchProjectMemberRepository memberRepository;
    private final DispatchProjectAgentRepository projectAgentRepository;
    private final DispatchTaskRepository taskRepository;
    private final DispatchTaskEventRepository eventRepository;
    private final DispatchNodeBindingRepository bindingRepository;
    private final DispatchRunRepository runRepository;
    private final DispatchDelegationRepository delegationRepository;
    private final DispatchEventPublisher eventPublisher;
    private final DispatchPermissionService permission;
    private final AgentRepository agentRepository;
    private final UserRepository userRepository;
    private final WorkflowRepository workflowRepository;
    private final WorkflowDslService dslService;
    private final TenantScope tenantScope;
    private final AuditService auditService;
    private final NotificationService notificationService;
    private final ModelRouterService modelRouterService;
    private final ObjectMapper objectMapper;
    private final TriggerFactory triggerFactory;
    /** 调度注册服务与本类互相引用（执行时复用本类的执行链路），用延迟代理打破构造循环 */
    private final ObjectProvider<DispatchScheduleService> scheduleServiceProvider;

    public DispatchService(DispatchProjectRepository projectRepository,
                           DispatchProjectMemberRepository memberRepository,
                           DispatchProjectAgentRepository projectAgentRepository,
                           DispatchTaskRepository taskRepository,
                           DispatchTaskEventRepository eventRepository,
                           DispatchNodeBindingRepository bindingRepository,
                           DispatchRunRepository runRepository,
                           DispatchDelegationRepository delegationRepository,
                           DispatchEventPublisher eventPublisher,
                           DispatchPermissionService permission,
                           AgentRepository agentRepository,
                           UserRepository userRepository,
                           WorkflowRepository workflowRepository,
                           WorkflowDslService dslService,
                           TenantScope tenantScope,
                           AuditService auditService,
                           NotificationService notificationService,
                           ModelRouterService modelRouterService,
                           ObjectMapper objectMapper,
                           TriggerFactory triggerFactory,
                           ObjectProvider<DispatchScheduleService> scheduleServiceProvider) {
        this.projectRepository = projectRepository;
        this.memberRepository = memberRepository;
        this.projectAgentRepository = projectAgentRepository;
        this.taskRepository = taskRepository;
        this.eventRepository = eventRepository;
        this.bindingRepository = bindingRepository;
        this.runRepository = runRepository;
        this.delegationRepository = delegationRepository;
        this.eventPublisher = eventPublisher;
        this.permission = permission;
        this.agentRepository = agentRepository;
        this.userRepository = userRepository;
        this.workflowRepository = workflowRepository;
        this.dslService = dslService;
        this.tenantScope = tenantScope;
        this.auditService = auditService;
        this.notificationService = notificationService;
        this.modelRouterService = modelRouterService;
        this.objectMapper = objectMapper;
        this.triggerFactory = triggerFactory;
        this.scheduleServiceProvider = scheduleServiceProvider;
    }

    /* ============================================================
     * 智能体广场：可调度智能体
     * ============================================================ */

    /** 只暴露平台上架（已上线）的智能体，并为其派生统一系列 IP 形象 */
    @Transactional(readOnly = true)
    public List<DispatchDtos.AgentOption> listDispatchableAgents() {
        String actor = ActorContext.get();
        String tenant = permission.currentTenantId();
        return agentRepository.findByStatusOrderByUpdatedAtDesc("已上线").stream()
                .filter(agent -> isSameTenant(agent.getTenantId(), tenant))
                .filter(agent -> isVisibleTo(agent, actor))
                .map(this::toAgentOption)
                .toList();
    }

    /** 智能体可见范围为空表示全员可见 */
    private boolean isVisibleTo(AgentEntity agent, String actor) {
        List<String> visible = readList(agent.getVisibleToJson());
        return visible.isEmpty() || visible.contains(actor) || visible.contains("全部") || visible.contains("全员");
    }

    private DispatchDtos.AgentOption toAgentOption(AgentEntity agent) {
        Avatar avatar = avatarOf(agent.getId());
        return new DispatchDtos.AgentOption(
                agent.getId(), agent.getName(), agent.getDomain(), agent.getGroup(), agent.getForm(),
                agent.getDescription(), readList(agent.getCapabilitiesJson()), agent.getWorkflowId(),
                avatar.series(), avatar.shape(), avatar.palette(), avatar.seed(), avatar.hash());
    }

    /** 按智能体 ID 稳定派生 IP 形象，保证同一智能体在任何页面形象一致 */
    private Avatar avatarOf(String agentId) {
        int code = agentId == null ? 0 : agentId.hashCode();
        int shapeIndex = Math.floorMod(code, AVATAR_SHAPES.length);
        int paletteIndex = Math.floorMod(code / 7, AVATAR_PALETTES.length);
        return new Avatar("polar", AVATAR_SHAPES[shapeIndex], AVATAR_PALETTES[paletteIndex],
                Math.floorMod(code, 1000), "av-" + Integer.toHexString(code));
    }

    private record Avatar(String series, String shape, String palette, int seed, String hash) {
    }

    /* ============================================================
     * 项目管理
     * ============================================================ */

    @Transactional
    public DispatchDtos.ProjectView createProject(DispatchDtos.SaveProjectRequest request) {
        String tenant = permission.currentTenantId();
        String actor = ActorContext.get();
        DispatchProjectEntity project = new DispatchProjectEntity();
        project.setId(Ids.next("dsp"));
        project.setTenantId(tenant);
        project.setName(request.name().trim());
        project.setDescription(request.description());
        project.setOwnerId(actor);
        project.setGoalJson(request.goalJson() == null ? "{}" : request.goalJson());
        project.setStatus("active");
        LocalDateTime now = LocalDateTime.now();
        project.setCreatedAt(now);
        project.setUpdatedAt(now);
        projectRepository.save(project);

        DispatchProjectMemberEntity ownerMember = new DispatchProjectMemberEntity();
        ownerMember.setId(Ids.next("dsm"));
        ownerMember.setTenantId(tenant);
        ownerMember.setProjectId(project.getId());
        ownerMember.setUserId(actor);
        ownerMember.setRole("owner");
        ownerMember.setCreatedAt(now);
        memberRepository.save(ownerMember);

        auditService.success("创建调度项目", project.getName(), "调度项目", project.getId());
        return toProjectView(project);
    }

    @Transactional(readOnly = true)
    public List<DispatchDtos.ProjectView> listProjects() {
        String tenant = permission.currentTenantId();
        String actor = ActorContext.get();
        boolean admin = isAdmin();
        // 管理员看租户全部项目；普通用户看自己发起或参与的项目
        List<DispatchProjectEntity> projects = admin
                ? projectRepository.findAllByTenantIdOrderByUpdatedAtDesc(tenant)
                : projectRepository.findByOwnerIdAndTenantIdOrderByUpdatedAtDesc(actor, tenant);
        if (!admin) {
            Set<String> joined = new HashSet<>();
            for (DispatchProjectMemberEntity member : memberRepository.findByUserIdAndTenantId(actor, tenant)) {
                joined.add(member.getProjectId());
            }
            List<DispatchProjectEntity> result = new ArrayList<>(projects);
            for (DispatchProjectEntity candidate : projectRepository.findAllByTenantIdOrderByUpdatedAtDesc(tenant)) {
                if (joined.contains(candidate.getId()) && result.stream().noneMatch(p -> p.getId().equals(candidate.getId()))) {
                    result.add(candidate);
                }
            }
            projects = result;
        }
        return projects.stream().map(this::toProjectView).toList();
    }

    @Transactional(readOnly = true)
    public DispatchDtos.ProjectView getProject(String projectId) {
        return toProjectView(permission.requireProject(projectId));
    }

    @Transactional
    public DispatchDtos.ProjectView updateProject(String projectId, DispatchDtos.SaveProjectRequest request) {
        DispatchProjectEntity project = permission.requireProject(projectId);
        permission.requireManage(project);
        project.setName(request.name().trim());
        project.setDescription(request.description());
        if (request.goalJson() != null) {
            project.setGoalJson(request.goalJson());
            project.setGoalVersion(project.getGoalVersion() + 1);
        }
        project.setUpdatedAt(LocalDateTime.now());
        projectRepository.save(project);
        auditService.success("更新调度项目", project.getName(), "调度项目", project.getId());
        return toProjectView(project);
    }

    /**
     * 删除调度项目：仅创建人（或租户管理员）可删除。
     *
     * <p>项目内任务、事件、智能体池、成员关系、节点绑定与多智能体运行台账一并清理，
     * 避免残留数据在「最近沟通」等聚合视图里继续出现。仍在运行中的多智能体运行
     * 会被拒绝删除，必须先取消，防止后台线程继续写已删除的台账。</p>
     */
    @Transactional
    public void deleteProject(String projectId) {
        DispatchProjectEntity project = permission.requireProject(projectId);
        String actor = ActorContext.get();
        if (!isProjectOwner(project, actor)) {
            throw new BizException(403, "仅项目创建人可删除该项目");
        }
        String tenant = project.getTenantId();
        for (DispatchRunEntity run : runRepository.findByProjectIdAndTenantId(projectId, tenant)) {
            if ("RUNNING".equals(run.getStatus()) || "SETTLING".equals(run.getStatus())) {
                throw new BizException(409, "项目下仍有运行中的多智能体运行，请先取消后再删除");
            }
        }
        for (DispatchRunEntity run : runRepository.findByProjectIdAndTenantId(projectId, tenant)) {
            delegationRepository.deleteAll(
                    delegationRepository.findByRunIdAndTenantId(run.getId(), tenant));
        }
        runRepository.deleteAll(runRepository.findByProjectIdAndTenantId(projectId, tenant));
        eventRepository.deleteAll(
                eventRepository.findByProjectIdAndTenantIdOrderByCreatedAtDesc(projectId, tenant));
        taskRepository.deleteAll(
                taskRepository.findByProjectIdAndTenantIdOrderByUpdatedAtDesc(projectId, tenant));
        projectAgentRepository.deleteAll(projectAgentRepository.findByProjectIdAndTenantId(projectId, tenant));
        memberRepository.deleteAll(memberRepository.findByProjectIdAndTenantId(projectId, tenant));
        bindingRepository.deleteAll(
                bindingRepository.findByProjectIdAndTenantIdOrderByOrderNoAsc(projectId, tenant));
        projectRepository.delete(project);
        auditService.success("删除调度项目", project.getName(), "调度项目", project.getId());
    }

    /** 创建人判定：项目 ownerId 或成员表里的 owner 角色，租户管理员同样视为可删除 */
    private boolean isProjectOwner(DispatchProjectEntity project, String actor) {
        if (actor == null) {
            return false;
        }
        if (actor.equals(project.getOwnerId())) {
            return true;
        }
        return memberRepository
                .findByProjectIdAndUserIdAndTenantId(project.getId(), actor, project.getTenantId())
                .map(member -> "owner".equals(member.getRole()))
                .orElse(false);
    }

    private DispatchDtos.ProjectView toProjectView(DispatchProjectEntity project) {
        String tenant = project.getTenantId();
        return new DispatchDtos.ProjectView(
                project.getId(), project.getName(), project.getDescription(), project.getOwnerId(),
                project.getGoalJson(), project.getGoalVersion(), project.getStatus(),
                memberRepository.findByProjectIdAndTenantId(project.getId(), tenant).size(),
                projectAgentRepository.findByProjectIdAndTenantIdAndStatus(project.getId(), tenant, "active").size(),
                taskRepository.findByProjectIdAndTenantIdOrderByUpdatedAtDesc(project.getId(), tenant).size(),
                permission.myRole(project), time(project.getCreatedAt()), time(project.getUpdatedAt()));
    }

    /* ============================================================
     * 项目组成员
     * ============================================================ */

    @Transactional
    public List<DispatchDtos.MemberView> saveMembers(String projectId, DispatchDtos.SaveMembersRequest request) {
        DispatchProjectEntity project = permission.requireProject(projectId);
        permission.requireManage(project);
        String tenant = project.getTenantId();
        String role = request.role() == null || request.role().isBlank() ? "member" : request.role();
        if (!Set.of("member", "observer").contains(role)) {
            throw BizException.badRequest("成员角色仅支持 member / observer");
        }
        // 保留 owner，其余成员按本次提交整体替换
        List<DispatchProjectMemberEntity> existing = memberRepository.findByProjectIdAndTenantId(projectId, tenant);
        for (DispatchProjectMemberEntity member : existing) {
            if (!"owner".equals(member.getRole())) {
                memberRepository.delete(member);
            }
        }
        LocalDateTime now = LocalDateTime.now();
        for (String userId : request.userIds() == null ? List.<String>of() : request.userIds()) {
            if (userId == null || userId.isBlank() || userId.equals(project.getOwnerId())) {
                continue;
            }
            UserEntity user = findTenantUser(userId.trim(), tenant)
                    .orElseThrow(() -> new BizException(403, "用户不存在或不属于当前租户：" + userId));
            DispatchProjectMemberEntity member = new DispatchProjectMemberEntity();
            member.setId(Ids.next("dsm"));
            member.setTenantId(tenant);
            member.setProjectId(projectId);
            member.setUserId(userId.trim());
            member.setRole(role);
            member.setCreatedAt(now);
            memberRepository.save(member);
            notificationService.notify(userId.trim(), "加入调度项目",
                    "您已被邀请加入项目「" + project.getName() + "」", "调度中心", "dispatch", projectId);
        }
        auditService.success("维护项目成员", project.getName(), "调度项目", projectId);
        return listMembers(projectId);
    }

    @Transactional(readOnly = true)
    public List<DispatchDtos.MemberView> listMembers(String projectId) {
        DispatchProjectEntity project = permission.requireProject(projectId);
        permission.requireRead(project);
        return memberRepository.findByProjectIdAndTenantId(projectId, project.getTenantId()).stream()
                .map(m -> new DispatchDtos.MemberView(m.getId(), m.getProjectId(), m.getUserId(),
                        m.getRole(), time(m.getCreatedAt())))
                .toList();
    }

    /* ============================================================
     * 项目智能体池
     * ============================================================ */

    @Transactional
    public List<DispatchDtos.ProjectAgentView> addAgent(String projectId, DispatchDtos.AddAgentRequest request) {
        DispatchProjectEntity project = permission.requireProject(projectId);
        permission.requireManage(project);
        AgentEntity agent = agentRepository.findById(request.agentId())
                .orElseThrow(() -> BizException.notFound("智能体不存在：" + request.agentId()));
        if (!"已上线".equals(agent.getStatus())) {
            throw BizException.conflict("仅广场已上线的智能体可被调度，当前状态：" + agent.getStatus());
        }
        if (!isSameTenant(agent.getTenantId(), project.getTenantId())) {
            throw new BizException(403, "智能体不属于当前租户");
        }
        Avatar avatar = avatarOf(agent.getId());
        DispatchProjectAgentEntity existing = projectAgentRepository
                .findByProjectIdAndAgentIdAndTenantId(projectId, agent.getId(), project.getTenantId())
                .orElse(null);
        DispatchProjectAgentEntity row = existing == null ? new DispatchProjectAgentEntity() : existing;
        if (row.getId() == null) {
            row.setId(Ids.next("dpa"));
            row.setTenantId(project.getTenantId());
            row.setProjectId(projectId);
            row.setAgentId(agent.getId());
            row.setCreatedAt(LocalDateTime.now());
        }
        row.setRoleName(request.roleName().trim());
        row.setResponsibility(request.responsibility());
        row.setStatus("active");
        row.setAvatarSeries(request.avatarSeries() == null ? avatar.series() : request.avatarSeries());
        row.setAvatarShape(request.avatarShape() == null ? avatar.shape() : request.avatarShape());
        row.setAvatarPalette(request.avatarPalette() == null ? avatar.palette() : request.avatarPalette());
        row.setAvatarSeed(request.avatarSeed() == null ? avatar.seed() : request.avatarSeed());
        row.setAvatarHash(avatar.hash());
        row.setUpdatedAt(LocalDateTime.now());
        projectAgentRepository.save(row);
        auditService.success("选入项目智能体", agent.getName(), "调度项目", projectId);
        return listAgents(projectId);
    }

    @Transactional(readOnly = true)
    public List<DispatchDtos.ProjectAgentView> listAgents(String projectId) {
        DispatchProjectEntity project = permission.requireProject(projectId);
        permission.requireRead(project);
        return projectAgentRepository.findByProjectIdAndTenantId(projectId, project.getTenantId()).stream()
                .filter(row -> "active".equals(row.getStatus()))
                .map(this::toProjectAgentView)
                .toList();
    }

    @Transactional
    public List<DispatchDtos.ProjectAgentView> removeAgent(String projectId, String agentId) {
        DispatchProjectEntity project = permission.requireProject(projectId);
        permission.requireManage(project);
        DispatchProjectAgentEntity row = projectAgentRepository
                .findByProjectIdAndAgentIdAndTenantId(projectId, agentId, project.getTenantId())
                .orElseThrow(() -> BizException.notFound("项目智能体不存在：" + agentId));
        row.setStatus("removed");
        row.setUpdatedAt(LocalDateTime.now());
        projectAgentRepository.save(row);
        auditService.success("移出项目智能体", agentId, "调度项目", projectId);
        return listAgents(projectId);
    }

    private DispatchDtos.ProjectAgentView toProjectAgentView(DispatchProjectAgentEntity row) {
        AgentEntity agent = agentRepository.findById(row.getAgentId()).orElse(null);
        return new DispatchDtos.ProjectAgentView(
                row.getId(), row.getProjectId(), row.getAgentId(),
                agent == null ? row.getAgentId() : agent.getName(),
                agent == null ? null : agent.getDomain(),
                agent == null ? null : agent.getDescription(),
                agent == null ? List.of() : readList(agent.getCapabilitiesJson()),
                row.getRoleName(), row.getResponsibility(), row.getStatus(),
                row.getAvatarSeries(), row.getAvatarShape(), row.getAvatarPalette(),
                row.getAvatarSeed(), row.getAvatarHash());
    }

    /* ============================================================
     * 目标阶段验收（借鉴 DS-Bot room.goal）
     * ============================================================ */

    @Transactional
    public DispatchDtos.ProjectView acceptStage(String projectId, DispatchDtos.AcceptStageRequest request) {
        DispatchProjectEntity project = permission.requireProject(projectId);
        permission.requireManage(project);
        Map<String, Object> goal = readMap(project.getGoalJson());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> stages = (List<Map<String, Object>>) goal.getOrDefault("stages", new ArrayList<>());
        Map<String, Object> matched = stages.stream()
                .filter(stage -> request.stage().equals(String.valueOf(stage.get("name"))))
                .findFirst()
                .orElseThrow(() -> BizException.badRequest("目标阶段不存在：" + request.stage()));
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("evidence", request.evidence());
        evidence.put("opinion", request.opinion());
        evidence.put("acceptedBy", ActorContext.get());
        evidence.put("acceptedAt", time(LocalDateTime.now()));
        matched.put("accept", evidence);
        matched.put("status", "done");
        goal.put("stages", stages);
        project.setGoalJson(write(goal));
        project.setGoalVersion(project.getGoalVersion() + 1);
        project.setUpdatedAt(LocalDateTime.now());
        projectRepository.save(project);
        auditService.success("阶段验收", request.stage(), "调度项目", projectId);
        return toProjectView(project);
    }

    /* ============================================================
     * 任务与事件流
     * ============================================================ */

    /**
     * 生成简短任务编号：T-YYMMDD-NNNN。
     * 日期便于人工识别，4 位随机码降低冲突概率；落库前查重，极端冲突时回退到通用主键生成器。
     */
    private String nextTaskId() {
        for (int attempt = 0; attempt < 20; attempt++) {
            String candidate = String.format(Locale.ROOT, "T-%s-%04d",
                    LocalDate.now().format(TASK_DATE_FMT), ThreadLocalRandom.current().nextInt(10000));
            if (!taskRepository.existsById(candidate)) {
                return candidate;
            }
        }
        return Ids.next("T");
    }

    /**
     * 任务载荷 AI 解析：把自然语言任务描述交给平台已接入的大模型，
     * 抽取截止时间、负责人、交付物等关键信息，产出可直接落库的结构化载荷。
     *
     * <p>模型入口复用 {@link ModelRouterService#chat}（主备模型自动降级、
     * 配额计量与审计留痕统一走平台既有链路）；解析失败给出明确提示，
     * 不虚构字段，派单人可手动补充后仍用表单提交。</p>
     */
    public DispatchDtos.PayloadParseResult parsePayload(DispatchDtos.ParsePayloadRequest request) {
        if (request == null || request.text() == null || request.text().isBlank()) {
            throw BizException.badRequest("请先用自然语言描述任务内容");
        }
        String text = request.text().length() > 4000 ? request.text().substring(0, 4000) : request.text();
        String title = request.title() == null ? "" : request.title().trim();

        // 提示词：约束只输出 JSON、字段命名规范、不编造缺失信息
        String system = """
                你是「万象智合」平台的任务载荷解析器。派单人会用自然语言描述一个任务，
                你需要抽取其中的关键业务信息，产出可直接交给智能体执行的结构化载荷。
                只输出一个 JSON 对象，不要输出 Markdown 代码块或任何解释文字，格式：
                {"payload":{"字段":"值"},"summary":"一句话说明载荷包含哪些关键信息"}
                要求：
                1. payload 必须是扁平 JSON 对象，字段名用简短英文小驼峰（如 topic、deadline、owner、priority、deliverable），值用字符串/数字/布尔/简单数组；
                2. 截止时间、负责人、优先级、交付物、附件等描述中明确出现的信息务必抽取为独立字段，日期用 yyyy-MM-dd；
                3. 无法从描述中推断的字段不要编造；summary 用中文说明已抽取的信息与仍缺失的信息。
                """;
        String prompt = "任务标题：" + (title.isBlank() ? "（未填写）" : title)
                + "\n任务描述：" + text + "\n\n请按约定只输出 JSON。";

        ModelDtos.ChatResult result = modelRouterService.chat(
                request.modelId(), system, prompt, List.of(), 0, 0.2, 1500);

        com.fasterxml.jackson.databind.JsonNode node = readPayloadJson(result.content());
        if (node == null || !node.path("payload").isObject() || node.path("payload").isEmpty()) {
            throw new BizException(502, "模型未能解析出结构化载荷，请补充任务描述细节或更换模型后重试");
        }
        String summary = node.path("summary").asText("").trim();
        try {
            String payloadJson = objectMapper.writeValueAsString(node.path("payload"));
            auditService.success("AI 解析任务载荷", result.modelName(), "调度任务",
                    "描述 " + text.length() + " 字 · 载荷 " + payloadJson.length() + " 字"
                            + (summary.isBlank() ? "" : " · " + summary));
            return new DispatchDtos.PayloadParseResult(payloadJson, result.modelName(), summary);
        } catch (Exception e) {
            throw new BizException(502, "载荷序列化失败：" + e.getMessage());
        }
    }

    /** 从模型回复中提取 JSON 对象；容忍 ```json 围栏与前后解释文字 */
    private com.fasterxml.jackson.databind.JsonNode readPayloadJson(String content) {
        String trimmed = content == null ? "" : content.trim();
        int start = trimmed.indexOf('{');
        int end = trimmed.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            return objectMapper.readTree(trimmed.substring(start, end + 1));
        } catch (Exception e) {
            return null;
        }
    }

    @Transactional
    public DispatchDtos.TaskView createTask(String projectId, DispatchDtos.CreateTaskRequest request) {
        DispatchProjectEntity project = permission.requireProject(projectId);
        permission.requireManage(project);
        String mode = request.mode() == null || request.mode().isBlank() ? "ROLE" : request.mode().toUpperCase();
        if (!Set.of("ROLE", "DAG").contains(mode)) {
            throw BizException.badRequest("任务模式仅支持 ROLE / DAG");
        }
        String assigneeType = request.assigneeType() == null || request.assigneeType().isBlank()
                ? "AGENT" : request.assigneeType().toUpperCase();
        if (!Set.of("USER", "AGENT").contains(assigneeType)) {
            throw BizException.badRequest("指派类型仅支持 USER / AGENT");
        }
        if ("ROLE".equals(mode) && request.assigneeId() == null) {
            throw BizException.badRequest("角色分工任务必须指定负责人");
        }
        if ("DAG".equals(mode) && request.workflowId() == null) {
            throw BizException.badRequest("工作流调度任务必须绑定工作流");
        }
        List<String> dependsOn = request.dependsOn() == null ? List.of() : request.dependsOn();
        if ("DAG".equals(mode)) {
            workflowRepository.findByIdAndTenantId(request.workflowId(), project.getTenantId())
                    .orElseThrow(() -> BizException.notFound("工作流不存在：" + request.workflowId()));
        }
        validateAssignee(projectId, project.getTenantId(), assigneeType, request.assigneeId());
        validateDependencies(projectId, project.getTenantId(), null, dependsOn);

        DispatchTaskEntity task = new DispatchTaskEntity();
        task.setId(nextTaskId());
        task.setTenantId(project.getTenantId());
        task.setProjectId(projectId);
        task.setTitle(request.title().trim());
        task.setPayloadJson(request.payloadJson());
        task.setMode(mode);
        task.setAssigneeType(assigneeType);
        task.setAssigneeId(request.assigneeId());
        task.setRoleCode(request.roleCode());
        task.setDependsOnJson(write(dependsOn));
        task.setStatus("backlog");
        task.setWorkflowId(request.workflowId());
        task.setNodeId(request.nodeId());
        task.setCreatedBy(ActorContext.get());
        LocalDateTime now = LocalDateTime.now();
        task.setCreatedAt(now);
        task.setUpdatedAt(now);
        // T-M7-03：调度配置与任务同表落库，scheduleType 为空即普通手动任务
        applySchedule(task, request);
        taskRepository.save(task);
        // T-M7-01：需要调度时注册进 Quartz；手动任务在此处是空操作
        if (task.getScheduleType() != null) {
            scheduleService().register(task);
        }

        appendEvent(task, "ASSIGN", "USER", ActorContext.get(),
                "派发任务：" + task.getTitle() + " → " + task.getAssigneeId(), null, "GROUP");
        notifyAssignee(task, "新任务派发", "项目「" + project.getName() + "」派发任务：" + task.getTitle());
        auditService.success("派发调度任务", task.getTitle(), "调度任务", task.getId());
        return toTaskView(task);
    }

    @Transactional(readOnly = true)
    public List<DispatchDtos.TaskView> listTasks(String projectId) {
        DispatchProjectEntity project = permission.requireProject(projectId);
        permission.requireRead(project);
        return taskRepository.findByProjectIdAndTenantIdOrderByUpdatedAtDesc(projectId, project.getTenantId())
                .stream().map(this::toTaskView).toList();
    }

    @Transactional(readOnly = true)
    public DispatchDtos.TaskView getTask(String taskId) {
        DispatchTaskEntity task = requireTask(taskId);
        permission.requireRead(permission.requireProjectForTask(task));
        return toTaskView(task);
    }

    /** 供执行服务与控制器共用的任务读取入口 */
    @Transactional(readOnly = true)
    public DispatchTaskEntity requireTask(String taskId) {
        return taskRepository.findByIdAndTenantId(taskId, permission.currentTenantId())
                .orElseThrow(() -> BizException.notFound("调度任务不存在或无权访问：" + taskId));
    }

    @Transactional
    public DispatchDtos.TaskView transition(String taskId, DispatchDtos.TransitionRequest request) {
        DispatchTaskEntity task = requireTask(taskId);
        DispatchProjectEntity project = permission.requireProjectForTask(task);
        permission.requireManage(project);
        String from = task.getStatus();
        String to = request.status();
        if (!isAllowedTransition(from, to)) {
            throw BizException.conflict("不允许从「" + from + "」流转到「" + to + "」");
        }
        task.setStatus(to);
        task.setUpdatedAt(LocalDateTime.now());
        taskRepository.save(task);
        appendEvent(task, "STATE", "USER", ActorContext.get(),
                "状态流转：" + from + " → " + to + (request.opinion() == null ? "" : "（" + request.opinion() + "）"),
                null, "GROUP");
        auditService.success("任务状态流转", task.getTitle(), "调度任务", taskId);
        return toTaskView(task);
    }

    @Transactional
    public DispatchDtos.TaskView delegate(String taskId, DispatchDtos.DelegateRequest request) {
        DispatchTaskEntity task = requireTask(taskId);
        permission.requireManage(permission.requireProjectForTask(task));
        validateAssignee(task.getProjectId(), task.getTenantId(), request.assigneeType(), request.assigneeId());
        task.setAssigneeType(request.assigneeType().toUpperCase());
        task.setAssigneeId(request.assigneeId());
        task.setUpdatedAt(LocalDateTime.now());
        taskRepository.save(task);
        appendEvent(task, "DELEGATE", "USER", ActorContext.get(),
                "委派给 " + request.assigneeId() + (request.content() == null ? "" : "：" + request.content()),
                null, "GROUP");
        notifyAssignee(task, "任务委派", "任务「" + task.getTitle() + "」已委派给您");
        return toTaskView(task);
    }

    @Transactional
    public DispatchDtos.EventView comment(String taskId, DispatchDtos.CommentRequest request) {
        DispatchTaskEntity task = requireTask(taskId);
        permission.requireRead(permission.requireProjectForTask(task));
        String visibility = request.visibility() == null || request.visibility().isBlank()
                ? "GROUP" : request.visibility();
        if (!Set.of("GROUP", "DIRECT").contains(visibility)) {
            throw BizException.badRequest("可见范围仅支持 GROUP / DIRECT");
        }
        // 正文中的 @ 只做展示，不触发真实委派（借鉴 DS-Bot 群聊协议）
        String content = request.content();
        return toEventView(appendEvent(task, "COMMENT", "USER", ActorContext.get(),
                content, write(request.mentions() == null ? List.of() : request.mentions()), visibility));
    }

    @Transactional(readOnly = true)
    public List<DispatchDtos.EventView> events(String taskId) {
        DispatchTaskEntity task = requireTask(taskId);
        permission.requireRead(permission.requireProjectForTask(task));
        return eventRepository.findByTaskIdAndTenantIdOrderByCreatedAtAsc(taskId, task.getTenantId())
                .stream().map(this::toEventView).toList();
    }

    @Transactional
    public DispatchDtos.TaskView acceptTask(String taskId, DispatchDtos.AcceptTaskRequest request) {
        DispatchTaskEntity task = requireTask(taskId);
        permission.requireManage(permission.requireProjectForTask(task));
        if (!"review".equals(task.getStatus())) {
            throw BizException.conflict("只有待验收任务可以验收，当前状态：" + task.getStatus());
        }
        Map<String, Object> accept = new LinkedHashMap<>();
        accept.put("evidence", request.evidence());
        accept.put("opinion", request.opinion());
        accept.put("acceptedBy", ActorContext.get());
        accept.put("acceptedAt", time(LocalDateTime.now()));
        task.setAcceptJson(write(accept));
        task.setStatus("done");
        task.setUpdatedAt(LocalDateTime.now());
        taskRepository.save(task);
        appendEvent(task, "STATE", "USER", ActorContext.get(),
                "验收通过：" + request.evidence(), write(accept), "GROUP");
        auditService.success("任务验收通过", task.getTitle(), "调度任务", taskId);
        return toTaskView(task);
    }

    /* ============================================================
     * T-M7-03 / 09：定时调度配置、预览与启停
     * 调度字段与任务同表，不新建并行表；状态变更统一走事件流留痕
     * ============================================================ */

    /** 把请求里的调度配置写到任务上，非法配置直接 400 */
    private void applySchedule(DispatchTaskEntity task, DispatchDtos.CreateTaskRequest request) {
        if (request.scheduleType() == null || request.scheduleType().isBlank()) {
            task.setScheduleType(null);
            task.setScheduleEnabled(false);
            return;
        }
        String type = request.scheduleType().toUpperCase();
        LocalDateTime runAt = parseTime(request.runAt());
        triggerFactory.assertValid(type, request.cronExpression(), request.intervalSeconds(), runAt);
        task.setScheduleType(type);
        task.setCronExpression(TriggerFactory.TYPE_CRON.equals(type) ? request.cronExpression() : null);
        task.setIntervalSeconds(TriggerFactory.TYPE_INTERVAL.equals(type) ? request.intervalSeconds() : null);
        task.setRunAt(runAt);
        task.setScheduleEnabled(Boolean.TRUE.equals(request.scheduleEnabled()));
        task.setTargetType(request.effectiveTargetType());
        task.setSkillId(request.skillId());
        task.setWorkspaceId(request.workspaceId());
        if (request.scheduleZone() != null && !request.scheduleZone().isBlank()) {
            task.setScheduleZone(request.scheduleZone());
        }
    }

    /** 保存现有任务的调度配置（编辑弹窗） */
    @Transactional
    public DispatchDtos.TaskView saveSchedule(String taskId, DispatchDtos.CreateTaskRequest request) {
        DispatchTaskEntity task = requireTask(taskId);
        DispatchProjectEntity project = permission.requireProjectForTask(task);
        permission.requireManage(project);
        applySchedule(task, request);
        task.setUpdatedAt(LocalDateTime.now());
        taskRepository.save(task);
        DispatchScheduleService scheduleService = scheduleService();
        if (task.getScheduleType() == null) {
            scheduleService.unregister(task);
        } else {
            scheduleService.register(task);
        }
        appendEvent(task, "SCHEDULE", "USER", ActorContext.get(),
                "更新定时配置：" + describeSchedule(task), null, "GROUP");
        auditService.success("保存定时配置", task.getTitle(), "调度任务", taskId);
        return toTaskView(task);
    }

    /** 启停调度：start / stop / fire / pause / resume */
    @Transactional
    public DispatchDtos.TaskView toggleSchedule(String taskId, String action) {
        DispatchTaskEntity task = requireTask(taskId);
        permission.requireManage(permission.requireProjectForTask(task));
        if (task.getScheduleType() == null) {
            throw BizException.badRequest("该任务未配置定时调度，请先设置触发方式");
        }
        DispatchScheduleService scheduleService = scheduleService();
        String verb = action == null ? "" : action.trim().toLowerCase();
        switch (verb) {
            case "start" -> {
                task.setScheduleEnabled(true);
                task.setRetryCount(0);
                if ("blocked".equals(task.getStatus())) {
                    task.setStatus("active");
                }
                taskRepository.save(task);
                scheduleService.register(task);
            }
            case "stop" -> {
                task.setScheduleEnabled(false);
                task.setNextFireAt(null);
                taskRepository.save(task);
                scheduleService.unregister(task);
            }
            case "fire" -> scheduleService.fireNow(task);
            case "pause" -> {
                scheduleService.pause(task);
                appendEvent(task, "SCHEDULE", "USER", ActorContext.get(), "暂停定时调度", null, "GROUP");
                return toTaskView(task);
            }
            case "resume" -> {
                scheduleService.resume(task);
                appendEvent(task, "SCHEDULE", "USER", ActorContext.get(), "恢复定时调度", null, "GROUP");
                return toTaskView(task);
            }
            default -> throw BizException.badRequest("不支持的操作：" + action + "（可选 start / stop / fire）");
        }
        appendEvent(task, "SCHEDULE", "USER", ActorContext.get(),
                ("stop".equals(verb) ? "停止定时调度" : "start".equals(verb) ? "启用定时调度" : "立即执行一次"),
                null, "GROUP");
        auditService.success("定时调度操作", task.getTitle() + " " + verb, "调度任务", taskId);
        return toTaskView(task);
    }

    /** 保存前的执行时间预览：前端表单实时回显 */
    public DispatchDtos.SchedulePreviewView previewSchedule(DispatchDtos.SchedulePreviewRequest request) {
        String type = request.scheduleType().toUpperCase();
        LocalDateTime runAt = parseTime(request.runAt());
        int count = request.count() == null || request.count() <= 0 ? 5 : Math.min(20, request.count());
        List<String> times = triggerFactory.preview(type, request.cronExpression(),
                request.intervalSeconds(), runAt, count);
        String zone = request.scheduleZone() == null || request.scheduleZone().isBlank()
                ? "Asia/Shanghai" : request.scheduleZone();
        return new DispatchDtos.SchedulePreviewView(times, times.isEmpty() ? null : times.get(0), zone);
    }

    /** 定时任务列表：当前租户下所有配置了调度的任务 */
    @Transactional(readOnly = true)
    public List<DispatchDtos.TaskView> listScheduledTasks() {
        return taskRepository.findByTenantIdAndScheduleTypeIsNotNullOrderByUpdatedAtDesc(
                        permission.currentTenantId())
                .stream().map(this::toTaskView).toList();
    }

    /** 调度执行完成回写：供调度服务在成功执行后调用 */
    @Transactional
    public void markScheduleResult(DispatchTaskEntity task) {
        appendEvent(task, "SCHEDULE_DONE", "SYSTEM", "scheduler",
                "定时执行完成（上一次触发：" + time(task.getLastFireAt()) + "）", null, "GROUP");
    }

    private DispatchScheduleService scheduleService() {
        DispatchScheduleService service = scheduleServiceProvider.getIfAvailable();
        if (service == null) {
            throw new BizException(503, "定时调度服务不可用");
        }
        return service;
    }

    private String describeSchedule(DispatchTaskEntity task) {
        String type = task.getScheduleType();
        if (TriggerFactory.TYPE_CRON.equals(type)) {
            return "Cron " + task.getCronExpression() + "（" + task.getScheduleZone() + "）";
        }
        if (TriggerFactory.TYPE_INTERVAL.equals(type)) {
            return "每 " + task.getIntervalSeconds() + " 秒";
        }
        return "一次性 " + time(task.getRunAt());
    }

    private LocalDateTime parseTime(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String value = text.trim().replace('T', ' ');
        try {
            if (value.length() <= 16) {
                return LocalDateTime.parse(value, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
            }
            return LocalDateTime.parse(value, TIME_FMT);
        } catch (RuntimeException e) {
            throw BizException.badRequest("时间格式不正确：" + text + "（示例：2026-12-20 09:00:00）");
        }
    }

    /* ============================================================
     * 工作流节点绑定（DAG 模式）
     * ============================================================ */

    @Transactional
    public List<DispatchDtos.NodeBindingView> saveNodeBindings(
            String projectId, DispatchDtos.SaveNodeBindingsRequest request) {
        DispatchProjectEntity project = permission.requireProject(projectId);
        permission.requireManage(project);
        WorkflowEntity workflow = workflowRepository.findByIdAndTenantId(
                        request.workflowId(), project.getTenantId())
                .orElseThrow(() -> BizException.notFound("工作流不存在：" + request.workflowId()));
        WorkflowDsl dsl = dslService.read(workflow);
        WorkflowDsl.ValidationResult validation = dslService.validate(dsl);
        if (!validation.valid()) {
            throw BizException.badRequest("工作流 DSL 校验失败：" + String.join("；", validation.errors()));
        }
        Set<String> nodeIds = new HashSet<>();
        dsl.nodes().forEach(node -> nodeIds.add(node.id()));
        List<DispatchDtos.NodeBindingItem> items = request.bindings() == null ? List.of() : request.bindings();
        for (DispatchDtos.NodeBindingItem item : items) {
            if (!nodeIds.contains(item.nodeId())) {
                throw BizException.badRequest("节点不存在于工作流中：" + item.nodeId());
            }
            DispatchProjectAgentEntity agent = projectAgentRepository
                    .findByProjectIdAndAgentIdAndTenantId(projectId, item.agentId(), project.getTenantId())
                    .orElseThrow(() -> BizException.badRequest("智能体不在项目智能体池中：" + item.agentId()));
            if (!"active".equals(agent.getStatus())) {
                throw BizException.conflict("智能体已移出项目：" + item.agentId());
            }
        }
        bindingRepository.deleteByProjectIdAndWorkflowIdAndTenantId(
                projectId, request.workflowId(), project.getTenantId());
        LocalDateTime now = LocalDateTime.now();
        int order = 0;
        for (DispatchDtos.NodeBindingItem item : items) {
            DispatchNodeBindingEntity entity = new DispatchNodeBindingEntity();
            entity.setId(Ids.next("dpb"));
            entity.setTenantId(project.getTenantId());
            entity.setProjectId(projectId);
            entity.setWorkflowId(request.workflowId());
            entity.setNodeId(item.nodeId());
            entity.setAgentId(item.agentId());
            entity.setRoleCode(item.roleCode());
            entity.setInputMapJson(write(item.inputMap()));
            entity.setOutputMapJson(write(item.outputMap()));
            entity.setOrderNo(order++);
            entity.setCreatedAt(now);
            bindingRepository.save(entity);
        }
        auditService.success("保存工作流节点绑定", workflow.getName(), "调度项目", projectId);
        return listNodeBindings(projectId, request.workflowId());
    }

    @Transactional(readOnly = true)
    public List<DispatchDtos.NodeBindingView> listNodeBindings(String projectId, String workflowId) {
        DispatchProjectEntity project = permission.requireProject(projectId);
        permission.requireRead(project);
        return bindingRepository.findByProjectIdAndTenantIdOrderByOrderNoAsc(projectId, project.getTenantId())
                .stream().filter(row -> workflowId == null || workflowId.equals(row.getWorkflowId()))
                .map(row -> new DispatchDtos.NodeBindingView(row.getId(), row.getWorkflowId(), row.getNodeId(),
                        row.getAgentId(), row.getRoleCode(), readMap(row.getInputMapJson()),
                        readMap(row.getOutputMapJson()), row.getOrderNo()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<DispatchNodeBindingEntity> requireBindings(String taskId) {
        DispatchTaskEntity task = requireTask(taskId);
        return bindingRepository.findByProjectIdAndTenantIdOrderByOrderNoAsc(
                task.getProjectId(), task.getTenantId()).stream()
                .filter(row -> task.getWorkflowId() != null && task.getWorkflowId().equals(row.getWorkflowId()))
                .toList();
    }

    /* ============================================================
     * 内部工具
     * ============================================================ */

    /** 记录执行开始，写入执行 ID 并把任务置为运行中 */
    @Transactional
    public void markExecutionStarted(String taskId, String executionId) {
        DispatchTaskEntity task = requireTask(taskId);
        task.setExecutionId(executionId);
        task.setStatus("active");
        task.setUpdatedAt(LocalDateTime.now());
        taskRepository.save(task);
        appendEvent(task, "EXECUTION", "SYSTEM", "engine",
                "开始执行，执行 ID：" + executionId, null, "GROUP");
    }

    /**
     * 幂等写入执行结果：重复回写（如 SSE 重连、轮询重试）不会重复落事件。
     */
    @Transactional
    public void markExecutionFinished(String taskId, String status, String content, String evidenceJson) {
        if (eventRepository.existsByTaskIdAndTypeAndTenantId(taskId, "RESULT", permission.currentTenantId())) {
            return;
        }
        DispatchTaskEntity task = requireTask(taskId);
        task.setStatus(status);
        task.setUpdatedAt(LocalDateTime.now());
        taskRepository.save(task);
        appendEvent(task, "RESULT", "AGENT", task.getAssigneeId() == null ? "engine" : task.getAssigneeId(),
                content, evidenceJson, "GROUP");
    }

    /** 执行服务写入运行结果事件（独立事务入口，避免主事务回滚丢痕） */
    @Transactional
    public DispatchTaskEventEntity appendExecutionEvent(String taskId, String type, String actorType,
                                                         String actorId, String content, String evidenceJson) {
        DispatchTaskEntity task = requireTask(taskId);
        return appendEvent(task, type, actorType, actorId, content, evidenceJson, "GROUP");
    }

    private DispatchTaskEventEntity appendEvent(DispatchTaskEntity task, String type, String actorType,
                                                String actorId, String content, String evidenceJson,
                                                String visibility) {
        DispatchTaskEventEntity event = new DispatchTaskEventEntity();
        event.setId(Ids.next("dpe"));
        event.setTenantId(task.getTenantId());
        event.setProjectId(task.getProjectId());
        event.setTaskId(task.getId());
        event.setType(type);
        event.setActorType(actorType);
        event.setActorId(actorId);
        event.setContent(content);
        event.setEvidenceJson(evidenceJson);
        event.setVisibility(visibility);
        event.setCreatedAt(LocalDateTime.now());
        DispatchTaskEventEntity saved = eventRepository.save(event);
        // 事件落库后立即推送给任务详情页订阅者；推送失败不影响落库
        eventPublisher.publish(task.getId(), type, toEventView(saved));
        return saved;
    }

    private DispatchDtos.EventView toEventView(DispatchTaskEventEntity event) {
        String actorName = event.getActorId();
        if ("USER".equals(event.getActorType())) {
            actorName = findTenantUser(event.getActorId(), event.getTenantId())
                    .map(UserEntity::getName).orElse(event.getActorId());
        } else if ("AGENT".equals(event.getActorType())) {
            actorName = agentRepository.findById(event.getActorId())
                    .filter(agent -> isSameTenant(agent.getTenantId(), event.getTenantId()))
                    .map(AgentEntity::getName).orElse(event.getActorId());
        }
        return new DispatchDtos.EventView(event.getId(), event.getTaskId(), event.getType(),
                event.getActorType(), event.getActorId(), actorName, event.getContent(),
                event.getEvidenceJson(), event.getVisibility(), time(event.getCreatedAt()));
    }

    private DispatchDtos.TaskView toTaskView(DispatchTaskEntity task) {
        String assigneeName = task.getAssigneeId();
        if ("USER".equals(task.getAssigneeType())) {
            assigneeName = findTenantUser(task.getAssigneeId(), task.getTenantId())
                    .map(UserEntity::getName).orElse(task.getAssigneeId());
        } else if ("AGENT".equals(task.getAssigneeType())) {
            assigneeName = agentRepository.findById(task.getAssigneeId())
                    .filter(agent -> isSameTenant(agent.getTenantId(), task.getTenantId()))
                    .map(AgentEntity::getName).orElse(task.getAssigneeId());
        }
        return new DispatchDtos.TaskView(
                task.getId(), task.getProjectId(), task.getParentId(), task.getTitle(),
                task.getPayloadJson(), task.getMode(), task.getAssigneeType(), task.getAssigneeId(),
                assigneeName, task.getRoleCode(), readList(task.getDependsOnJson()), task.getStatus(),
                task.getWorkflowId(), task.getExecutionId(), task.getNodeId(), task.getAcceptJson(),
                task.getCreatedBy(), time(task.getCreatedAt()), time(task.getUpdatedAt()),
                task.getScheduleType(), task.getCronExpression(), task.getIntervalSeconds(),
                time(task.getRunAt()), task.getScheduleEnabled(), time(task.getNextFireAt()),
                time(task.getLastFireAt()), task.getRetryCount() == null ? 0 : task.getRetryCount(),
                task.getTargetType(), task.getSkillId(), task.getWorkspaceId(), task.getScheduleZone());
    }

    private void validateAssignee(String projectId, String tenant, String type, String assigneeId) {
        if (assigneeId == null || assigneeId.isBlank()) {
            return;
        }
        if ("USER".equals(type)) {
            boolean member = memberRepository.findByProjectIdAndUserIdAndTenantId(projectId, assigneeId, tenant)
                    .orElse(null) != null;
            if (!member) {
                throw BizException.badRequest("被指派人不是项目组成员：" + assigneeId);
            }
        } else {
            DispatchProjectAgentEntity agent = projectAgentRepository
                    .findByProjectIdAndAgentIdAndTenantId(projectId, assigneeId, tenant)
                    .orElseThrow(() -> BizException.badRequest("被指派智能体不在项目池中：" + assigneeId));
            if (!"active".equals(agent.getStatus())) {
                throw BizException.conflict("被指派智能体已移出项目：" + assigneeId);
            }
        }
    }

    /** 校验依赖任务存在且无环（DFS 三色标记） */
    private void validateDependencies(String projectId, String tenant, String currentTaskId,
                                      List<String> dependsOn) {
        Map<String, List<String>> graph = new HashMap<>();
        Set<String> knownTaskIds = new HashSet<>();
        for (DispatchTaskEntity task : taskRepository.findByProjectIdAndTenantIdOrderByUpdatedAtDesc(projectId, tenant)) {
            graph.put(task.getId(), readList(task.getDependsOnJson()));
            knownTaskIds.add(task.getId());
        }
        for (String dependency : dependsOn) {
            if (!knownTaskIds.contains(dependency)) {
                throw BizException.badRequest("依赖任务不存在或不属于当前项目：" + dependency);
            }
        }
        graph.put(currentTaskId == null ? "#new" : currentTaskId, dependsOn);
        Set<String> visiting = new HashSet<>();
        Set<String> visited = new HashSet<>();
        for (String node : graph.keySet()) {
            if (hasCycle(node, graph, visiting, visited)) {
                throw BizException.badRequest("任务依赖存在环路，请调整后重试");
            }
        }
    }

    private boolean hasCycle(String node, Map<String, List<String>> graph,
                             Set<String> visiting, Set<String> visited) {
        if (visiting.contains(node)) {
            return true;
        }
        if (visited.contains(node)) {
            return false;
        }
        visiting.add(node);
        for (String next : graph.getOrDefault(node, List.of())) {
            if (hasCycle(next, graph, visiting, visited)) {
                return true;
            }
        }
        visiting.remove(node);
        visited.add(node);
        return false;
    }

    /** 任务状态机：任意非法流转返回 409，避免脏状态 */
    private boolean isAllowedTransition(String from, String to) {
        if (from == null || to == null || from.equals(to)) {
            return false;
        }
        return switch (from) {
            case "backlog" -> Set.of("active", "cancelled").contains(to);
            case "active" -> Set.of("review", "blocked", "cancelled").contains(to);
            case "review" -> Set.of("done", "active", "blocked").contains(to);
            case "blocked" -> Set.of("active", "cancelled").contains(to);
            case "done", "cancelled" -> "active".equals(to);
            default -> false;
        };
    }

    private void notifyAssignee(DispatchTaskEntity task, String title, String content) {
        if ("USER".equals(task.getAssigneeType())) {
            notificationService.notify(task.getAssigneeId(), title, content, "调度中心", "dispatch-task", task.getId());
        }
    }

    /** 资产租户与业务租户必须一致；历史无租户数据保持兼容 */
    private boolean isSameTenant(String assetTenantId, String tenantId) {
        return assetTenantId == null || assetTenantId.isBlank() || assetTenantId.equals(tenantId);
    }

    /** 按姓名查找同租户用户；历史无租户账号保持兼容，防止跨租户成员引用 */
    private Optional<UserEntity> findTenantUser(String name, String tenantId) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        return userRepository.findFirstByName(name.trim())
                .filter(user -> user.getTenantId() == null || user.getTenantId().isBlank()
                        || tenantId.equals(user.getTenantId()));
    }

    private boolean isAdmin() {
        String actor = ActorContext.get();
        return userRepository.findFirstByName(actor)
                .map(UserEntity::getRole).filter(role -> "admin".equals(role)).isPresent();
    }

    private String time(LocalDateTime value) {
        return value == null ? "" : value.format(TIME_FMT);
    }

    private String write(Object value) {
        try {
            return objectMapper.writeValueAsString(value == null ? Map.of() : value);
        } catch (Exception e) {
            throw new BizException(500, "调度数据序列化失败：" + e.getMessage());
        }
    }

    private List<String> readList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readMap(String json) {
        if (json == null || json.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() {
            });
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }
}

package com.omnisynth.seed;

import com.omnisynth.agent.AgentCategory;
import com.omnisynth.agent.AgentEntity;
import com.omnisynth.agent.AgentRepository;
import com.omnisynth.approval.ApprovalRepository;
import com.omnisynth.approval.ApprovalService;
import com.omnisynth.auth.PasswordHasher;
import com.omnisynth.auth.UserEntity;
import com.omnisynth.auth.UserRepository;
import com.omnisynth.knowledge.KnowledgeBaseRepository;
import com.omnisynth.knowledge.KnowledgeService;
import com.omnisynth.mcp.McpGatewayService;
import com.omnisynth.mcp.McpServiceRepository;
import com.omnisynth.model.LlmModelRepository;
import com.omnisynth.model.ModelRouterService;
import com.omnisynth.system.DictService;
import com.omnisynth.workflow.WorkflowDsl;
import com.omnisynth.workflow.WorkflowDslService;
import com.omnisynth.workflow.WorkflowEntity;
import com.omnisynth.workflow.WorkflowRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 演示与验收种子数据初始化。
 *
 * <p>仅在数据库为空时执行，保证重复启动不会产生重复数据；
 * 生产环境可通过 {@code omnisynth.seed.enabled=false} 关闭（建议首次部署后关闭）。
 * 数据口径与前端 {@code src/mock/seed.ts} 保持一致：8 个账号、10 条工作流。</p>
 */
@Component
@ConditionalOnProperty(name = "omnisynth.seed.enabled", havingValue = "true", matchIfMissing = true)
public class DataInitializer implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DataInitializer.class);
    /** 演示初始密码：与一期前端约定一致，生产环境必须由统一身份系统接管 */
    private static final String INITIAL_PASSWORD = "Omni@2026";

    private final UserRepository userRepository;
    private final WorkflowRepository workflowRepository;
    private final WorkflowDslService dslService;
    private final PasswordHasher passwordHasher;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final KnowledgeService knowledgeService;
    private final McpServiceRepository mcpServiceRepository;
    private final McpGatewayService mcpGatewayService;
    private final LlmModelRepository llmModelRepository;
    private final ModelRouterService modelRouterService;
    private final AgentRepository agentRepository;
    private final ApprovalRepository approvalRepository;
    private final ApprovalService approvalService;
    private final DictService dictService;

    public DataInitializer(UserRepository userRepository, WorkflowRepository workflowRepository,
                           WorkflowDslService dslService, PasswordHasher passwordHasher,
                           KnowledgeBaseRepository knowledgeBaseRepository, KnowledgeService knowledgeService,
                           McpServiceRepository mcpServiceRepository, McpGatewayService mcpGatewayService,
                           LlmModelRepository llmModelRepository, ModelRouterService modelRouterService,
                           AgentRepository agentRepository, ApprovalRepository approvalRepository,
                           ApprovalService approvalService, DictService dictService) {
        this.userRepository = userRepository;
        this.workflowRepository = workflowRepository;
        this.dslService = dslService;
        this.passwordHasher = passwordHasher;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.knowledgeService = knowledgeService;
        this.mcpServiceRepository = mcpServiceRepository;
        this.mcpGatewayService = mcpGatewayService;
        this.llmModelRepository = llmModelRepository;
        this.modelRouterService = modelRouterService;
        this.agentRepository = agentRepository;
        this.approvalRepository = approvalRepository;
        this.approvalService = approvalService;
        this.dictService = dictService;
    }

    @Override
    @Transactional
    public void run(String... args) {
        // 全新库才初始化账号、工作流与模型台账；管理员移除内置模型后不会被重新种入
        boolean freshDatabase = userRepository.count() == 0;
        if (freshDatabase) {
            seedUsers();
            seedWorkflows();
        }
        if (agentRepository.count() == 0) {
            seedAgents();
        }
        // 预置智能体按 ID 幂等补齐：已有库升级时也能拿到可用的示范智能体
        seedAgentPresets();
        // 知识库与 MCP 服务按各自表是否为空独立初始化，保证二期升级可增量补齐种子数据
        if (knowledgeBaseRepository.count() == 0) {
            seedKnowledge();
        }
        if (mcpServiceRepository.count() == 0) {
            seedMcp();
        }
        // 字典管理：表为空时灌入内置业务字典（通知渠道、优先级、智能体形态、数据密级等）
        if (dictService.isEmpty()) {
            seedDict();
        }
        // P2-D 模型台账：仅随全新库初始化，避免删除内置模型后被重新种入
        if (freshDatabase) {
            seedModels();
        }
        // P2-B / P2-C 增强：为存量数据补齐切片向量与工具入参 Schema（幂等）
        int embedded = knowledgeService.backfillEmbeddings();
        int schemas = mcpGatewayService.backfillToolSchemas();
        if (embedded > 0 || schemas > 0) {
            log.info("增强数据补齐完成：{} 个切片向量 / {} 个工具 Schema", embedded, schemas);
        }
        // 一致性补齐：待审核对象必须有对应的待审批单，否则「我的审批」与站内通知为空
        int repaired = repairPendingApprovals();
        if (repaired > 0) {
            log.info("审批单补齐完成：{} 个待审核对象已生成待审批单并发送通知", repaired);
        }
        log.info("种子数据检查完成：{} 个用户 / {} 条工作流 / {} 个智能体 / {} 个知识库 / {} 个 MCP 服务 / {} 个模型",
                userRepository.count(), workflowRepository.count(), agentRepository.count(),
                knowledgeBaseRepository.count(), mcpServiceRepository.count(), llmModelRepository.count());
    }

    /** 8 个演示账号，覆盖 5 类角色，便于验证双轨权限 */
    private void seedUsers() {
        String[][] users = {
                {"u-1", "刘董", "liudong", "admin", "董事会", "t-1"},
                {"u-2", "王主任", "wangzhuren", "developer", "办公室", "t-1"},
                {"u-3", "李工", "ligong", "developer", "信息技术部", "t-1"},
                {"u-4", "张敏", "zhangmin", "developer", "综合管理部", "t-1"},
                {"u-5", "赵律", "zhaolv", "developer", "法务部", "t-1"},
                {"u-6", "陈进", "chenjin", "operator", "运营管理部", "t-2"},
                {"u-7", "周洁", "zhoujie", "user", "客户服务部", "t-3"},
                {"u-8", "孙审", "sunsh", "auditor", "审计部", "t-1"}
        };
        for (String[] row : users) {
            UserEntity user = new UserEntity();
            user.setId(row[0]);
            user.setName(row[1]);
            user.setAccount(row[2]);
            user.setRole(row[3]);
            user.setDepartment(row[4]);
            user.setTenantId(row[5]);
            user.setStatus("启用");
            String salt = passwordHasher.newSalt();
            user.setSalt(salt);
            user.setPasswordHash(passwordHasher.hash(salt, INITIAL_PASSWORD));
            user.setCreatedAt(LocalDateTime.now());
            userRepository.save(user);
        }
    }

    /**
     * 内置业务字典：覆盖平台各处常用枚举，供系统管理「字典管理」页面维护与业务下拉统一取值。
     *
     * <p>仅首次初始化灌入，管理员后续增删改不会被覆盖。每个字典类型先建类型再建字典项，
     * 字典项按 sortOrder 升序展示。</p>
     */
    private void seedDict() {
        // 通知渠道：任务催办、审批提醒等场景的下发渠道
        dictService.seedType("notify_channel", "通知渠道", "站内消息、审批与任务催办的下发渠道");
        dictService.seedItem("notify_channel", "站内消息", "inapp", 1);
        dictService.seedItem("notify_channel", "企业微信", "wecom", 2);
        dictService.seedItem("notify_channel", "邮件", "email", 3);
        dictService.seedItem("notify_channel", "短信", "sms", 4);

        // 优先级：智能体 / 工作流 / 任务共用的紧急程度
        dictService.seedType("priority", "优先级", "智能体、工作流、调度任务的紧急程度");
        dictService.seedItem("priority", "P0", "P0", 1);
        dictService.seedItem("priority", "P1", "P1", 2);
        dictService.seedItem("priority", "P2", "P2", 3);

        // 智能体形态：PRD 4.2.1 六大形态
        dictService.seedType("agent_form", "智能体形态", "智能体的六种业务形态标签");
        dictService.seedItem("agent_form", "监测预警型", "监测预警型", 1);
        dictService.seedItem("agent_form", "流程执行型", "流程执行型", 2);
        dictService.seedItem("agent_form", "内容生成型", "内容生成型", 3);
        dictService.seedItem("agent_form", "检索问答型", "检索问答型", 4);
        dictService.seedItem("agent_form", "审核校验型", "审核校验型", 5);
        dictService.seedItem("agent_form", "交互服务型", "交互服务型", 6);

        // 数据密级：知识库、模型合规等场景的数据分级
        dictService.seedType("data_level", "数据密级", "知识库与模型合规使用的数据分级");
        dictService.seedItem("data_level", "公开", "public", 1);
        dictService.seedItem("data_level", "内部", "internal", 2);
        dictService.seedItem("data_level", "机密", "secret", 3);

        // 审批状态：发布审批流的统一状态
        dictService.seedType("approval_status", "审批状态", "发布审批流程的统一状态取值");
        dictService.seedItem("approval_status", "待审核", "待审核", 1);
        dictService.seedItem("approval_status", "已通过", "已通过", 2);
        dictService.seedItem("approval_status", "已驳回", "已驳回", 3);
        dictService.seedItem("approval_status", "已撤回", "已撤回", 4);

        log.info("字典种子初始化完成：5 类字典类型已写入");
    }

    /** 10 条工作流：wf-1 为含 HITL 的标杆流程，其余为演示流程 */
    private void seedWorkflows() {
        // 会议通知分级催办：触发 → 生成文案 → 人工确认 → 推送 → 回执核验 → 条件分支 → 催办 / 人工兜底
        List<WorkflowDsl.DslNode> meetingNodes = List.of(
                node("start", "trigger", "手动触发", 40, 220, Map.of("triggerType", "手动")),
                node("gen", "agent", "生成通知文案", 250, 110, Map.of("agentName", "会议通知提醒与回执催办")),
                node("confirm", "hitl", "人工确认", 470, 110,
                        Map.of("confirmRole", "会议发起人", "timeout", 15, "escalateTo", "团队负责人", "risk", "高")),
                node("push", "output", "分级推送", 690, 110, Map.of("channel", "企业微信")),
                node("check", "tool", "回执核验", 690, 300, Map.of("service", "meeting.getReceiptStatus")),
                node("branch", "control", "条件分支", 900, 220, Map.of("expression", "未回执人数 > 0")),
                node("urge", "agent", "分级催办", 1110, 110, Map.of("agentName", "会议通知提醒与回执催办")),
                node("manual", "hitl", "人工兜底", 1110, 300,
                        Map.of("confirmRole", "会议发起人", "timeout", 30, "risk", "中"))
        );
        List<WorkflowDsl.DslEdge> meetingEdges = List.of(
                edge("e1", "start", "gen"), edge("e2", "gen", "confirm"), edge("e3", "confirm", "push"),
                edge("e4", "push", "check"), edge("e5", "check", "branch"),
                new WorkflowDsl.DslEdge("e6", "branch", "urge", "有未回执"),
                new WorkflowDsl.DslEdge("e7", "branch", "manual", "催办无效")
        );
        createWorkflow("wf-1", "会议通知分级催办流程",
                "会前分级推送、回执核验、未回执分级催办与人工兜底", "会议全流程智能保障",
                "P0", "已上线", true, "手动", 1280, 98.2, 2400, meetingNodes, meetingEdges);

        // 其余流程使用统一骨架，保证广场列表与排行有足够样本
        createWorkflow("wf-2", "多源通知归集与智能分派流程", "归集 OA、邮件、企微通知并智能分派责任人",
                "智能通知与跨系统消息中枢", "P0", "已上线", false, "Webhook", 2400, 97.1, 1500,
                simpleFlow("f2", new String[]{"Webhook 事件", "归集消息", "意图分类", "匹配责任人", "创建待办", "通知推送"}));
        createWorkflow("wf-3", "合同审核与用印审批流程", "合同条款审核、人工确认、用印登记与 OA 回写",
                "合同、用印与项目全流程留痕", "P0", "灰度中", true, "手动", 320, 93.4, 5600,
                simpleFlow("f3", new String[]{"手动触发", "材料核验", "条款审核", "人工确认", "用印登记", "回写 OA"}));
        createWorkflow("wf-4", "客服工单自动分派流程", "工单分类、回复草拟与复杂问题转人工",
                "客户服务与品牌舆情", "P1", "已上线", true, "事件", 1980, 95.0, 1800,
                simpleFlow("f4", new String[]{"工单事件", "情绪识别", "工单分类", "回复草拟", "人工确认", "工单回写"}));
        createWorkflow("wf-5", "周报自动汇总发布流程", "定时归集工作记录并生成周报推送",
                "工作记录归集与智能总结", "P1", "已上线", false, "定时", 640, 96.7, 3200,
                simpleFlow("f5", new String[]{"定时触发", "归集工作记录", "LLM 汇总", "生成周报", "推送负责人"}));
        createWorkflow("wf-6", "项目资料清单核验流程", "按阶段核验项目资料完整性",
                "合同、用印与项目全流程留痕", "P1", "已上线", false, "手动", 410, 94.2, 2100,
                simpleFlow("f6", new String[]{"手动触发", "读取项目资料", "清单核验", "缺失项提示", "结果回写"}));
        createWorkflow("wf-7", "新人入职引导流程", "按岗位生成培训清单并跟踪学习",
                "知识库与内部智能问答", "P1", "已上线", false, "手动", 260, 95.8, 1900,
                simpleFlow("f7", new String[]{"手动触发", "新人画像", "检索制度", "生成培训清单", "推送学习任务"}));
        createWorkflow("wf-8", "舆情监测预警流程", "多平台舆情采集、情感分析与分级预警",
                "客户服务与品牌舆情", "P1", "灰度中", false, "定时", 180, 90.8, 2800,
                simpleFlow("f8", new String[]{"定时触发", "舆情采集", "情感分析", "热度计算", "分级预警"}));
        createWorkflow("wf-9", "任务超期督办流程", "里程碑偏差识别与自动催办",
                "任务督办与项目闭环管理", "P0", "已上线", false, "定时", 530, 96.1, 1400,
                simpleFlow("f9", new String[]{"定时触发", "拉取里程碑", "计算偏差", "超期识别", "催办通知"}));
        createWorkflow("wf-10", "合规风险初筛流程", "合规事项归集、风险确认与归档",
                "人事、行政与合规辅助", "P1", "待审核", true, "手动", 60, 92.0, 3600,
                simpleFlow("f10", new String[]{"手动触发", "合规事项归集", "台账生成", "风险确认", "归档留痕"}));
    }

    private void createWorkflow(String id, String name, String description, String domain, String priority,
                                String status, boolean hitl, String trigger, long runs, double successRate,
                                long avgCostMs, List<WorkflowDsl.DslNode> nodes, List<WorkflowDsl.DslEdge> edges) {
        WorkflowEntity entity = new WorkflowEntity();
        entity.setId(id);
        entity.setName(name);
        entity.setDescription(description);
        entity.setDomain(domain);
        entity.setOwner("王主任");
        entity.setPriority(priority);
        entity.setStatus(status);
        entity.setVersion("v2.1");
        entity.setHitl(hitl);
        entity.setTriggerType(trigger);
        entity.setRuns(runs);
        entity.setSuccessRate(successRate);
        entity.setAvgCostMs(avgCostMs);
        entity.setTenantId("t-1");
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        dslService.write(entity, new WorkflowDsl(name, "v2.1", nodes, edges));
        // 版本链与前端种子同口径，便于验证版本抽屉
        entity.setVersionsJson("[" +
                "{\"version\":\"v2.1\",\"savedAt\":\"2026-12-03 10:24\",\"operator\":\"王主任\",\"note\":\"补充人工兜底分支\"}," +
                "{\"version\":\"v2.0\",\"savedAt\":\"2026-11-20 16:10\",\"operator\":\"王主任\",\"note\":\"调整分级催办策略\"}," +
                "{\"version\":\"v1.0\",\"savedAt\":\"2026-11-02 09:40\",\"operator\":\"李工\",\"note\":\"首个可用版本\"}]");
        workflowRepository.save(entity);
    }

    /* ============================================================
     * P2-B 知识库种子：5 个库 + 真实可检索文档
     * ============================================================ */

    /**
     * 知识库种子。
     *
     * <p>每个知识库至少上传两篇带业务细节的文档，保证「检索测试」
     * 和工作流 knowledge 节点能够召回有意义、可引用的片段。</p>
     */
    private void seedKnowledge() {
        knowledgeService.seedBase("kb-1", "企业制度与流程库",
                "覆盖差旅、接待、公文与审批等综合管理制度", "李工", "综合管理部",
                "内部", "混合检索", "text-embedding-v3", 8);
        knowledgeService.seedDocument("kb-1", "差旅与接待费用管理办法.txt", "txt", """
                差旅与接待费用管理办法（2026 修订）

                第一章 总则
                第一条 为规范公司差旅与业务接待费用管理，控制成本、防范风险，制定本办法。
                第二条 员工因公出差应提前在 OA 提交出差申请，注明目的地、事由、预计天数与预算，经部门负责人审批后方可出行。

                第二章 差旅费用标准
                第三条 住宿费按城市分级控制：一线城市每人每晚不超过 600 元，省会城市不超过 450 元，其他城市不超过 350 元。
                第四条 城市间交通原则上选择经济舱机票或高铁二等座；确需升舱的，须在申请中说明理由并报分管领导批准。
                第五条 市内交通与伙食补助按每天 120 元包干，出差期间不再报销市内公交与餐费。
                第六条 出差结束后五个工作日内提交报销，附审批单、发票与行程单，逾期需说明原因。

                第三章 业务接待
                第七条 业务接待坚持从简原则，外部会议接待用餐标准每人不超过 200 元，陪同人数原则上不超过来访人数。
                第八条 接待申请须提前报备接待对象、人数、预算与陪同人员，涉及重要客户的报总经理审批。
                第九条 严禁超标准接待、严禁使用公款安排与业务无关的娱乐活动，违者按公司纪律处理。

                第四章 附则
                第十条 本办法由综合管理部负责解释，自发布之日起施行。
                """);
        knowledgeService.seedDocument("kb-1", "公文流转与审批制度.md", "md", """
                公文流转与审批制度

                一、公文类型
                公司公文包括请示、报告、通知、函、会议纪要五类。对外正式公文须由综合管理部统一编号、用印与归档。

                二、拟稿与审核
                业务部门负责拟稿，内容应事实清楚、表述准确、格式规范。拟稿完成后由部门负责人审核，涉及合同、财务、法务事项的，须分别会签法务部与财务部。

                三、审批权限
                一般通知由部门负责人签发；涉及金额十万元以上的请示，须报分管领导与总经理审批；涉及对外承诺的函件，须经法务部合规审查后方可用印。

                四、用印管理
                用印实行申请制，用印申请人须填写用印登记表，注明文件名称、份数、用途与送达单位。印章保管人核对审批手续齐全后方可用印，并留存用印记录。严禁空白用印与先印后批。

                五、归档与查询
                公文办结后二十个工作日内移交档案室归档，电子文件同步上传文档系统。员工因工作需要可申请借阅，机密级公文须经原签发人批准。
                """);

        knowledgeService.seedBase("kb-2", "会议管理制度库",
                "会议分类、会前准备、会议纪律与会后落实", "王主任", "办公室",
                "内部", "混合检索", "text-embedding-v3", 3);
        knowledgeService.seedDocument("kb-2", "会议管理制度.txt", "txt", """
                会议管理制度

                第一章 会议分类
                公司会议分为董事会、经营分析会、部门例会、专题会四类。各类会议应明确召集人、参会范围与议题，避免临时动议与无关人员陪会。

                第二章 会前准备
                会议发起人应至少提前一个工作日在 OA 或会议系统发起会议申请，注明时间、地点、议题与参会人员。涉及重要决策的会议，材料应提前发送参会人预阅。会议系统自动向参会人推送通知，未回执人员在会前两小时收到催办提醒。

                第三章 会议纪律
                参会人员应准时到场，因故不能参加的须提前请假并指定代理人。会议期间手机静音，重要会议禁止录音录像，涉密议题按保密规定管理。

                第四章 会议室管理
                会议室由办公室统一调度，使用部门应按时归还，超时使用需提前申请。会议设备由信息部门定期巡检，故障应在工单系统登记并跟踪处理。

                第五章 会后落实
                会议纪要应在会后两个工作日内形成，明确决议事项、责任人与完成时限。办公室负责跟踪决议执行情况，未按期完成的纳入督办流程。
                """);
        knowledgeService.seedDocument("kb-2", "会议室使用规范.md", "md", """
                会议室使用规范

                一、预约规则
                会议室通过会议系统预约，先约先用。单次预约不超过四小时，连续预约超过一天的须经办公室审批。预约后无故不使用的，累计三次将暂停预约权限一周。

                二、设备使用
                投影、视频会议终端、话筒等设备由信息部门统一维护。使用前请检查设备状态，发现故障立即在工单系统报修，不得擅自拆卸。

                三、环境维护
                会议结束后请关闭设备电源、整理桌椅、带走个人物品与垃圾。严禁在会议室吸烟、用餐或张贴未经审批的标语。

                四、安全要求
                涉及涉密内容的会议应选择具备保密条件的会议室，会后由发起人负责清理白板与纸质材料。消防通道不得堆放杂物。
                """);

        knowledgeService.seedBase("kb-3", "历史会议纪要库",
                "历年经营分析与专题会议纪要，供检索与复盘", "王主任", "办公室",
                "内部", "向量检索", "text-embedding-v3", 2);
        knowledgeService.seedDocument("kb-3", "2026年四季度经营分析会纪要.txt", "txt", """
                2026 年四季度经营分析会会议纪要

                时间：2026 年 11 月 28 日 14:00
                地点：总部 A301 会议室
                主持：刘董
                参会：经营班子、各事业部负责人、财务部、运营管理部

                一、经营情况
                财务部通报前三季度营业收入同比增长 12.4%，毛利率保持稳定。运营管理部汇报重点客户续约率达到 91%，但华东区域新签合同进度偏慢。

                二、存在问题
                一是部分项目回款周期延长，应收账款周转天数上升；二是跨部门协作流程冗长，审批环节平均耗时增加；三是客户投诉响应时效在高峰期不达标。

                三、会议决议
                1. 财务部牵头制定应收账款专项清收方案，本月底前提交。
                2. 运营管理部优化跨部门协作流程，压缩非必要审批节点，下周形成方案。
                3. 客户服务部建立高峰期工单分流机制，确保两小时内首次响应。
                4. 各事业部按月复盘经营指标，数据统一报运营管理部汇总。

                四、后续安排
                下次经营分析会定于 12 月 26 日召开，各部门于会前三个工作日提交材料。
                """);
        knowledgeService.seedDocument("kb-3", "安全生产专题会纪要.txt", "txt", """
                安全生产专题会会议纪要

                时间：2026 年 11 月 20 日 09:30
                地点：总部 B201 会议室
                主持：王主任
                参会：各部门安全员、行政部、信息技术部

                一、安全检查情况
                行政部通报本月办公区安全检查结果，发现消防通道堆放杂物、部分插座老化、应急照明失效等问题，已现场整改十二项，剩余三项限期一周完成。

                二、信息安全
                信息技术部通报近期钓鱼邮件增多，要求全员开启双因素认证，重要系统密码每季度更换。涉及客户数据的导出须审批并留痕。

                三、会议决议
                1. 各部门安全员每周开展一次自查，结果报行政部汇总。
                2. 信息技术部组织一次全员信息安全培训，下月完成。
                3. 应急演练定于 12 月中旬开展，覆盖消防疏散与系统故障恢复。

                四、责任分工
                行政部负责消防隐患整改闭环，信息技术部负责信息安全培训与演练技术支持，各部门负责人为第一责任人。
                """);

        knowledgeService.seedBase("kb-4", "合同模板与条款库",
                "采购合同标准条款、用印与法务合规要求", "赵律", "法务部",
                "机密", "混合检索", "text-embedding-v3", 2);
        knowledgeService.seedDocument("kb-4", "采购合同标准条款.txt", "txt", """
                采购合同标准条款（内部使用）

                第一条 合同主体
                合同双方应具备合法主体资格，签约前须核验营业执照、授权委托书与履约能力。重大合同应开展对方资信调查。

                第二条 标的与质量
                合同应明确采购标的、规格型号、数量、质量标准与验收方式。验收不合格的，买方有权要求更换、退货或减少价款。

                第三条 价款与支付
                合同价款应明确含税口径与发票类型。预付款原则上不超过合同金额的百分之三十，尾款在验收合格并收到合规发票后支付。付款节点应与交付进度挂钩，避免一次性全额预付。

                第四条 交付与验收
                卖方应按约定时间、地点交付，并承担交付前的风险。买方应在收到货物后十个工作日内完成验收，逾期未提出异议的视为验收合格。

                第五条 违约责任
                一方违约应赔偿对方由此遭受的损失。卖方逾期交付的，每逾期一日按合同金额的千分之一支付违约金，累计不超过合同金额的百分之十。

                第六条 保密与知识产权
                双方对合同履行中知悉的商业秘密负有保密义务，保密期限不因合同终止而终止。涉及软件、文档等成果的，应明确知识产权归属与使用范围。

                第七条 争议解决
                合同争议优先协商解决，协商不成的，提交合同签订地有管辖权的人民法院诉讼解决。
                """);
        knowledgeService.seedDocument("kb-4", "用印管理办法.txt", "txt", """
                用印管理办法

                一、印章种类
                公司印章包括公章、合同专用章、财务专用章、法人章与部门章。各类印章由指定部门保管，保管人变更须办理交接登记。

                二、用印范围
                公章用于对外正式文件与证明材料；合同专用章用于合同签订；财务专用章用于银行与税务事项；法人章按授权范围使用。

                三、用印流程
                用印申请人填写用印审批单，附文件正本与审批记录，经部门负责人与归口部门审核后，由印章保管人核对用印。涉及合同、担保、对外承诺的，须经法务部审查。

                四、禁止事项
                严禁空白用印、先印后批、超范围用印；严禁将印章带出办公场所，确需外带的须经总经理批准并双人同行。

                五、登记与检查
                每次用印须登记文件名称、份数、用途、申请人与日期，登记簿保存不少于五年。综合管理部每季度检查用印记录，发现异常及时报告。
                """);

        knowledgeService.seedBase("kb-5", "客服话术与工单库",
                "客户投诉处理话术、工单分级与升级规范", "周洁", "客户服务部",
                "内部", "关键词检索", "text-embedding-v3", 2);
        knowledgeService.seedDocument("kb-5", "客户投诉处理话术.txt", "txt", """
                客户投诉处理话术与规范

                一、首次响应
                接到客户投诉后，客服应在两小时内首次响应，表明已受理并告知处理时限。话术示例：“您好，非常抱歉给您带来不便，我们已记录您的问题，将在二十四小时内给您初步答复。”

                二、情绪安抚
                面对情绪激动的客户，应先倾听、不打断，复述客户诉求确认理解，避免使用推诿性表述。严禁与客户争辩或使用刺激性语言。

                三、问题分类
                投诉分为产品质量、服务态度、交付延迟、费用争议四类。不同类型对应不同处理流程，涉及费用的须转财务复核，涉及产品质量的须同步质检部门。

                四、处理与回访
                处理方案应明确责任人与完成时限，处理完成后一个工作日内回访客户，确认问题是否解决。客户不满意的，升级至客服主管处理。

                五、记录与复盘
                所有投诉须在工单系统登记，完整记录沟通内容与处理结果。客服部每月复盘高频问题，推动产品与服务改进。
                """);
        knowledgeService.seedDocument("kb-5", "工单分级与升级规范.txt", "txt", """
                工单分级与升级规范

                一、分级标准
                工单按影响范围与紧急程度分为四级：P1 为系统不可用或重大客户影响，须十五分钟内响应；P2 为核心功能受损，须一小时内响应；P3 为一般问题，须四小时内响应；P4 为咨询建议，须一个工作日内响应。

                二、分派规则
                工单按业务域自动分派至对应处理组，处理组应在响应时限内接单。超时未接单的，系统自动升级至组长并发送提醒。

                三、升级机制
                P1、P2 工单处理超过时限未解决的，自动升级至部门负责人；涉及跨部门协作的，由运营管理部牵头协调。升级后须同步更新工单状态与处理进展。

                四、关闭与回访
                工单处理完成后由发起人确认关闭，客服在一个工作日内回访。未经确认不得擅自关闭工单。

                五、考核口径
                工单首次响应时效、解决时效与客户满意度纳入处理组月度考核，连续两月不达标的进行专项整改。
                """);
    }

    /* ============================================================
     * P2-D 模型台账种子：与前端模型管理页同口径，优先使用 LiteLLM 别名
     * ============================================================ */

    /**
     * 模型种子。
     *
     * <p>priority 越小越优先；DeepSeek-V3 为主力模型，本地 Qwen2.5-72B 为备用；
     * Embedding 与 Rerank 模型参与台账展示但不进入聊天候选池。</p>
     */
    private void seedModels() {
        modelRouterService.seedModel("m-3", "DeepSeek", "DeepSeek-V4.1-Flash", "deepseek-flash",
                "64K", "文本生成,推理,代码", 0.001, 0.002, "启用", false, "境内",
                21400, 980, 1, "m-4");
        modelRouterService.seedModel("m-4", "本地 vLLM", "Qwen2.5-72B", "qwen2.5-72b",
                "32K", "文本生成,Function Calling", 0, 0, "启用", true, "境内",
                9820, 760, 2, "m-3");
        modelRouterService.seedModel("m-1", "阿里云", "Qwen-Max", "qwen-max",
                "128K", "文本生成,Function Calling,推理", 0.02, 0.06, "启用", false, "境内",
                12840, 1450, 3, "qwen2.5-72b");
        modelRouterService.seedModel("m-2", "智谱 AI", "GLM-4-Plus", "glm-4-plus",
                "128K", "文本生成,Function Calling,视觉理解", 0.05, 0.05, "启用", false, "境内",
                7620, 1320, 4, "qwen-max");
        modelRouterService.seedModel("m-9", "本地 vLLM", "Qwen2.5-14B-Instruct", "qwen2.5-14b",
                "32K", "文本生成", 0, 0, "维护中", true, "境内", 0, 0, 5, "qwen2.5-72b");
        modelRouterService.seedModel("m-5", "本地 vLLM", "Qwen2.5-VL-7B", "qwen2.5-vl-7b",
                "32K", "视觉理解,文本生成", 0, 0, "启用", true, "境内", 3100, 1120, 6, "qwen2.5-72b");
        modelRouterService.seedModel("m-8", "OpenAI", "GPT-4o", "gpt-4o",
                "128K", "文本生成,视觉理解,Function Calling", 0.18, 0.72, "禁用", false, "禁止机密数据",
                0, 1600, 7, "qwen-max");
        modelRouterService.seedModel("m-7", "本地", "bge-reranker-v2-m3", "bge-reranker-v2-m3",
                "8K", "Rerank", 0, 0, "启用", true, "境内", 42800, 240, 8, "");
        modelRouterService.seedModel("m-6", "阿里云", "text-embedding-v3", "text-embedding-v3",
                "8K", "Embedding", 0.0007, 0, "启用", false, "境内", 86400, 180, 9, "");
    }

    /* ============================================================
     * P2-C MCP 服务种子：6 个企业系统能力 + 工具清单
     * ============================================================ */

    /**
     * MCP 服务种子。
     *
     * <p>端点统一使用 {@code mock://} 前缀：网关返回可预期的演示响应，
     * 工作流 tool 节点无需真实企业系统即可跑通；替换为 http(s) 地址即走真实调用。</p>
     */
    private void seedMcp() {
        // 企业微信：消息推送与通讯录
        mcpGatewayService.seedService("mcp-1", "企业微信消息服务", "wecom", "企业微信",
                "Streamable HTTP", "API Key", "mock://wecom", "王主任", "已上架",
                86400, 99.4, 620, "企业微信消息发送、群聊与通讯录查询");
        mcpGatewayService.seedTool("mcp-1", "send_text_message", "向指定成员或群聊发送文本消息",
                "POST", "{\"to_user\":\"wangzhuren\",\"content\":\"会议提醒\"}");
        mcpGatewayService.seedTool("mcp-1", "send_card_message", "发送交互式消息卡片并收集回执",
                "POST", "{\"to_user\":\"wangzhuren\",\"card_id\":\"meeting_invite\"}");
        mcpGatewayService.seedTool("mcp-1", "get_user_info", "查询通讯录成员基础信息",
                "GET", "{\"user_id\":\"wangzhuren\"}");
        mcpGatewayService.seedTool("mcp-1", "create_group_chat", "创建群聊并邀请成员",
                "POST", "{\"name\":\"会议保障群\",\"members\":[\"zhangmin\",\"chenjin\"]}");
        mcpGatewayService.seedTool("mcp-1", "upload_file", "上传文件到会话或微盘",
                "POST", "{\"file_path\":\"/tmp/minutes.pdf\"}");
        mcpGatewayService.seedTool("mcp-1", "list_departments", "查询组织架构与部门列表",
                "GET", "{}");

        // 会议系统：wf-1 的 tool 节点引用 meeting.getReceiptStatus
        mcpGatewayService.seedService("mcp-2", "会议系统服务", "meeting", "会议系统",
                "Streamable HTTP", "OAuth2", "mock://meeting", "王主任", "已上架",
                34200, 98.9, 880, "会议预约、参会邀请、纪要与回执状态查询");
        mcpGatewayService.seedTool("mcp-2", "create_meeting", "创建会议室预约与会议日程",
                "POST", "{\"title\":\"周例会\",\"start\":\"2026-12-05 09:30\",\"room\":\"A301\"}");
        mcpGatewayService.seedTool("mcp-2", "cancel_meeting", "取消会议并通知参会人",
                "POST", "{\"meeting_id\":\"MT-20261205-01\"}");
        mcpGatewayService.seedTool("mcp-2", "query_room", "查询会议室空闲状态",
                "GET", "{\"date\":\"2026-12-05\",\"capacity\":10}");
        mcpGatewayService.seedTool("mcp-2", "invite_participants", "邀请参会人并发送回执",
                "POST", "{\"meeting_id\":\"MT-20261205-01\",\"users\":[\"lisi\",\"zhaoliu\"]}");
        mcpGatewayService.seedTool("mcp-2", "get_minutes", "获取会议纪要或转写文本",
                "GET", "{\"meeting_id\":\"MT-20261205-01\"}");
        mcpGatewayService.seedTool("mcp-2", "getReceiptStatus", "查询会议通知回执与未回执人数",
                "GET", "{\"meeting_id\":\"MT-20261205-01\"}");

        // OA：待办与审批
        mcpGatewayService.seedService("mcp-3", "OA 待办与审批服务", "oa", "OA 系统",
                "Streamable HTTP", "OAuth2", "mock://oa", "陈进", "已上架",
                58600, 99.1, 740, "OA 审批发起、待办查询与审批流跟踪");
        mcpGatewayService.seedTool("mcp-3", "create_approval", "发起审批单并指定审批流",
                "POST", "{\"type\":\"用印申请\",\"amount\":0}");
        mcpGatewayService.seedTool("mcp-3", "query_todo", "查询当前用户待办列表",
                "GET", "{\"status\":\"pending\"}");
        mcpGatewayService.seedTool("mcp-3", "approve_task", "审批通过指定任务",
                "POST", "{\"task_id\":\"OA-1024\",\"opinion\":\"同意\"}");
        mcpGatewayService.seedTool("mcp-3", "reject_task", "驳回指定任务并填写原因",
                "POST", "{\"task_id\":\"OA-1024\",\"reason\":\"材料不完整\"}");
        mcpGatewayService.seedTool("mcp-3", "query_flow", "查询审批流节点与流转记录",
                "GET", "{\"instance_id\":\"OA-INS-88\"}");
        mcpGatewayService.seedTool("mcp-3", "get_todo_detail", "查询待办详情与附件",
                "GET", "{\"task_id\":\"OA-1024\"}");

        // 文档系统：SSE 传输，用于验证「待接入」错误口径
        mcpGatewayService.seedService("mcp-4", "文档检索与编辑服务", "doc", "文档系统",
                "SSE", "API Key", "mock://doc", "张敏", "已上架",
                23800, 97.8, 1100, "企业文档检索、读取、创建与导出");
        mcpGatewayService.seedTool("mcp-4", "search_docs", "按关键词检索文档与知识库",
                "GET", "{\"keyword\":\"会议制度\",\"top_k\":5}");
        mcpGatewayService.seedTool("mcp-4", "read_doc", "读取文档正文与元数据",
                "GET", "{\"doc_id\":\"DOC-2026-118\"}");
        mcpGatewayService.seedTool("mcp-4", "create_doc", "在指定目录创建文档",
                "POST", "{\"space\":\"会议管理\",\"title\":\"周会纪要\"}");
        mcpGatewayService.seedTool("mcp-4", "update_doc", "追加或覆盖文档内容",
                "POST", "{\"doc_id\":\"DOC-2026-118\",\"mode\":\"append\"}");
        mcpGatewayService.seedTool("mcp-4", "export_pdf", "将文档导出为 PDF",
                "POST", "{\"doc_id\":\"DOC-2026-118\"}");

        // CRM：客户与商机
        mcpGatewayService.seedService("mcp-5", "CRM 客户数据服务", "crm", "CRM 系统",
                "Streamable HTTP", "mTLS", "mock://crm", "周洁", "已上架",
                12600, 98.2, 960, "客户画像、跟进记录与销售机会查询");
        mcpGatewayService.seedTool("mcp-5", "search_customer", "按名称或统一信用代码检索客户",
                "GET", "{\"keyword\":\"华东制造\"}");
        mcpGatewayService.seedTool("mcp-5", "get_customer", "获取客户画像与联系人",
                "GET", "{\"customer_id\":\"C-88231\"}");
        mcpGatewayService.seedTool("mcp-5", "create_followup", "新增客户跟进记录",
                "POST", "{\"customer_id\":\"C-88231\",\"summary\":\"已完成方案沟通\"}");
        mcpGatewayService.seedTool("mcp-5", "list_opportunities", "查询销售机会与阶段",
                "GET", "{\"owner\":\"zhoujie\"}");
        mcpGatewayService.seedTool("mcp-5", "update_stage", "推进商机阶段",
                "POST", "{\"opportunity_id\":\"OPP-2210\",\"stage\":\"方案确认\"}");

        // 工单系统：调试中，用于验证「未上架不可被工作流调用」的口径
        mcpGatewayService.seedService("mcp-6", "工单系统服务", "ticket", "工单系统",
                "Streamable HTTP", "API Key", "mock://ticket", "周洁", "调试中",
                3200, 96.4, 1240, "工单创建、分派、查询与关闭");
        mcpGatewayService.seedTool("mcp-6", "create_ticket", "创建工单并设置优先级",
                "POST", "{\"title\":\"会议设备故障\",\"priority\":\"高\"}");
        mcpGatewayService.seedTool("mcp-6", "assign_ticket", "将工单派给处理人",
                "POST", "{\"ticket_id\":\"TK-7781\",\"assignee\":\"chenjin\"}");
        mcpGatewayService.seedTool("mcp-6", "query_ticket", "查询工单详情与处理进度",
                "GET", "{\"ticket_id\":\"TK-7781\"}");
        mcpGatewayService.seedTool("mcp-6", "close_ticket", "关闭工单并填写处理结果",
                "POST", "{\"ticket_id\":\"TK-7781\",\"result\":\"已恢复\"}");
        mcpGatewayService.seedTool("mcp-6", "list_my_tickets", "查询我的待处理工单",
                "GET", "{\"status\":\"open\"}");
    }

    /**
     * 智能体种子：以已建工作流为骨架生成一一对应的智能体。
     *
     * <p>「流程即智能体」口径下，智能体与工作流共享名称、归属、优先级与状态，
     * 避免两套台账口径漂移；工作台配置先给空值，由使用方在界面上补充。</p>
     */
    private void seedAgents() {
        int index = 1;
        for (WorkflowEntity wf : workflowRepository.findAll()) {
            AgentEntity agent = new AgentEntity();
            agent.setId("agent-" + index);
            agent.setName(wf.getName());
            agent.setDomain(wf.getDomain());
            agent.setGroup(wf.getDomain());
            agent.setForm("流程执行型");
            // 种子数据同样按统一分类口径落库：职能类为通用智能体，细分行业领域为专业智能体
            agent.setAgentType(AgentCategory.infer(wf.getDomain(), wf.getDomain(), wf.getName()));
            agent.setOwner(wf.getOwner());
            agent.setPriority(wf.getPriority());
            agent.setStatus(wf.getStatus());
            agent.setVersion(wf.getVersion());
            agent.setDescription(wf.getDescription());
            agent.setHitl(wf.isHitl());
            agent.setCalls(wf.getRuns());
            agent.setSuccessRate(wf.getSuccessRate());
            agent.setSatisfaction(95.0);
            agent.setInputsJson("[{\"name\":\"task_input\",\"type\":\"string\",\"required\":true,"
                    + "\"desc\":\"业务任务描述或待处理内容\"}]");
            agent.setCapabilitiesJson("[\"自然语言理解\",\"业务规则校验\",\"结构化结果输出\"]");
            agent.setWorkflowId(wf.getId());
            agent.setVisibleToJson("[\"全员\"]");
            agent.setUsageScopesJson("[\"角色/部门/个人\"]");
            agent.setManageScopesJson("[\"平台管理员/Owner\"]");
            agent.setToolsJson("[]");
            agent.setKnowledgeIdsJson("[]");
            agent.setTenantId(wf.getTenantId());
            agent.setCreatedAt(LocalDateTime.now());
            agent.setUpdatedAt(LocalDateTime.now());
            agentRepository.save(agent);
            index++;
        }
    }

    /**
     * 预置智能体：覆盖 6 种形态中除「流程执行型」之外的代表性场景。
     *
     * <p>与 {@link #seedAgents()} 的关键差异：这里显式写入 prompt、modelId、knowledgeIdsJson，
     * 使智能体在对话与任务链路中真正可用；工作流派生的智能体这三项为空，只能作为台账演示，
     * 会话时会回退平台默认系统提示词。modelId 统一取模型台账主键 m-3，
     * 避免用别名匹配到备用模型（别名随接入配置变化，主键稳定）。</p>
     */
    private void seedAgentPresets() {
        String model = "m-3";
        repairPresetAgentModel();
        String tenant = "t-1";
        String inputs = "[{\"name\":\"task_input\",\"type\":\"string\",\"required\":true,"
                + "\"desc\":\"业务任务描述或待处理内容\"}]";

        // 1) 检索问答型：绑定企业制度与流程库，验证 RAG 知识增强链路
        if (!agentRepository.existsById("agent-preset-1")) {
            AgentEntity kbQa = presetAgent("agent-preset-1", "企业制度问答助手", "知识库问答", "通用智能体",
                    "检索问答型", "P1", model, tenant, inputs);
            kbQa.setDescription("基于企业制度与流程库回答差旅报销、公文流转等制度问题，答案带引用出处。");
            kbQa.setPrompt("你是「企业制度问答助手」。回答必须严格依据检索到的制度片段，"
                    + "先给出结论，再列依据条款；检索不到依据时明确说明「制度库中未收录」，禁止编造金额、时限与审批层级。"
                    + "涉及金额与时限时逐条列明。");
            kbQa.setKnowledgeIdsJson("[\"kb-1\"]");
            kbQa.setCapabilitiesJson("[\"检索增强\",\"制度问答\",\"引用溯源\"]");
            agentRepository.save(kbQa);
        }

        // 2) 内容生成型：无知识库依赖，验证纯生成链路与流式输出
        if (!agentRepository.existsById("agent-preset-2")) {
            AgentEntity writer = presetAgent("agent-preset-2", "周报撰写助手", "办公协作", "通用智能体",
                    "内容生成型", "P2", model, tenant, inputs);
            writer.setDescription("把零散的工作记录整理成结构化周报，包含本周完成、风险与下周计划。");
            writer.setPrompt("你是一位严谨的周报撰写助手。用户会提供零散工作记录，请整理为三段式周报："
                    + "一、本周完成（按项目分组，动词开头，含量化结果）；二、风险与阻塞（无则写「无」）；"
                    + "三、下周计划（每条带预期产出）。不要添加用户未提及的事实，缺失信息用「待补充」标注。");
            writer.setCapabilitiesJson("[\"文本生成\",\"结构化输出\",\"润色改写\"]");
            agentRepository.save(writer);
        }

        // 3) 审核校验型：需要人工确认，验证 HITL 控制闸
        if (!agentRepository.existsById("agent-preset-3")) {
            AgentEntity auditor = presetAgent("agent-preset-3", "合同条款审核员", "合同管理", "通用智能体",
                    "审核校验型", "P0", model, tenant, inputs);
            auditor.setDescription("审查合同关键条款，标注付款、违约、保密等风险点，结论需人工复核后生效。");
            auditor.setPrompt("你是合同条款审核员。逐条审查用户提供的合同文本，按「风险等级（高/中/低）、"
                    + "条款位置、问题描述、修改建议」四列输出。重点关注：付款节点与验收挂钩、违约责任对等性、"
                    + "保密与知识产权归属、争议解决地。不要给出法律意见定论，结尾必须提示「结论需法务人工复核」。");
            auditor.setCapabilitiesJson("[\"合规校验\",\"风险识别\",\"结构化输出\"]");
            auditor.setHitl(true);
            agentRepository.save(auditor);
        }

        // 4) 监测预警型：面向行业场景，验证专业智能体分类与研判输出
        if (!agentRepository.existsById("agent-preset-4")) {
            AgentEntity monitor = presetAgent("agent-preset-4", "生产设备异常研判助手", "智能制造", "专业智能体",
                    "监测预警型", "P1", model, tenant,
                    "[{\"name\":\"alarm_data\",\"type\":\"string\",\"required\":true,"
                            + "\"desc\":\"设备告警信息、指标读数或巡检记录\"}]");
            monitor.setDescription("根据设备告警与指标读数研判故障根因，输出处置建议与升级路径。");
            monitor.setPrompt("你是生产设备异常研判助手。基于用户提供的告警数据，输出："
                    + "一、现象归纳（按设备与时间排序）；二、可能根因（按可能性从高到低，每条附判断依据）；"
                    + "三、立即处置动作（可直接执行的检查项）；四、升级条件（什么情况下必须停机或上报）。"
                    + "不掌握的数据不得臆测，标注「需现场确认」。");
            monitor.setCapabilitiesJson("[\"异常检测\",\"根因分析\",\"处置建议\"]");
            agentRepository.save(monitor);
        }
    }

    /** 预置智能体的公共字段，减少重复设置 */
    private AgentEntity presetAgent(String id, String name, String domain, String agentType,
                                    String form, String priority, String modelId,
                                    String tenantId, String inputsJson) {
        AgentEntity agent = new AgentEntity();
        agent.setId(id);
        agent.setName(name);
        agent.setDomain(domain);
        agent.setGroup(domain);
        agent.setForm(form);
        agent.setAgentType(agentType);
        agent.setOwner("刘董");
        agent.setPriority(priority);
        agent.setStatus("已上线");
        agent.setVersion("v1.0.0");
        agent.setInputsJson(inputsJson);
        agent.setModelId(modelId);
        agent.setToolsJson("[]");
        agent.setKnowledgeIdsJson("[]");
        agent.setVisibleToJson("[\"全员\"]");
        agent.setUsageScopesJson("[\"角色/部门/个人\"]");
        agent.setManageScopesJson("[\"平台管理员/Owner\"]");
        agent.setTenantId(tenantId);
        agent.setCalls(0);
        agent.setSuccessRate(0.0);
        agent.setSatisfaction(0.0);
        agent.setCreatedAt(LocalDateTime.now());
        agent.setUpdatedAt(LocalDateTime.now());
        return agent;
    }

    /**
     * 自愈存量数据：早期种子把预设智能体绑定到别名 deepseek-v3，
     * 该别名在模型台账被改为真实模型名后会查不到，路由降级到备用模型（进而落到演示模式）。
     * 这里把非法绑定统一纠正为 m-3，保证历史数据也能真实调用模型。
     */
    private void repairPresetAgentModel() {
        for (AgentEntity entity : agentRepository.findAll()) {
            String bound = entity.getModelId();
            if (bound == null || bound.isBlank() || "m-3".equals(bound)) {
                continue;
            }
            if (entity.getId() != null && entity.getId().startsWith("agent-preset-")
                    && !bound.startsWith("m-")) {
                entity.setModelId("m-3");
                agentRepository.save(entity);
            }
        }
    }

    /** 构造节点：坐标按 index 横向排布 */
    private WorkflowDsl.DslNode node(String id, String type, String label, double x, double y,
                                     Map<String, Object> config) {
        return new WorkflowDsl.DslNode(id, type, label, x, y, config);
    }

    private WorkflowDsl.DslEdge edge(String id, String source, String target) {
        return new WorkflowDsl.DslEdge(id, source, target, "");
    }

    /** 生成简单线性流程：首节点触发、末节点输出、中间为工具/智能体 */
    private List<WorkflowDsl.DslNode> simpleFlow(String prefix, String[] names) {
        List<WorkflowDsl.DslNode> nodes = new ArrayList<>();
        for (int i = 0; i < names.length; i++) {
            String type = i == 0 ? "trigger" : i == names.length - 1 ? "output" : "agent";
            Map<String, Object> config = i == 0 ? Map.of("triggerType", "手动") : Map.of();
            nodes.add(node(prefix + "-" + i, type, names[i], 40 + i * 220.0,
                    i % 2 == 0 ? 120 : 260, config));
        }
        return nodes;
    }

    /** 线性流程的连线与 simpleFlow 节点一一对应 */
    private List<WorkflowDsl.DslEdge> simpleEdges(String prefix, int size) {
        List<WorkflowDsl.DslEdge> edges = new ArrayList<>();
        for (int i = 0; i < size - 1; i++) {
            edges.add(edge(prefix + "-e" + i, prefix + "-" + i, prefix + "-" + (i + 1)));
        }
        return edges;
    }

    /** simpleFlow 的便捷重载：节点与连线一起生成后直接建流程 */
    private void createWorkflow(String id, String name, String description, String domain, String priority,
                                String status, boolean hitl, String trigger, long runs, double successRate,
                                long avgCostMs, List<WorkflowDsl.DslNode> nodes) {
        String prefix = nodes.isEmpty() ? id : nodes.get(0).id().split("-")[0];
        createWorkflow(id, name, description, domain, priority, status, hitl, trigger, runs,
                successRate, avgCostMs, nodes, simpleEdges(prefix, nodes.size()));
    }

    /**
     * 一致性补齐：状态为「待审核」的工作流/智能体必须存在对应的待审批单。
     *
     * <p>种子数据会预置「待审核」对象，历史库中也可能存在直接改状态而漏建审批单的数据；
     * 若缺少审批单，「我的工作 → 我的审批」与站内通知都不会出现提醒。此处按对象幂等补齐，
     * 申请人口径与业务一致：取对象归属人，避免管理员被判定为自审。</p>
     */
    private int repairPendingApprovals() {
        int repaired = 0;
        for (WorkflowEntity wf : workflowRepository.findAll()) {
            if ("待审核".equals(wf.getStatus()) && !hasPendingApproval("WORKFLOW", wf.getId())) {
                approvalService.createRequest("WORKFLOW", wf.getId(), wf.getName(), wf.getVersion(), null,
                        applicantOf(wf.getOwner()));
                repaired++;
            }
        }
        for (AgentEntity agent : agentRepository.findAll()) {
            if ("待审核".equals(agent.getStatus()) && !hasPendingApproval("AGENT", agent.getId())) {
                approvalService.createRequest("AGENT", agent.getId(), agent.getName(), agent.getVersion(), null,
                        applicantOf(agent.getOwner()));
                repaired++;
            }
        }
        return repaired;
    }

    private boolean hasPendingApproval(String targetType, String targetId) {
        return approvalRepository.existsByTargetTypeAndTargetIdAndStatus(targetType, targetId, "待审批");
    }

    private String applicantOf(String owner) {
        return owner == null || owner.isBlank() ? "系统" : owner;
    }
}

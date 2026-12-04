/**
 * 一期种子数据
 * 说明：所有数据与 PRD 的 9 大业务域 / 57 个场景清单保持一致口径。
 * 一期上线 20 个智能体、10 条工作流、6 个 MCP 服务，其余为二期/三期边界。
 */
import type {
  Agent, AgentForm, Announcement, ApprovalTask, AtomComponent, AuditLog, ChatSession,
  ComponentItem, DeveloperApp, FlowEdge, FlowNode, HitlTask, KnowledgeBase, McpService,
  ModelItem, PermissionItem, Priority, Role, Tenant, User, WorkTask, Workflow
} from '@/types'

const now = '2026-12-04 09:30'

/** 统一构造智能体，减少样板代码 */
function agent(
  id: number, name: string, domain: string, group: string, form: AgentForm,
  owner: string, priority: Priority, status: Agent['status'], calls: number,
  successRate: number, hitl: boolean, description: string, extra: Partial<Agent> = {}
): Agent {
  return {
    id: `agent-${id}`,
    name, domain, group, form, owner, priority, status, hitl,
    version: status === '灰度中' ? 'v1.2' : 'v1.4',
    description,
    calls,
    successRate,
    satisfaction: Number((92 + (id % 7) * 1.1).toFixed(1)),
    updatedAt: '2026-12-03',
    inputs: [
      { name: 'task_input', type: 'string', required: true, desc: '业务任务描述或待处理内容' },
      { name: 'biz_context', type: 'object', required: false, desc: '业务上下文（部门、项目、时间等）' },
      { name: 'attachments', type: 'array', required: false, desc: '关联附件（文档/表格/图片）' }
    ],
    capabilities: ['自然语言理解', '业务规则校验', '结构化结果输出'],
    visibleTo: ['全员'],
    usageScopes: ['角色/部门/个人'],
    manageScopes: ['平台管理员/Owner'],
    ...extra
  }
}

export const SEED_AGENTS: Agent[] = [
  agent(1, '会议通知提醒与回执催办', '会议全流程智能保障', '会议管理', '流程执行型', '王主任', 'P0', '已上线', 12840, 98.6, true,
    '会前分级推送、回执自动核验、未回执分级催办，全程留痕。',
    { workflowId: 'wf-1', capabilities: ['会议通知文案生成', '企业微信分级推送', '回执状态核验', '分级催办', '人工兜底'] }),
  agent(2, '企业知识库智能问答', '知识库与内部智能问答', '知识问答', '检索问答型', '李工', 'P0', '已上线', 32150, 96.2, false,
    '基于 RAG 多路召回与重排，回答带引用溯源，权限隔离。',
    { capabilities: ['混合检索', '重排序', '引用溯源', '多轮追问'] }),
  agent(3, '文档辅助起草', '文档写作与文稿审校', '写作助手', '内容生成型', '张敏', 'P0', '已上线', 8920, 94.1, false,
    '按模板与素材自动生成公文、报告、方案初稿。',
    { capabilities: ['模板匹配', '素材引用', '公文风格生成', '结构校验'] }),
  agent(4, '合同智能审核', '合同、用印与项目全流程留痕', '合同管理', '审核校验型', '赵律', 'P0', '灰度中', 5210, 92.8, true,
    '条款风险识别、偏离提示、用印合规初筛。',
    { capabilities: ['条款抽取', '风险条款识别', '模板偏离比对', '合规初筛'] }),
  agent(5, '多源通知归集与智能分派', '智能通知与跨系统消息中枢', '消息中枢', '流程执行型', '王主任', 'P0', '已上线', 15680, 97.4, false,
    '归集 OA/邮件/企微通知，智能分派责任人并跟踪超期。',
    { workflowId: 'wf-2', capabilities: ['多源消息归集', '意图分类', '责任人匹配', '超期跟踪'] }),
  agent(6, '里程碑看板与任务督办', '任务督办与项目闭环管理', '督办管理', '监测预警型', '陈进', 'P0', '已上线', 6420, 95.0, false,
    '事项跟踪、里程碑预警、超期自动催办。',
    { workflowId: 'wf-9', capabilities: ['里程碑识别', '进度监测', '超期预警', '催办触达'] }),
  agent(7, '客服工单智能处理', '客户服务与品牌舆情', '客户服务', '交互服务型', '周洁', 'P1', '已上线', 9310, 93.5, true,
    '工单自动分类、分派、草拟回复，复杂问题转人工。',
    { workflowId: 'wf-4', capabilities: ['工单分类', '情绪识别', '回复草拟', '转人工'] }),
  agent(8, '格式智能校验', '文档写作与文稿审校', '审校', '审核校验型', '张敏', 'P1', '已上线', 4120, 99.1, false,
    '公文格式、编号、印章位置自动校验。',
    { capabilities: ['版式检测', '编号连续性校验', '印章位置识别', '问题定位'] }),
  agent(9, '舆情监测与预警', '客户服务与品牌舆情', '舆情', '监测预警型', '周洁', 'P1', '灰度中', 2870, 90.2, false,
    '多平台品牌舆情采集、情感分析、分级预警。',
    { workflowId: 'wf-8', capabilities: ['多平台采集', '情感分析', '热度计算', '分级预警'] }),
  agent(10, '新人上岗助手', '知识库与内部智能问答', '培训', '交互服务型', '李工', 'P1', '已上线', 5260, 95.7, false,
    '制度、流程、系统操作随问随答，带培训清单。',
    { capabilities: ['制度问答', '操作指引', '培训计划生成'] }),
  agent(11, '用印智能管控', '合同、用印与项目全流程留痕', '用印', '流程执行型', '赵律', 'P0', '已上线', 1980, 99.6, true,
    '用印申请、审批、登记、留痕全流程管控。',
    { workflowId: 'wf-3', capabilities: ['用印材料核验', '审批流串联', '用印登记', '全程留痕'] }),
  agent(12, '团队周报月报自动生成', '工作记录归集与智能总结', '总结', '内容生成型', '陈进', 'P1', '已上线', 3650, 91.4, false,
    '归集工作记录，自动生成周报月报并推送。',
    { workflowId: 'wf-5', capabilities: ['记录归集', '要点提炼', '周报模板渲染', '定时推送'] }),
  agent(13, '工作日志自动归集', '工作记录归集与智能总结', '日志归集', '内容生成型', '陈进', 'P1', '已上线', 3380, 93.8, false,
    '从 OA、邮件、会议中抽取工作事项，自动生成日报。',
    { capabilities: ['多源抽取', '事项归类', '日报生成'] }),
  agent(14, '项目资料清单化', '合同、用印与项目全流程留痕', '项目留痕', '审核校验型', '赵律', 'P1', '已上线', 2410, 94.6, false,
    '按项目阶段核验资料完整性，缺失项自动提示。',
    { workflowId: 'wf-6', capabilities: ['清单模板匹配', '完整性核验', '缺失项提示'] }),
  agent(15, '公文排版助手', '文档写作与文稿审校', '写作助手', '内容生成型', '张敏', 'P1', '已上线', 3880, 95.2, false,
    '按党政机关公文格式自动排版、编号与目录生成。',
    { capabilities: ['版式套用', '自动编号', '目录生成'] }),
  agent(16, '会议方案自动生成', '会议全流程智能保障', '会议管理', '内容生成型', '王主任', 'P1', '已上线', 2960, 93.1, false,
    '根据会议主题、规格自动生成议程、分工与保障方案。',
    { capabilities: ['议程生成', '分工编排', '保障清单'] }),
  agent(17, '会议语音转写与纪要', '会议全流程智能保障', '纪要转写', '内容生成型', '王主任', 'P0', '已上线', 7640, 96.8, false,
    '实时语音转写，自动生成结构化会议纪要与待办。',
    { capabilities: ['实时转写', '发言人分离', '纪要生成', '待办抽取'] }),
  agent(18, '考核指标监测', '任务督办与项目闭环管理', '考核监测', '监测预警型', '陈进', 'P1', '已上线', 2130, 94.4, false,
    '按考核口径自动汇总指标，异常波动预警。',
    { capabilities: ['指标汇总', '同环比计算', '阈值预警'] }),
  agent(19, '合规台账归集', '人事、行政与合规辅助', '合规台账', '流程执行型', '赵律', 'P1', '已上线', 1870, 97.2, true,
    '合规事项自动归集台账，到期提醒与留痕。',
    { workflowId: 'wf-10', capabilities: ['台账归集', '到期提醒', '留痕归档'] }),
  agent(20, '人事材料辅助', '人事、行政与合规辅助', '人事辅助', '内容生成型', '李工', 'P1', '已上线', 2560, 92.6, false,
    '入职、转正、调岗材料自动生成与清单核验。',
    { capabilities: ['材料模板', '信息填充', '清单核验'] })
]

/** 生成标准节点，保证坐标与配置结构统一 */
function node(id: string, type: FlowNode['type'], label: string, x: number, y: number, config: Record<string, unknown> = {}): FlowNode {
  return { id, type, label, x, y, config }
}

/** 标准「会议通知分级催办」节点集，其余流程复用结构片段 */
const meetingNodes: FlowNode[] = [
  node('start', 'trigger', '手动触发', 40, 220, { triggerType: '手动', schedule: '—' }),
  node('gen', 'agent', '生成通知文案', 250, 110, { agentId: 'agent-1', agentName: '会议通知提醒与回执催办' }),
  node('confirm', 'hitl', '人工确认', 470, 110, { confirmRole: '会议发起人', timeout: 15, escalateTo: '团队负责人', risk: '高' }),
  node('push', 'output', '分级推送', 690, 110, { channel: '企业微信', strategy: '按部门分级' }),
  node('check', 'tool', '回执核验', 690, 300, { service: 'meeting.getReceiptStatus', method: 'MCP' }),
  node('branch', 'control', '条件分支', 900, 220, { expression: '未回执人数 > 0' }),
  node('urge', 'agent', '分级催办', 1110, 110, { agentId: 'agent-1', agentName: '会议通知提醒与回执催办', level: '负责人→分管领导' }),
  node('manual', 'hitl', '人工兜底', 1110, 300, { confirmRole: '会议发起人', timeout: 30, escalateTo: '部门负责人', risk: '高' })
]
const meetingEdges: FlowEdge[] = [
  { id: 'e1', source: 'start', target: 'gen' },
  { id: 'e2', source: 'gen', target: 'confirm' },
  { id: 'e3', source: 'confirm', target: 'push' },
  { id: 'e4', source: 'push', target: 'check' },
  { id: 'e5', source: 'check', target: 'branch' },
  { id: 'e6', source: 'branch', target: 'urge', label: '有未回执' },
  { id: 'e7', source: 'branch', target: 'manual', label: '催办无效' }
]

function workflow(
  id: number, name: string, description: string, domain: string, priority: Priority,
  status: Workflow['status'], nodes: FlowNode[], edges: FlowEdge[], runs: number,
  successRate: number, hitl: boolean, trigger = '手动', avgCostMs = 2400
): Workflow {
  return {
    id: `wf-${id}`, name, description, domain, owner: '王主任', priority, status,
    version: 'v2.1', nodes, edges, runs, successRate, avgCostMs, trigger, hitl,
    updatedAt: '2026-12-03 10:24',
    versions: [
      { version: 'v2.1', savedAt: '2026-12-03 10:24', operator: '王主任', note: '补充人工兜底分支' },
      { version: 'v2.0', savedAt: '2026-11-20 16:10', operator: '王主任', note: '调整分级催办策略' },
      { version: 'v1.0', savedAt: '2026-11-02 09:40', operator: '李工', note: '首个可用版本' }
    ]
  }
}

const simpleFlow = (prefix: string, names: string[]): { nodes: FlowNode[]; edges: FlowEdge[] } => {
  const nodes = names.map((n, i) => node(`${prefix}-${i}`, i === 0 ? 'trigger' : i === names.length - 1 ? 'output' : 'tool', n, 40 + i * 220, i % 2 === 0 ? 120 : 260, {}))
  const edges = names.slice(1).map((_, i) => ({ id: `${prefix}-e${i}`, source: `${prefix}-${i}`, target: `${prefix}-${i + 1}` }))
  return { nodes, edges }
}

const f2 = simpleFlow('f2', ['Webhook 事件', '归集消息', '意图分类', '匹配责任人', '创建待办', '通知推送'])
const f3 = simpleFlow('f3', ['手动触发', '材料核验', '条款审核', '人工确认', '用印登记', '回写 OA'])
const f4 = simpleFlow('f4', ['工单事件', '情绪识别', '工单分类', '回复草拟', '人工确认', '工单回写'])
const f5 = simpleFlow('f5', ['定时触发', '归集工作记录', 'LLM 汇总', '生成周报', '推送负责人'])
const f6 = simpleFlow('f6', ['手动触发', '读取项目资料', '清单核验', '缺失项提示', '结果回写'])
const f7 = simpleFlow('f7', ['手动触发', '新人画像', '检索制度', '生成培训清单', '推送学习任务'])
const f8 = simpleFlow('f8', ['定时触发', '舆情采集', '情感分析', '热度计算', '分级预警'])
const f9 = simpleFlow('f9', ['定时触发', '拉取里程碑', '计算偏差', '超期识别', '催办通知'])
const f10 = simpleFlow('f10', ['手动触发', '合规事项归集', '台账生成', '风险确认', '归档留痕'])

export const SEED_WORKFLOWS: Workflow[] = [
  workflow(1, '会议通知分级催办流程', '会前分级推送、回执核验、未回执分级催办与人工兜底', '会议全流程智能保障', 'P0', '已上线', meetingNodes, meetingEdges, 1280, 98.2, true, '手动 / 定时', 2400),
  workflow(2, '多源通知归集与智能分派流程', '归集 OA、邮件、企微通知并智能分派责任人', '智能通知与跨系统消息中枢', 'P0', '已上线', f2.nodes, f2.edges, 2400, 97.1, false, 'Webhook', 1500),
  workflow(3, '合同审核与用印审批流程', '合同条款审核、人工确认、用印登记与 OA 回写', '合同、用印与项目全流程留痕', 'P0', '灰度中', f3.nodes, f3.edges, 320, 93.4, true, '手动', 5600),
  workflow(4, '客服工单自动分派流程', '工单分类、回复草拟与复杂问题转人工', '客户服务与品牌舆情', 'P1', '已上线', f4.nodes, f4.edges, 1980, 95.0, true, '事件', 1800),
  workflow(5, '周报自动汇总发布流程', '定时归集工作记录并生成周报推送', '工作记录归集与智能总结', 'P1', '已上线', f5.nodes, f5.edges, 640, 96.7, false, '定时 Cron', 3200),
  workflow(6, '项目资料清单核验流程', '按阶段核验项目资料完整性', '合同、用印与项目全流程留痕', 'P1', '已上线', f6.nodes, f6.edges, 410, 94.2, false, '手动', 2100),
  workflow(7, '新人入职引导流程', '按岗位生成培训清单并跟踪学习', '知识库与内部智能问答', 'P1', '已上线', f7.nodes, f7.edges, 260, 95.8, false, '手动', 1900),
  workflow(8, '舆情监测预警流程', '多平台舆情采集、情感分析与分级预警', '客户服务与品牌舆情', 'P1', '灰度中', f8.nodes, f8.edges, 180, 90.8, false, '定时', 2800),
  workflow(9, '任务超期督办流程', '里程碑偏差识别与自动催办', '任务督办与项目闭环管理', 'P0', '已上线', f9.nodes, f9.edges, 530, 96.1, false, '定时', 1400),
  workflow(10, '合规风险初筛流程', '合规事项归集、风险确认与归档', '人事、行政与合规辅助', 'P1', '待审核', f10.nodes, f10.edges, 60, 92.0, true, '手动', 3600)
]

export const SEED_COMPONENTS: ComponentItem[] = [
  { id: 'cp-1', name: 'RAG 检索组件', category: 'RAG', version: 'v1.4.0', description: '向量 + BM25 混合召回，支持重排与引用溯源。', dependencies: ['bge-m3', 'bge-reranker-v2-m3'], calls: 128400, successRate: 99.2, status: '已上架', updatedAt: '2026-11-28' },
  { id: 'cp-2', name: 'MCP 工具适配器', category: '工具适配', version: 'v1.2.1', description: '统一封装 MCP 工具调用、参数映射与错误重试。', dependencies: ['MCP Go SDK'], calls: 86200, successRate: 98.7, status: '已上架', updatedAt: '2026-11-30' },
  { id: 'cp-3', name: 'HITL 人工确认组件', category: 'HITL', version: 'v1.3.0', description: '高风险动作强制确认，支持超时升级与全程留痕。', dependencies: ['工作流引擎'], calls: 12400, successRate: 100, status: '已上架', updatedAt: '2026-12-01' },
  { id: 'cp-4', name: 'PII 脱敏组件', category: '安全脱敏', version: 'v1.1.2', description: '身份证、手机号、银行卡自动识别与脱敏。', dependencies: ['正则词库', 'NER 模型'], calls: 45600, successRate: 99.6, status: '已上架', updatedAt: '2026-11-22' },
  { id: 'cp-5', name: '敏感词过滤组件', category: '安全脱敏', version: 'v1.2.0', description: '内置词库 + 自定义词库，支持拦截、替换与告警。', dependencies: ['敏感词库'], calls: 67200, successRate: 99.8, status: '已上架', updatedAt: '2026-11-25' },
  { id: 'cp-6', name: '操作留痕组件', category: '留痕审计', version: 'v1.1.0', description: '全量操作日志采集，链式哈希防篡改。', dependencies: ['ELK', '对象存储'], calls: 214000, successRate: 100, status: '已上架', updatedAt: '2026-11-19' },
  { id: 'cp-7', name: '文档解析组件', category: '多模态', version: 'v1.0.3', description: 'Word/PDF/图片解析，输出结构化文本与表格。', dependencies: ['MinerU', 'PaddleOCR'], calls: 23800, successRate: 97.4, status: '已上架', updatedAt: '2026-11-16' },
  { id: 'cp-8', name: '企业微信消息组件', category: '工具适配', version: 'v1.2.0', description: '消息卡片、分级推送、回执查询。', dependencies: ['企业微信 API'], calls: 58200, successRate: 99.1, status: '已上架', updatedAt: '2026-11-27' },
  { id: 'cp-9', name: 'OCR 识别组件', category: '多模态', version: 'v1.0.0', description: '扫描件与图片文字识别，支持表格与手写体。', dependencies: ['PaddleOCR'], calls: 9600, successRate: 96.2, status: '待上架', updatedAt: '2026-12-02' },
  { id: 'cp-10', name: '变量映射组件', category: '工具适配', version: 'v1.0.2', description: '上游输出到下游入参的路径映射与类型转换。', dependencies: ['JSON Schema'], calls: 34100, successRate: 99.5, status: '已上架', updatedAt: '2026-11-21' },
  { id: 'cp-11', name: '审批流适配组件', category: '工具适配', version: 'v1.1.1', description: '对接 OA 审批，支持发起、催办与结果回查。', dependencies: ['OA 系统'], calls: 18700, successRate: 98.3, status: '已上架', updatedAt: '2026-11-18' },
  { id: 'cp-12', name: '内容审核组件', category: '安全脱敏', version: 'v0.9.0', description: '文本/图片多模态违规内容识别与分级。', dependencies: ['内容安全模型'], calls: 4200, successRate: 95.1, status: '待上架', updatedAt: '2026-12-02' }
]

export const SEED_ATOMS: AtomComponent[] = [
  { id: 'at-1', name: '文件转换', category: '知识问答', engine: 'LibreOffice / Pandoc / MinerU', description: 'Word↔PDF↔Markdown↔HTML 互转，保留版式与元数据。', version: 'v1.2.0', calls: 18200, p95: 1800, successRate: 98.9, status: '可用' },
  { id: 'at-2', name: '知识检索', category: '知识问答', engine: 'Milvus + ES + bge-reranker', description: '多路召回与精排，返回带引用溯源的片段。', version: 'v1.4.0', calls: 96300, p95: 680, successRate: 99.3, status: '可用' },
  { id: 'at-3', name: '文本生成', category: '内容生成', engine: 'Qwen / GLM / DeepSeek', description: '通用文案、摘要、改写、翻译与结构化抽取。', version: 'v1.5.0', calls: 248000, p95: 2400, successRate: 99.0, status: '可用' },
  { id: 'at-4', name: 'OCR', category: '审核检测', engine: 'PaddleOCR', description: '图片/扫描件文字识别，支持表格、手写与多语种。', version: 'v1.1.0', calls: 21400, p95: 1500, successRate: 96.8, status: '可用' },
  { id: 'at-5', name: '内容审核', category: '审核检测', engine: '内容安全模型 + 敏感词库', description: '文本、图片、音频、视频多模态违规内容识别与分级。', version: 'v1.0.1', calls: 15800, p95: 900, successRate: 95.9, status: '灰度' },
  { id: 'at-6', name: '数学计算', category: '数据分析', engine: 'SymPy / NumPy', description: '复杂公式、统计指标与方程求解，避免大模型算错。', version: 'v1.0.0', calls: 6400, p95: 320, successRate: 99.8, status: '可用' },
  { id: 'at-7', name: '表格分析', category: '数据分析', engine: 'Pandas + 代码解释器', description: 'Excel/CSV 趋势、异常、归因与透视分析。', version: 'v1.1.2', calls: 12800, p95: 2100, successRate: 97.6, status: '可用' },
  { id: 'at-8', name: '报告生成', category: '数据分析', engine: '分析引擎 + 模板渲染 + 图表库', description: '基于数据自动生成结构化分析报告（图表 + 结论）。', version: 'v1.0.4', calls: 8900, p95: 3400, successRate: 96.4, status: '可用' },
  { id: 'at-9', name: '文生图', category: '内容生成', engine: 'Stable Diffusion / 通义万相', description: '按文本描述生成图片，支持多风格与尺寸。', version: 'v0.9.0', calls: 1200, p95: 6800, successRate: 94.2, status: '维护中' },
  { id: 'at-10', name: '图生视频', category: '内容生成', engine: 'CogVideo / 可灵', description: '静态图片动态化生成短视频。', version: 'v0.8.0', calls: 260, p95: 42000, successRate: 91.0, status: '维护中' },
  { id: 'at-11', name: '数字人', category: '内容生成', engine: 'TTS + 唇形驱动 + 形象渲染', description: '文本/语音驱动虚拟人播报，支持形象与音色定制。', version: 'v0.9.1', calls: 480, p95: 9600, successRate: 93.5, status: '维护中' },
  { id: 'at-12', name: '目标检测', category: '审核检测', engine: 'YOLO / RT-DETR', description: '图像/视频中特定目标检测与定位。', version: 'v0.8.2', calls: 860, p95: 1200, successRate: 95.2, status: '维护中' }
]

export const SEED_KNOWLEDGE: KnowledgeBase[] = [
  { id: 'kb-1', name: '企业制度与流程库', owner: '李工', department: '综合管理部', docs: 486, chunks: 12840, vectorized: true, retrieval: '混合检索', visibility: '内部', updatedAt: '2026-12-03', boundAgents: 8 },
  { id: 'kb-2', name: '会议管理制度库', owner: '王主任', department: '办公室', docs: 96, chunks: 1284, vectorized: true, retrieval: '混合检索', visibility: '内部', updatedAt: '2026-12-02', boundAgents: 3 },
  { id: 'kb-3', name: '历史会议纪要库', owner: '王主任', department: '办公室', docs: 1240, chunks: 38600, vectorized: true, retrieval: '向量检索', visibility: '内部', updatedAt: '2026-12-01', boundAgents: 2 },
  { id: 'kb-4', name: '合同模板与条款库', owner: '赵律', department: '法务部', docs: 218, chunks: 6420, vectorized: true, retrieval: '混合检索', visibility: '机密', updatedAt: '2026-11-30', boundAgents: 2 },
  { id: 'kb-5', name: '人事政策库', owner: '李工', department: '人力资源部', docs: 156, chunks: 4180, vectorized: true, retrieval: '混合检索', visibility: '内部', updatedAt: '2026-11-29', boundAgents: 3 },
  { id: 'kb-6', name: '客服话术与工单库', owner: '周洁', department: '客户服务部', docs: 362, chunks: 9210, vectorized: false, retrieval: '关键词检索', visibility: '内部', updatedAt: '2026-11-28', boundAgents: 2 }
]

export const SEED_MODELS: ModelItem[] = [
  { id: 'm-1', provider: '阿里云', name: 'Qwen-Max', contextWindow: '128K', capabilities: ['文本生成', 'Function Calling', '推理'], priceIn: 0.02, priceOut: 0.06, status: '启用', privateDeploy: false, compliance: '境内', callsToday: 12840, avgLatency: 1450 },
  { id: 'm-2', provider: '智谱 AI', name: 'GLM-4-Plus', contextWindow: '128K', capabilities: ['文本生成', 'Function Calling', '视觉理解'], priceIn: 0.05, priceOut: 0.05, status: '启用', privateDeploy: false, compliance: '境内', callsToday: 7620, avgLatency: 1320 },
  { id: 'm-3', provider: 'DeepSeek', name: 'DeepSeek-V3', contextWindow: '64K', capabilities: ['文本生成', '推理', '代码'], priceIn: 0.001, priceOut: 0.002, status: '启用', privateDeploy: false, compliance: '境内', callsToday: 21400, avgLatency: 980 },
  { id: 'm-4', provider: '本地 vLLM', name: 'Qwen2.5-72B', contextWindow: '32K', capabilities: ['文本生成', 'Function Calling'], priceIn: 0, priceOut: 0, status: '启用', privateDeploy: true, compliance: '境内', callsToday: 9820, avgLatency: 760 },
  { id: 'm-5', provider: '本地 vLLM', name: 'Qwen2.5-VL-7B', contextWindow: '32K', capabilities: ['视觉理解', '文本生成'], priceIn: 0, priceOut: 0, status: '启用', privateDeploy: true, compliance: '境内', callsToday: 3100, avgLatency: 1120 },
  { id: 'm-6', provider: '阿里云', name: 'text-embedding-v3', contextWindow: '8K', capabilities: ['Embedding'], priceIn: 0.0007, priceOut: 0, status: '启用', privateDeploy: false, compliance: '境内', callsToday: 86400, avgLatency: 180 },
  { id: 'm-7', provider: '本地', name: 'bge-reranker-v2-m3', contextWindow: '8K', capabilities: ['Rerank'], priceIn: 0, priceOut: 0, status: '启用', privateDeploy: true, compliance: '境内', callsToday: 42800, avgLatency: 240 },
  { id: 'm-8', provider: 'OpenAI', name: 'GPT-4o', contextWindow: '128K', capabilities: ['文本生成', '视觉理解', 'Function Calling'], priceIn: 0.18, priceOut: 0.72, status: '禁用', privateDeploy: false, compliance: '禁止机密数据', callsToday: 0, avgLatency: 1600 },
  { id: 'm-9', provider: '本地 vLLM', name: 'Qwen2.5-14B-Instruct', contextWindow: '32K', capabilities: ['文本生成'], priceIn: 0, priceOut: 0, status: '维护中', privateDeploy: true, compliance: '境内', callsToday: 0, avgLatency: 0 }
]

export const SEED_MCP: McpService[] = [
  { id: 'mcp-1', name: '企业微信消息服务', system: '企业微信', transport: 'Streamable HTTP', auth: 'API Key', tools: 8, status: '已上架', calls: 86400, successRate: 99.4, p95: 620, owner: '王主任' },
  { id: 'mcp-2', name: '会议系统服务', system: '会议系统', transport: 'Streamable HTTP', auth: 'OAuth2', tools: 6, status: '已上架', calls: 34200, successRate: 98.9, p95: 880, owner: '王主任' },
  { id: 'mcp-3', name: 'OA 待办与审批服务', system: 'OA 系统', transport: 'Streamable HTTP', auth: 'OAuth2', tools: 12, status: '已上架', calls: 58600, successRate: 99.1, p95: 740, owner: '陈进' },
  { id: 'mcp-4', name: '文档检索与编辑服务', system: '文档系统', transport: 'SSE', auth: 'API Key', tools: 9, status: '已上架', calls: 23800, successRate: 97.8, p95: 1100, owner: '张敏' },
  { id: 'mcp-5', name: 'CRM 客户数据服务', system: 'CRM 系统', transport: 'Streamable HTTP', auth: 'mTLS', tools: 7, status: '已上架', calls: 12600, successRate: 98.2, p95: 960, owner: '周洁' },
  { id: 'mcp-6', name: '工单系统服务', system: '工单系统', transport: 'Streamable HTTP', auth: 'API Key', tools: 5, status: '调试中', calls: 3200, successRate: 96.4, p95: 1240, owner: '周洁' }
]

/** 演示环境初始密码：真实环境由 Keycloak / 企业统一身份校验，不在前端保存密码 */
export const INITIAL_PASSWORD = 'Omni@2026'

/** 权限点目录：菜单 / 使用 / 管理三类，权限管理页按模块分组展示 */
export const SEED_PERMISSIONS: PermissionItem[] = [
  { key: 'menu:home', name: '首页', type: '菜单', module: '工作台', description: '访问控制台首页与个人待办聚合' },
  { key: 'menu:square', name: '智能体广场', type: '菜单', module: '工作台', description: '浏览、检索与订阅智能体' },
  { key: 'menu:work', name: '我的工作', type: '菜单', module: '工作台', description: '会话、任务、审批与 HITL 待确认' },
  { key: 'menu:create', name: '创建中心', type: '菜单', module: '工作台', description: '智能体、工作流、组件与知识库生产' },
  { key: 'menu:govern', name: '治理中心', type: '菜单', module: '工作台', description: '数据分级、密钥、敏感词与审计' },
  { key: 'menu:operate', name: '运营中心', type: '菜单', module: '工作台', description: '用量、SLA、公告与培训' },
  { key: 'menu:developer', name: '开发者中心', type: '菜单', module: '工作台', description: '第三方应用纳管与审核' },
  { key: 'menu:system', name: '系统管理', type: '菜单', module: '工作台', description: '仅超级管理员可访问的系统配置入口' },
  { key: 'use:agents', name: '调用智能体', type: '使用', module: '使用权限', description: '发起会话与执行智能体任务' },
  { key: 'use:knowledge', name: '知识库检索', type: '使用', module: '使用权限', description: '检索授权范围内的知识库' },
  { key: 'use:dashboard', name: '数据大屏', type: '使用', module: '使用权限', description: '查看运营指标与大屏' },
  { key: 'use:audit', name: '查看审计', type: '使用', module: '使用权限', description: '只读查看审计日志与风险看板' },
  { key: 'manage:agents', name: '智能体与工作流', type: '管理', module: '管理权限', description: '创建、编排、发布与下架' },
  { key: 'manage:knowledge', name: '知识库', type: '管理', module: '管理权限', description: '新建知识库、导入文档与检索测试' },
  { key: 'manage:components', name: '组件与原子', type: '管理', module: '管理权限', description: '维护公共组件与原子组件' },
  { key: 'manage:mcp', name: 'MCP 服务', type: '管理', module: '管理权限', description: '注册、调试与停用 MCP 服务' },
  { key: 'manage:models', name: '模型', type: '管理', module: '管理权限', description: '模型台账、启停与路由策略' },
  { key: 'manage:users', name: '用户管理', type: '管理', module: '管理权限', description: '创建用户、分配角色与启停账号' },
  { key: 'manage:roles', name: '角色管理', type: '管理', module: '管理权限', description: '维护角色与授权范围' },
  { key: 'manage:tenants', name: '租户管理', type: '管理', module: '管理权限', description: '新建租户、套餐与席位管理' },
  { key: 'manage:audit', name: '审计策略', type: '管理', module: '管理权限', description: '配置审计留存与告警策略' },
  { key: 'manage:secrets', name: '密钥', type: '管理', module: '管理权限', description: '平台凭据轮换与托管' },
  { key: 'manage:announcements', name: '公告', type: '管理', module: '管理权限', description: '发布平台公告与版本通知' },
  { key: 'manage:apps', name: '开发者应用', type: '管理', module: '管理权限', description: '第三方应用审核与上下架' }
]

const ALL_PERMISSIONS = SEED_PERMISSIONS.map(p => p.key)

export const SEED_ROLES: Role[] = [
  {
    key: 'admin', name: '超级管理员', description: '平台最高权限，独占系统管理；负责租户、用户、角色、权限与全局配置',
    usage: ['全部智能体调用', '知识库检索', '数据大屏查看', '审计日志查看'],
    manage: ['租户管理', '用户管理', '角色管理', '权限管理', '密钥', 'MCP 服务', '模型', '智能体/工作流', '知识库', '组件', '公告'],
    modules: ['home', 'square', 'work', 'create', 'govern', 'operate', 'developer', 'system'],
    permissions: ALL_PERMISSIONS
  },
  {
    key: 'developer', name: '智能体开发者', description: '智能体/工作流/组件创建与发布（限本租户）',
    usage: ['全部智能体调用', '知识库检索'],
    manage: ['智能体创建', '工作流编排', '组件管理', '知识库管理', '我的草稿'],
    modules: ['home', 'square', 'work', 'create'],
    permissions: ['menu:home', 'menu:square', 'menu:work', 'menu:create', 'use:agents', 'use:knowledge', 'manage:agents', 'manage:knowledge', 'manage:components', 'manage:mcp', 'manage:models']
  },
  {
    key: 'user', name: '普通用户', description: '仅使用智能体与查看个人工作',
    usage: ['全部智能体调用', '知识库检索', '我的会话/任务/反馈'],
    manage: [],
    modules: ['home', 'square', 'work'],
    permissions: ['menu:home', 'menu:square', 'menu:work', 'use:agents', 'use:knowledge']
  },
  {
    key: 'operator', name: '生态运营', description: '第三方开发者与智能体审核、计量结算、租户运营',
    usage: ['全部智能体调用', '数据大屏查看'],
    manage: ['租户运营', '用量报表', '开发者审核', '公告管理'],
    modules: ['home', 'square', 'work', 'operate', 'developer'],
    permissions: ['menu:home', 'menu:square', 'menu:work', 'menu:operate', 'menu:developer', 'use:agents', 'use:dashboard', 'manage:announcements', 'manage:apps']
  },
  {
    key: 'auditor', name: '审计员', description: '只读查看审计日志与风险看板',
    usage: ['审计日志查看', '风险看板查看', '数据大屏查看'],
    manage: ['审计策略配置'],
    modules: ['home', 'govern'],
    permissions: ['menu:home', 'menu:govern', 'use:audit', 'use:dashboard', 'manage:audit']
  }
]

export const SEED_USERS: User[] = [
  { id: 'u-1', name: '刘董', account: 'liudong', department: '董事会', role: 'admin', status: '启用', lastLogin: '2026-12-04 09:12', tenantId: 't-1' },
  { id: 'u-2', name: '王主任', account: 'wangzhuren', department: '办公室', role: 'developer', status: '启用', lastLogin: '2026-12-04 08:56', tenantId: 't-1' },
  { id: 'u-3', name: '李工', account: 'ligong', department: '信息技术部', role: 'developer', status: '启用', lastLogin: '2026-12-04 09:05', tenantId: 't-1' },
  { id: 'u-4', name: '张敏', account: 'zhangmin', department: '综合管理部', role: 'developer', status: '启用', lastLogin: '2026-12-03 17:40', tenantId: 't-1' },
  { id: 'u-5', name: '赵律', account: 'zhaolv', department: '法务部', role: 'developer', status: '启用', lastLogin: '2026-12-03 16:22', tenantId: 't-1' },
  { id: 'u-6', name: '陈进', account: 'chenjin', department: '运营管理部', role: 'operator', status: '启用', lastLogin: '2026-12-04 08:30', tenantId: 't-2' },
  { id: 'u-7', name: '周洁', account: 'zhoujie', department: '客户服务部', role: 'user', status: '启用', lastLogin: '2026-12-03 15:18', tenantId: 't-3' },
  { id: 'u-8', name: '孙审', account: 'sunsh', department: '审计部', role: 'auditor', status: '启用', lastLogin: '2026-12-02 11:06', tenantId: 't-1' }
]

export const SEED_SESSIONS: ChatSession[] = [
  {
    id: 'cs-1', agentId: 'agent-2', agentName: '企业知识库智能问答', title: '差旅报销标准与流程',
    updatedAt: '2026-12-04 09:21', status: '进行中',
    messages: [
      { role: 'user', content: '出差住宿标准是多少？', time: '09:20' },
      { role: 'assistant', content: '根据《差旅管理办法 v3.2》第 12 条：一线城市住宿标准为 600 元/晚，二线城市 450 元/晚，其他城市 350 元/晚。\n\n引用：[差旅管理办法 v3.2 · 第12条]（企业制度与流程库）', time: '09:20' },
      { role: 'user', content: '超标需要什么审批？', time: '09:21' }
    ]
  },
  {
    id: 'cs-2', agentId: 'agent-1', agentName: '会议通知提醒与回执催办', title: '季度经营分析会通知',
    updatedAt: '2026-12-04 08:52', status: '进行中',
    messages: [
      { role: 'user', content: '为季度经营分析会生成明日会议通知，24 人，5 人未确认。', time: '08:52' },
      { role: 'assistant', content: '已生成通知文案，并识别 5 名未确认人员。发送前需经「会议发起人」人工确认。', time: '08:52' }
    ]
  },
  {
    id: 'cs-3', agentId: 'agent-3', agentName: '文档辅助起草', title: '年度工作总结初稿', updatedAt: '2026-12-02 16:40', status: '已结束',
    messages: [{ role: 'user', content: '按部门模板起草年度工作总结。', time: '16:38' }]
  }
]

export const SEED_TASKS: WorkTask[] = [
  { id: 'task-1', workflowId: 'wf-1', workflowName: '会议通知分级催办流程', status: '待确认', startedAt: '2026-12-04 08:50', duration: '2m 14s', currentNode: '人工确认', initiator: '王主任' },
  { id: 'task-2', workflowId: 'wf-5', workflowName: '周报自动汇总发布流程', status: '成功', startedAt: '2026-12-04 08:00', duration: '3m 02s', currentNode: '已结束', initiator: '系统定时' },
  { id: 'task-3', workflowId: 'wf-3', workflowName: '合同审核与用印审批流程', status: '运行中', startedAt: '2026-12-04 09:18', duration: '1m 06s', currentNode: '条款审核', initiator: '赵律' },
  { id: 'task-4', workflowId: 'wf-2', workflowName: '多源通知归集与智能分派流程', status: '成功', startedAt: '2026-12-04 07:30', duration: '46s', currentNode: '已结束', initiator: '系统事件' },
  { id: 'task-5', workflowId: 'wf-8', workflowName: '舆情监测预警流程', status: '失败', startedAt: '2026-12-03 23:00', duration: '12s', currentNode: '舆情采集', initiator: '系统定时' }
]

export const SEED_HITL: HitlTask[] = [
  { id: 'hitl-1', title: '对外发送会议通知前确认', agentName: '会议通知提醒与回执催办', workflowName: '会议通知分级催办流程', risk: '高', applicant: '王主任', createdAt: '2026-12-04 08:50', deadline: '2026-12-04 09:05', payload: '通知对象 24 人，未确认 5 人，拟通过企业微信分级推送。', status: '待确认' },
  { id: 'hitl-2', title: '合同用印前合规确认', agentName: '用印智能管控', workflowName: '合同审核与用印审批流程', risk: '高', applicant: '赵律', createdAt: '2026-12-04 09:12', deadline: '2026-12-04 09:42', payload: '合同编号 HT-2026-1204，金额 86 万元，条款偏离 1 处。', status: '待确认' },
  { id: 'hitl-3', title: '客服工单回复内容确认', agentName: '客服工单智能处理', workflowName: '客服工单自动分派流程', risk: '中', applicant: '周洁', createdAt: '2026-12-04 09:20', deadline: '2026-12-04 09:50', payload: '客户投诉物流延迟，拟回复补偿方案。', status: '待确认' },
  { id: 'hitl-4', title: '合规风险线索处置确认', agentName: '合规台账归集', workflowName: '合规风险初筛流程', risk: '高', applicant: '赵律', createdAt: '2026-12-03 16:00', deadline: '2026-12-03 16:30', payload: '识别风险线索 2 条，建议转合规专员复核。', status: '已确认' }
]

export const SEED_APPROVALS: ApprovalTask[] = [
  { id: 'ap-1', title: '合同智能审核 v1.3 发布申请', category: '智能体发布', applicant: '赵律', createdAt: '2026-12-04 08:40', status: '待审批' },
  { id: 'ap-2', title: '舆情监测与预警 灰度放量至 50%', category: '灰度发布', applicant: '周洁', createdAt: '2026-12-03 17:20', status: '待审批' },
  { id: 'ap-3', title: '合同模板与条款库 机密库授权', category: '数据授权', applicant: '张敏', createdAt: '2026-12-03 15:10', status: '已通过' },
  { id: 'ap-4', title: '客服话术库 新增数据源接入', category: '知识库接入', applicant: '周洁', createdAt: '2026-12-02 14:00', status: '已驳回' }
]

const auditSeeds: [string, string, string, string, AuditLog['resourceType'], AuditLog['result'], string][] = [
  ['09:21', '王主任', '执行工作流', '会议通知分级催办流程', '工作流', '成功', 'wf-1 · 执行至人工确认节点'],
  ['09:12', '赵律', '提交人工确认', '合同用印前合规确认', '工作流', '成功', 'hitl-2 · 待审批'],
  ['09:05', '李工', '发布智能体', '企业知识库智能问答', '智能体', '成功', 'v1.4 → 灰度 100%'],
  ['08:58', '刘董', '分配角色权限', '用户 周洁', '用户', '成功', '授予 普通用户 角色'],
  ['08:52', '王主任', '调用智能体', '会议通知提醒与回执催办', '智能体', '成功', '生成通知文案'],
  ['08:40', '赵律', '创建版本', '合同智能审核', '智能体', '成功', 'v1.3 草稿'],
  ['08:12', '孙审', '导出审计日志', '近 7 日操作日志', '用户', '成功', '导出 1,284 条'],
  ['07:30', '系统', '执行工作流', '多源通知归集与智能分派流程', '工作流', '成功', 'Webhook 触发'],
  ['23:00', '系统', '执行工作流', '舆情监测预警流程', '工作流', '失败', '舆情采集 MCP 服务超时'],
  ['22:41', '未知账号', '访问机密知识库', '合同模板与条款库', '知识库', '拒绝', '无使用权限，已阻断'],
  ['18:20', '陈进', '查看用量报表', '运营中心 / 用量报表', '用户', '成功', '近 30 日'],
  ['17:40', '张敏', '更新知识库', '企业制度与流程库', '知识库', '成功', '新增文档 12 篇']
]

export const SEED_AUDITS: AuditLog[] = auditSeeds.map((a, i) => ({
  id: `log-${i + 1}`,
  time: `2026-12-${i < 8 ? '04' : '03'} ${a[0]}`,
  actor: a[1],
  action: a[2],
  resource: a[3],
  resourceType: a[4],
  result: a[5],
  ip: `10.20.3.${20 + i}`,
  detail: a[6]
}))

export const SEED_TENANTS: Tenant[] = [
  { id: 't-1', name: '万象智合总部', plan: '旗舰版', seats: 500, usedSeats: 386, calls: 1284000, status: '正常', expireAt: '2027-12-31' },
  { id: 't-2', name: '华东制造事业部', plan: '专业版', seats: 200, usedSeats: 148, calls: 486000, status: '正常', expireAt: '2027-06-30' },
  { id: 't-3', name: '华南零售事业部', plan: '专业版', seats: 150, usedSeats: 121, calls: 362000, status: '即将到期', expireAt: '2026-12-31' },
  { id: 't-4', name: '试点客户 · 启明教育', plan: '标准版', seats: 50, usedSeats: 22, calls: 64000, status: '正常', expireAt: '2027-03-31' },
  { id: 't-5', name: '试点客户 · 恒信物流', plan: '标准版', seats: 80, usedSeats: 0, calls: 0, status: '已停用', expireAt: '2026-11-30' }
]

export const SEED_ANNOUNCEMENTS: Announcement[] = [
  { id: 'an-1', title: '万象智合一期正式上线：20 个智能体 + 工作流编排 v2.1', type: '版本更新', publishedAt: '2026-12-04 09:00', publisher: '平台运营组', content: '一期完成智能体广场、工作台、工作流编排、MCP 网关与治理中心建设，欢迎体验并反馈。' },
  { id: 'an-2', title: '高风险动作人工确认（HITL）规范 V1.0 发布', type: '平台公告', publishedAt: '2026-12-02 10:00', publisher: '安全合规组', content: '用印、派单、发布、资金、合规初筛等高风险动作必须插入人工确认节点，未确认不得执行。' },
  { id: 'an-3', title: '12 月平台使用培训：工作流编排实战', type: '培训通知', publishedAt: '2026-12-01 14:00', publisher: '平台运营组', content: '面向业务骨干与开发者，讲解画布编排、变量映射、DSL 导入导出与调试技巧。' }
]

export const SEED_DEVELOPER_APPS: DeveloperApp[] = [
  { id: 'dev-1', name: '财税合规检查助手', developer: '智税科技', certStatus: '已认证', protocol: 'API', status: '已上架', calls: 8600, successRate: 97.8, submittedAt: '2026-11-12' },
  { id: 'dev-2', name: '供应链风险雷达', developer: '链数智能', certStatus: '已认证', protocol: 'MCP Server', status: '灰度上架', calls: 1200, successRate: 96.2, submittedAt: '2026-11-26' },
  { id: 'dev-3', name: '多语种合同翻译', developer: '译达云', certStatus: '审核中', protocol: 'API', status: '待审核', calls: 0, successRate: 0, submittedAt: '2026-12-03' },
  { id: 'dev-4', name: '展会客户线索助手', developer: '会展通', certStatus: '未认证', protocol: 'WebHook', status: '已下架', calls: 320, successRate: 88.4, submittedAt: '2026-10-18' }
]

/** 首页/大屏聚合指标 */
export const PLATFORM_METRICS = {
  agentsOnline: 20,
  agentsTotal: 57,
  workflowsOnline: 8,
  workflowsTotal: 10,
  mcpOnline: 5,
  mcpTotal: 6,
  callsThisMonth: 1284000,
  successRate: 96.8,
  hitlConfirmRate: 100,
  activeUsers: 386,
  costThisMonth: 18640,
  avgLatency: 1240,
  dailyCalls: [
    { date: '11-28', value: 38200 }, { date: '11-29', value: 41600 }, { date: '11-30', value: 39800 },
    { date: '12-01', value: 45200 }, { date: '12-02', value: 47800 }, { date: '12-03', value: 52100 },
    { date: '12-04', value: 48600 }
  ],
  domainDistribution: [
    { name: '会议全流程', value: 28600 }, { name: '知识问答', value: 32150 },
    { name: '通知中枢', value: 15680 }, { name: '客户服务', value: 12180 },
    { name: '任务督办', value: 8550 }, { name: '其他', value: 31240 }
  ]
}

export const SEED_AGENT_GROUPS: Record<string, string[]> = {
  '智能通知与跨系统消息中枢': ['消息中枢', '预警提醒'],
  '工作记录归集与智能总结': ['总结汇报', '日志归集'],
  '合同、用印与项目全流程留痕': ['合同管理', '用印', '项目留痕'],
  '文档写作与文稿审校': ['写作助手', '审校'],
  '会议全流程智能保障': ['会议管理', '通知催办', '纪要转写'],
  '任务督办与项目闭环管理': ['督办管理', '考核监测'],
  '知识库与内部智能问答': ['知识问答', '培训'],
  '人事、行政与合规辅助': ['人事辅助', '合规台账'],
  '客户服务与品牌舆情': ['客户服务', '舆情']
}

export const SEED_META = { now }

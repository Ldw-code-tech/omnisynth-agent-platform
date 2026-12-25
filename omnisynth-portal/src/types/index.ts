/**
 * 万象智合 · 一期核心领域模型
 * 说明：前端仅依赖以下接口契约，后续接入 Spring Boot 服务时保持字段一致即可。
 */

/** 六大形态标签（PRD 4.2.1） */
export type AgentForm = '监测预警型' | '流程执行型' | '内容生成型' | '检索问答型' | '审核校验型' | '交互服务型'

/**
 * 智能体业务分类（与形态无关）：
 * - 通用智能体：合同管理、会议管理、财务管理、人力资源等职能类，以及知识问答等日常辅助场景；
 * - 专业智能体：细分行业领域场景，如医疗、教育、制造、金融、政务、电商等。
 */
export type AgentType = '通用智能体' | '专业智能体'

/** 智能体/工作流统一生命周期状态（流程即智能体） */
export type LifecycleStatus = '草稿' | '待审核' | '灰度中' | '已上线' | '已下线'

export type Priority = 'P0' | 'P1' | 'P2'

export interface Agent {
  id: string
  name: string
  domain: string
  group: string
  form: AgentForm
  /** 业务分类：通用智能体（职能类）/ 专业智能体（细分行业领域） */
  agentType: AgentType
  owner: string
  priority: Priority
  status: LifecycleStatus
  version: string
  description: string
  /** 是否含高风险动作，含则强制 HITL */
  hitl: boolean
  /** 累计调用量 */
  calls: number
  successRate: number
  satisfaction: number
  updatedAt: string
  /** 输入参数示例 */
  inputs: { name: string; type: string; required: boolean; desc: string }[]
  /** 能力清单，用于详情页展示 */
  capabilities: string[]
  /** 关联工作流 ID（可选） */
  workflowId?: string
  /** 可见范围（使用权限） */
  visibleTo: string[]
  /** 使用权限（使用轨） */
  usageScopes: string[]
  /** 管理权限（管理轨） */
  manageScopes: string[]
  /** 工作台编排配置（后端 AgentView 返回） */
  prompt?: string
  modelId?: string
  tools?: string[]
  knowledgeIds?: string[]
  /** 智能体头像 data URI（系统设置中上传），空时按形态渲染默认图标 */
  avatar?: string
  /** 是否已收藏/订阅（后端 AgentView 已返回，回显时需透传） */
  favorite?: boolean
  /** 接入方式：NATIVE 平台创建 / LINK 链接接入 / API 外部 API 接入 */
  accessMode?: 'NATIVE' | 'LINK' | 'API'
  /** 链接接入：落地页地址 */
  externalUrl?: string
  /** API 接入：接口地址 */
  apiBaseUrl?: string
  /** API 协议：OPENAI 兼容 / CUSTOM 自定义 */
  apiProtocol?: string
  /** API 接入：对端模型名 */
  apiModel?: string
  /** API 接入：自定义请求头 JSON（不含密钥） */
  apiHeaders?: string
  /** API 接入：是否已配置密钥（明文永不下发） */
  apiKeyConfigured?: boolean
}

/** 工作流节点类别（PRD 4.2.3.1 七类节点 + 二期知识检索节点） */
export type FlowNodeKind = 'trigger' | 'agent' | 'model' | 'tool' | 'control' | 'hitl' | 'output' | 'knowledge'

export interface FlowNodeConfig {
  /** 模型名 / 工具名 / 知识库 / 条件表达式等，按节点类型解释 */
  [key: string]: unknown
}

export interface FlowNode {
  id: string
  type: FlowNodeKind
  label: string
  /** 画布坐标 */
  x: number
  y: number
  config: FlowNodeConfig
}

export interface FlowEdge {
  id: string
  source: string
  target: string
  label?: string
}

export interface WorkflowVersion {
  version: string
  savedAt: string
  operator: string
  note: string
}

export interface Workflow {
  id: string
  name: string
  description: string
  domain: string
  owner: string
  priority: Priority
  status: LifecycleStatus
  version: string
  nodes: FlowNode[]
  edges: FlowEdge[]
  versions: WorkflowVersion[]
  /** 节点/连线数量：列表接口 WorkflowCardDto 直接返回，不随列表下发节点明细 */
  nodeCount: number
  edgeCount: number
  runs: number
  successRate: number
  avgCostMs: number
  trigger: string
  updatedAt: string
  /** 是否包含人工确认节点 */
  hitl: boolean
}

/** 组件中心 */
/** 技能输入/输出字段（与后端 SkillMeta.SkillField 对齐） */
export interface SkillField {
  name: string
  type: string
  required: boolean
  desc?: string
  example?: string
}

/** 技能元数据（T-M3-01）：挂在组件上，null 即普通组件 */
export interface SkillMeta {
  skill?: boolean
  alias?: string
  triggers?: string[]
  usage?: string
  inputs?: SkillField[]
  outputs?: SkillField[]
  runtime?: 'ATOM' | 'WORKFLOW' | 'TOOL'
  atomId?: string
  workflowId?: string
  toolName?: string
  skillDependencies?: string[]
}

/** 组件升技能 / SKILL.md 导入的返回（T-M3-03） */
export interface SkillImportResult {
  componentId: string
  skillMeta: SkillMeta
  description?: string
  category?: string
  version?: string
  warnings: string[]
}

/** 原子执行结果（T-M3-04）：真实耗时与使用模型，可据此判断是否走了真实链路 */
export interface AtomRunResult {
  atomId: string
  atomName: string
  category: string
  output: Record<string, unknown>
  costMs: number
  modelRef?: string | null
  hitCount: number
}

export interface ComponentItem {
  id: string
  name: string
  category: 'RAG' | '工具适配' | 'HITL' | '安全脱敏' | '多模态' | '留痕审计'
  version: string
  description: string
  dependencies: string[]
  calls: number
  successRate: number
  status: '已上架' | '待上架' | '已下架'
  updatedAt: string
  /** 技能元数据；为空表示普通组件 */
  skillMeta?: SkillMeta | null
}

/** 原子组件库 */
export interface AtomComponent {
  id: string
  name: string
  category: '知识问答' | '内容生成' | '审核检测' | '数据分析'
  engine: string
  description: string
  version: string
  calls: number
  p95: number
  successRate: number
  status: '可用' | '灰度' | '维护中'
}

/** 知识库 */
export interface KnowledgeBase {
  id: string
  name: string
  owner: string
  department: string
  docs: number
  chunks: number
  vectorized: boolean
  retrieval: '混合检索' | '向量检索' | '关键词检索'
  visibility: '公开' | '内部' | '机密'
  updatedAt: string
  boundAgents: number
  /** 以下字段由二期后端返回，Mock 环境可缺省 */
  description?: string
  embeddingModel?: string
  status?: string
  hitRate?: number
  /** ---- M17 追加：切分与向量配置 ---- */
  chunkStrategy?: ChunkStrategy
  chunkSize?: number
  chunkOverlap?: number
  vectorBackend?: 'memory' | 'milvus' | 'pgvector'
  vectorCollection?: string
  /** ---- M17 追加：数据分级与访问控制 ---- */
  secretLevel?: '普通' | '内部' | '机密'
  allowedDepartments?: string
  allowedRoles?: string
  retrieveCount?: number
  hitCount?: number
  lastRetrievedAt?: string
  /** ---- T-KB-14 追加：父子块检索开关 ---- */
  parentChild?: boolean
  /** ---- T-KB-18 追加：当前用户收藏与最近访问时间 ---- */
  favorite?: boolean
  visitedAt?: string
}

/** 切分策略（T-M17-09）：与后端 ChunkStrategies 编码一致 */
export type ChunkStrategy = 'fixed' | 'heading' | 'semantic' | 'table'

/** 外部大模型 */
export interface ModelItem {
  id: string
  provider: string
  name: string
  contextWindow: string
  capabilities: string[]
  priceIn: number
  priceOut: number
  status: '启用' | '禁用' | '维护中' | '已下线'
  privateDeploy: boolean
  /** 配额与用量统计：后端 ModelView 已返回，可能缺省 */
  tokenQuota?: number
  tokensUsed?: number
  tokensIn?: number
  tokensOut?: number
  compliance: '境内' | '需评估' | '禁止机密数据'
  callsToday: number
  avgLatency: number
  /** 以下字段由二期后端返回，Mock 环境可缺省 */
  modelId?: string
  priority?: number
  fallbackModelId?: string
  /** 自定义接入配置（后端返回，密钥仅给掩码） */
  apiFormat?: string
  baseUrl?: string
  modelSeries?: string
  contextWindowIn?: string
  contextWindowOut?: string
  hasApiKey?: boolean
  apiKeyMasked?: string
}

/** 自定义模型接入请求 */
export interface CustomModelPayload {
  provider?: string
  name?: string
  modelId: string
  apiFormat?: string
  baseUrl: string
  apiKey: string
  modelSeries?: string
  contextWindowIn?: string
  contextWindowOut?: string
  capabilities?: string[]
}

/** 模型连通性测试结果 */
export interface ModelConnectionResult {
  ok: boolean
  status: number
  message: string
  latencyMs: number
}

/** 模型调用 Token 使用量 */
export interface ModelChatUsage {
  promptTokens: number
  completionTokens: number
  totalTokens: number
}

/** 模型回答引用的知识片段 */
export interface ModelContextHit {
  kbId: string
  kbName: string
  docName: string
  chunkNo: number
  similarity: number
  text: string
}

/** 模型试跑结果 */
export interface ModelChatResult {
  modelId: string
  modelName: string
  content: string
  /** 模型思考过程（后端已返回，可能为空） */
  thinking?: string
  usage: ModelChatUsage
  latencyMs: number
  fallback: boolean
  attemptedModels: string[]
  contextHits: ModelContextHit[]
}

/* ==========================================================================
 * 智能体调度中心 DTO（与后端 DispatchDtos.java 一一对应）
 * ========================================================================== */

/** 广场可调度智能体：仅已上架，携带极地小队 IP 形象编码 */
export interface DispatchAgentOption {
  id: string
  name: string
  domain: string | null
  groupName: string | null
  form: string | null
  description: string | null
  capabilities: string[]
  workflowId: string | null
  avatarSeries: string | null
  avatarShape: string | null
  avatarPalette: string | null
  avatarSeed: number
  avatarHash: string | null
}

/** 调度项目视图 */
export interface DispatchProjectView {
  id: string
  name: string
  description: string | null
  ownerId: string
  goalJson: string | null
  goalVersion: number
  status: string
  memberCount: number
  agentCount: number
  taskCount: number
  /** 当前用户在项目中的角色：后端可为空 */
  myRole?: string
  createdAt: string
  updatedAt: string
}

/** 项目成员：后端以用户姓名作为 userId */
export interface DispatchMemberView {
  id: string
  projectId: string
  userId: string
  role: string
  createdAt: string
}

/** 项目智能体池成员，含项目内分工与形象快照 */
export interface DispatchProjectAgentView {
  id: string
  projectId: string
  agentId: string
  agentName: string
  domain: string | null
  description: string | null
  capabilities: string[]
  roleName: string
  responsibility: string | null
  status: string
  avatarSeries: string | null
  avatarShape: string | null
  avatarPalette: string | null
  avatarSeed: number
  avatarHash: string | null
}

/** 调度任务视图 */
export interface DispatchTaskView {
  id: string
  projectId: string
  parentId: string | null
  title: string
  payloadJson: string | null
  mode: 'ROLE' | 'DAG'
  assigneeType: 'USER' | 'AGENT'
  /** 负责人 ID：后端可为空（如任务尚未指派） */
  assigneeId?: string
  assigneeName: string | null
  roleCode: string | null
  dependsOn: string[]
  status: string
  workflowId: string | null
  executionId: string | null
  nodeId: string | null
  acceptJson: string | null
  createdBy: string
  createdAt: string
  updatedAt: string
  /** T-M7-03：定时调度配置，全部为空即手动任务 */
  scheduleType?: 'CRON' | 'INTERVAL' | 'ONCE' | null
  cronExpression?: string | null
  intervalSeconds?: number | null
  runAt?: string | null
  scheduleEnabled?: boolean | null
  nextFireAt?: string | null
  lastFireAt?: string | null
  retryCount?: number
  targetType?: string | null
  skillId?: string | null
  workspaceId?: string | null
  scheduleZone?: string | null
}

/** 调度执行时间预览结果 */
export interface DispatchSchedulePreviewView {
  fireTimes: string[]
  nextFireAt: string | null
  zone: string
}

/** 任务沟通/委派/流转事件 */
export interface DispatchEventView {
  id: string
  taskId: string
  type: string
  actorType: string
  actorId: string
  actorName: string | null
  content: string | null
  evidenceJson: string | null
  visibility: string
  createdAt: string
}

/** 工作流节点绑定视图 */
export interface DispatchNodeBindingView {
  id: string
  workflowId: string
  nodeId: string
  agentId: string
  roleCode: string | null
  inputMap: Record<string, unknown>
  outputMap: Record<string, unknown>
  orderNo: number
}

/** 节点绑定保存项 */
export interface DispatchNodeBindingItem {
  nodeId: string
  agentId: string
  roleCode: string
  inputMap: Record<string, unknown>
  outputMap: Record<string, unknown>
}

/** 创建/更新项目请求 */
export interface DispatchSaveProjectRequest {
  name: string
  description?: string | null
  goalJson?: string | null
}

/** 选入项目智能体请求 */
export interface DispatchAddAgentRequest {
  agentId: string
  roleName: string
  responsibility?: string | null
  avatarSeries?: string
  avatarShape?: string
  avatarPalette?: string
  avatarSeed?: number
}

/** 创建调度任务请求 */
export interface DispatchCreateTaskRequest {
  title: string
  payloadJson?: string | null
  mode: 'ROLE' | 'DAG'
  assigneeType: 'USER' | 'AGENT'
  assigneeId: string
  roleCode?: string | null
  dependsOn?: string[]
  workflowId?: string | null
  nodeId?: string | null
  /** T-M7-03：定时调度配置，全部留空即手动任务 */
  scheduleType?: 'CRON' | 'INTERVAL' | 'ONCE' | null
  cronExpression?: string | null
  intervalSeconds?: number | null
  runAt?: string | null
  scheduleEnabled?: boolean | null
  targetType?: string | null
  skillId?: string | null
  workspaceId?: string | null
  scheduleZone?: string | null
}

/** 任务运行返回结果 */
export interface DispatchRunResult {
  executionId: string
  status: string
  message: string | null
}

/* ---------------- 多智能体自主委派（T-M14） ---------------- */

/** 委派台账单条：批次内的一次 agent → agent 派活 */
export interface DispatchDelegationView {
  id: string
  batchNo: number
  depth: number
  fromAgentId: string
  fromAgentName: string
  toAgentId: string
  toAgentName: string
  status: 'PENDING' | 'RUNNING' | 'DONE' | 'FAILED' | string
  resultText: string | null
  tokens: number
  errorMessage: string | null
}

/** 多智能体运行视图 */
export interface DispatchRunView {
  id: string
  taskId: string
  projectId: string
  mode: 'GROUP' | 'SUPERVISOR' | string
  rootAgentId: string | null
  rootAgentName: string
  status: 'RUNNING' | 'SETTLING' | 'DONE' | 'STALLED' | 'CANCELLED' | string
  batchSeq: number
  stallCount: number
  maxDepth: number
  maxAgents: number
  summary: string | null
  delegations: DispatchDelegationView[]
}

/** 任务载荷 AI 解析请求：自然语言描述 + 可选标题与模型 */
export interface DispatchParsePayloadRequest {
  text: string
  title?: string
  modelId?: string
}

/** 任务载荷 AI 解析结果：结构化载荷 JSON、所用模型与解析摘要 */
export interface DispatchPayloadParseResult {
  payloadJson: string
  modelName: string
  summary: string
}

/** 目标阶段（goalJson.stages[] 的前端结构） */
export interface DispatchGoalStage {
  name: string
  detail?: string
  status?: string
  accept?: Record<string, unknown>
}

/** LiteLLM 连通性检查结果 */
export interface ModelPingResult {
  ok: boolean
  mode: string
  baseUrl: string
  modelCount: number
  message: string
}

/** 模型路由总览指标 */
export interface ModelStats {
  total: number
  enabled: number
  callsToday: number
  avgLatency: number
  costToday: number
}

/** MCP 服务 */
export interface McpService {
  id: string
  name: string
  system: string
  transport: 'Streamable HTTP' | 'SSE' | 'stdio'
  auth: 'OAuth2' | 'API Key' | 'mTLS'
  tools: number
  status: '已上架' | '调试中' | '已下架'
  calls: number
  successRate: number
  p95: number
  owner: string
  /** 以下字段由二期后端返回，Mock 环境可缺省 */
  code?: string
  endpoint?: string
  description?: string
  updatedAt?: string
  /** 健康状态：由手动体检或定时巡检刷新 */
  healthStatus?: '健康' | '异常' | '未知'
  lastHealthAt?: string
  healthLatency?: number
  /** 服务来源（T-KB-11）：平台内置 / 外部接入 */
  source?: '平台内置' | '外部接入'
}

/** 用户与 RBAC */
export type RoleKey = 'admin' | 'developer' | 'user' | 'auditor' | 'operator'

export interface Role {
  key: RoleKey
  name: string
  description: string
  /** 使用权限 */
  usage: string[]
  /** 管理权限 */
  manage: string[]
  /** 可见菜单模块（system 仅超级管理员可见） */
  modules: string[]
  /** 细粒度权限点，如 menu:home、manage:users */
  permissions: string[]
}

export interface User {
  id: string
  name: string
  account: string
  department: string
  role: RoleKey
  status: '启用' | '禁用'
  lastLogin: string
  /** 所属租户；超级管理员可为空表示平台级账号 */
  tenantId?: string
  /** 头像 data URI；为空时 UI 回退显示姓名首字 */
  avatar?: string | null
  /** 手机号：用户在「用户信息」弹窗自助维护，可为空 */
  phone?: string | null
}

/** 系统管理：权限点目录 */
export interface PermissionItem {
  key: string
  name: string
  type: '菜单' | '使用' | '管理'
  module: string
  description: string
}

/** 对话消息引用的知识库片段 */
export interface ChatSource {
  kbId?: string
  kbName?: string
  docName?: string
  chunkNo?: number
  similarity?: number
  text?: string
}

/** 对话消息 */
export interface ChatMessage {
  /** 后端消息 ID，消息级操作（反馈 / 重新生成）依赖它 */
  id?: string
  role: 'user' | 'assistant'
  content: string
  time: string
  /** 模型思考过程（流式输出时由 SSE 填充，历史会话同样回放） */
  thinking?: string
  /** 思考过程折叠状态：undefined = 展开；仅流式会话内使用 */
  thinkOpen?: boolean
  /** 标记当前正在打字机流式输出的消息 */
  streaming?: boolean
  /** 本次回复消耗的 tokens */
  tokens?: number
  /** 本次回复耗时（毫秒） */
  latencyMs?: number
  /** 回答引用的知识库片段 */
  sources?: ChatSource[]
  /** 消息反馈：up 点赞 / down 点踩 */
  feedback?: 'up' | 'down' | ''
  /** 点踩原因 */
  feedbackText?: string
  /** 多模态内容片段（T-M5-01）：图片 / 文件 / 语音；纯文本消息为空 */
  parts?: ChatContentPart[]
}

/**
 * 多模态内容片段（T-M5-01）。
 *
 * <p>与服务端 {@code ChatDtos.ContentPart} 字段一一对应，
 * {@code url} 在工作空间附件里是下载地址，本地选择时是 blob 预览地址。</p>
 */
export interface ChatContentPart {
  /** text / image / file / audio */
  type: 'text' | 'image' | 'file' | 'audio'
  /** 文本片段内容，或对附件的一句说明 */
  text?: string | null
  /** 可访问地址（图片 / 音频预览与下载） */
  url?: string | null
  /** 原始文件名 */
  name?: string | null
  /** MIME 类型 */
  mimeType?: string | null
  /** 字节数 */
  size?: number | null
  /** 附件在工作空间内的路径 */
  workspacePath?: string | null
}

/** 我的工作：会话 */
export interface ChatSession {
  id: string
  agentId: string
  agentName: string
  title: string
  updatedAt: string
  messages: ChatMessage[]
  status: '进行中' | '已结束'
}

/** 智能体提示词只读视图 */
export interface AgentPromptView {
  agentId: string
  agentName: string
  modelId: string
  systemPrompt: string
  knowledgeBaseIds: string[]
  /** true 表示智能体未配置提示词，展示的是平台默认人设 */
  inherited: boolean
}

/** 我的工作：任务（工作流执行） */
export interface WorkTask {
  id: string
  workflowId: string
  workflowName: string
  status: '运行中' | '待确认' | '成功' | '失败' | '已取消'
  startedAt: string
  duration: string
  currentNode: string
  initiator: string
}

/** HITL 待确认 */
export interface HitlTask {
  id: string
  title: string
  agentName: string
  workflowName: string
  risk: '高' | '中' | '低'
  applicant: string
  createdAt: string
  deadline: string
  payload: string
  status: '待确认' | '已确认' | '已驳回'
}

export interface ApprovalTask {
  id: string
  targetType: 'AGENT' | 'WORKFLOW'
  targetId: string
  targetName: string
  targetVersion?: string
  applicant: string
  status: '待审批' | '已通过' | '已驳回' | '已撤回'
  reviewer?: string
  reviewedAt?: string
  opinion?: string
  snapshotJson?: string
  createdAt: string
}

/** 审计日志 */
export interface AuditLog {
  id: string
  time: string
  actor: string
  action: string
  resource: string
  resourceType: '智能体' | '工作流' | '知识库' | '模型' | '密钥' | '用户' | 'MCP服务' | '租户' | '角色' | '权限'
  result: '成功' | '失败' | '拒绝'
  ip: string
  detail: string
}

/** 租户 */
export interface Tenant {
  id: string
  name: string
  plan: '标准版' | '专业版' | '旗舰版'
  seats: number
  usedSeats: number
  calls: number
  status: '正常' | '即将到期' | '已停用'
  expireAt: string
}

export interface Announcement {
  id: string
  title: string
  type: '平台公告' | '版本更新' | '培训通知'
  publishedAt: string
  publisher: string
  content: string
}

export interface DeveloperApp {
  id: string
  name: string
  developer: string
  certStatus: '已认证' | '审核中' | '未认证'
  protocol: 'API' | 'MCP Server' | 'WebHook' | 'SDK'
  status: '灰度上架' | '待审核' | '已上架' | '已下架'
  calls: number
  successRate: number
  submittedAt: string
}

/** 租户菜单配置（对静态菜单的覆盖：排序/隐藏/删除/新增） */
export interface MenuConfigItem {
  key: string
  parentKey: string | null
  title: string
  path: string
  icon: string
  module: string
  hidden: boolean
  deleted: boolean
  custom: boolean
  sortOrder: number
}

/* ================================================================
 * 字典管理（系统管理 · 字典管理）
 * ----------------------------------------------------------------
 * 与 omnisynth-server 的 DictDtos 一一对应，字段名保持 camelCase 一致。
 * ================================================================ */

/** 字典类型：一类业务枚举域，字典项挂在其 code 下 */
export interface DictTypeItem {
  id: string
  code: string
  name: string
  description: string
  status: '启用' | '停用'
  itemCount: number
  createdAt: string
  updatedAt: string
}

/** 字典项：同一字典类型下 value 唯一 */
export interface DictEntryItem {
  id: string
  typeCode: string
  label: string
  value: string
  sortOrder: number
  status: '启用' | '停用'
  description: string
  createdAt: string
  updatedAt: string
}

/** 下拉选项（仅启用项） */
export interface DictOption {
  label: string
  value: string
}

/** 平台统一响应包 */
export interface ApiResult<T> {
  code: number
  message: string
  data: T
}

/* ================================================================
 * 二期（P2-A 运行引擎 / P2-G 广场补全）契约
 * ----------------------------------------------------------------
 * 与 omnisynth-server 的 DTO 一一对应，字段名保持 camelCase 一致。
 * ================================================================ */

/** 执行状态机 */
export type ExecutionStatus = 'RUNNING' | 'WAITING_HITL' | 'SUCCESS' | 'FAILED' | 'CANCELLED'

/** 节点运行状态 */
export type NodeRunStatus = 'PENDING' | 'RUNNING' | 'SUCCESS' | 'WAITING' | 'FAILED' | 'SKIPPED'

/** 工作流卡片：广场、草稿箱与列表共用 */
export interface WorkflowCard {
  id: string
  name: string
  description: string
  domain: string
  owner: string
  priority: Priority
  status: LifecycleStatus
  version: string
  nodeCount: number
  edgeCount: number
  hitl: boolean
  runs: number
  successRate: number
  avgCostMs: number
  trigger: string
  updatedAt: string
  subscribed: boolean
}

/** 执行节点明细 */
export interface ExecutionNodeView {
  nodeId: string
  nodeType: FlowNodeKind
  label: string
  seq: number
  status: NodeRunStatus
  startedAt: string
  finishedAt: string
  durationMs: number
  retryCount: number
  errorMessage?: string
}

/** 人工确认待办摘要 */
export interface HitlView {
  taskId: string
  nodeId: string
  title: string
  workflowName: string
  applicant: string
  risk: string
  createdAt: string
  deadline: string
  payload: string
  status: string
  opinion?: string
}

/** 执行详情 */
export interface ExecutionView {
  id: string
  workflowId: string
  workflowName: string
  status: ExecutionStatus
  statusText: string
  trigger: string
  initiator: string
  currentNodeId: string
  currentNodeLabel: string
  progress: number
  totalNodes: number
  finishedNodes: number
  startedAt: string
  finishedAt: string
  durationMs: number
  errorMessage?: string
  nodes: ExecutionNodeView[]
  hitl: HitlView | null
}

/** 回放节点：节点运行态 + 节点输出，用于执行结果留存与复盘 */
export interface ExecutionReplayNode {
  nodeId: string
  nodeType: FlowNodeKind
  label: string
  seq: number
  status: NodeRunStatus
  startedAt: string
  finishedAt: string
  durationMs: number
  retryCount: number
  errorMessage?: string
  /** 节点输出（模型回答、工具结果等），随执行记录持久化 */
  output?: unknown
}

/** 执行回放：冻结的 DSL 快照 + 按序节点轨迹与输出物 */
export interface ExecutionReplayView {
  executionId: string
  workflowId: string
  workflowName: string
  status: ExecutionStatus
  initiator: string
  startedAt: string
  finishedAt: string
  durationMs: number
  nodes: ExecutionReplayNode[]
  /** 原始 DSL 快照（后端 ReplayView 已返回） */
  dsl?: unknown
}

/** 工作流详情（广场与编辑器共用） */
export interface WorkflowDetail {
  card: WorkflowCard
  nodes: FlowNode[]
  edges: FlowEdge[]
  versions: { version: string; savedAt: string; operator: string; note: string }[]
}

/** 榜单条目 */
export interface RankingItem {
  rank: number
  type: 'WORKFLOW' | 'AGENT'
  id: string
  name: string
  domain: string
  owner: string
  calls: number
  successRate: number
  avgCostMs: number
}

/* ================================================================
 * 二期 M12 广场运营（评分 / 评论 / 榜单 / 场景包 / 一键复制 / 试用额度）
 * ----------------------------------------------------------------
 * 统一用 subjectType + subjectId 定位智能体 / 工作流 / 技能，字段与 SquareDtos 对齐。
 * ================================================================ */

/** 广场资产类型：与后端 SquareDtos 常量一致 */
export type SquareSubjectType = 'AGENT' | 'WORKFLOW' | 'SKILL'

/** 评分汇总：卡片与详情共用同一口径 */
export interface RatingSummary {
  subjectType: string
  subjectId: string
  average: number
  count: number
  /** 当前用户已打分，0 表示未打分 */
  myScore: number
  topTags: string[]
}

/** 评分提交体：标签用英文逗号分隔 */
export interface RatingRequest {
  subjectType: SquareSubjectType
  subjectId: string
  score: number
  tags?: string
}

/** 单条评论：两级树，replies 为开发者回复与用户回复 */
export interface CommentView {
  id: string
  subjectType: string
  subjectId: string
  parentId: string
  owner: string
  role: string
  content: string
  replyTo: string
  status: string
  createdAt: string
  replies: CommentView[]
}

/** 评论分页：后端一次返回全量树 + 总数 */
export interface CommentPage {
  items: CommentView[]
  total: number
}

/** 榜单类型：热度 / 新品 / 好评 */
export type SquareRankType = 'hot' | 'new' | 'rating'

/** 榜单条目：三榜共用 */
export interface SquareRankItem {
  rank: number
  type: string
  subjectType: SquareSubjectType
  subjectId: string
  name: string
  domain: string
  owner: string
  calls: number
  rating: number
  ratingCount: number
  installs: number
  updatedAt: string
}

/** 场景包内的单个资产引用 */
export interface SceneItem {
  type: string
  id: string
  name: string
}

/** 场景包视图 */
export interface ScenePackageView {
  id: string
  name: string
  description: string
  category: string
  coverColor: string
  items: SceneItem[]
  installs: number
  status: string
  owner: string
  installed: boolean
  updatedAt: string
}

/** 场景包新建 / 更新请求体 */
export interface ScenePackageRequest {
  name: string
  description?: string
  category?: string
  coverColor?: string
  items: { type: string; id: string }[]
}

/** 场景包安装结果 */
export interface SceneInstallResult {
  packageId: string
  installed: number
  skipped: number
  message: string
}

/** 一键复制结果：credit 为原作者的署名文案 */
export interface CloneResult {
  subjectType: string
  id: string
  name: string
  credit: string
}

/** 试用额度：limit 为 0 表示不限 */
export interface TrialQuota {
  subjectType: string
  subjectId: string
  limitCalls: number
  usedCalls: number
  limitTokens: number
  usedTokens: number
  exhausted: boolean
}

/** 后端登录结果 */
export interface RuntimeLoginResult {
  token: string
  expiresAt: string
  user: { id: string; name: string; account: string; role: RoleKey; department: string; status: string; tenantId?: string }
}

/* ================================================================
 * 二期（P2-B 知识库 / P2-C MCP 网关）契约
 * ================================================================ */

/** 知识库文档 */
export interface KnowledgeDocView {
  id: string
  kbId: string
  fileName: string
  fileType: string
  sizeBytes: number
  status: string
  chunks: number
  uploadedAt: string
  /** 解析失败原因：仅在状态为「失败」时由后端返回 */
  errorMessage?: string
  /** ---- M17 追加：来源、进度与版本 ---- */
  sourceType?: 'upload' | 'url' | 'workspace' | 'datasource' | 'seed'
  sourceUri?: string
  progress?: number
  parseCostMs?: number
  versionNo?: number
  chunkStrategy?: string
  embeddingModel?: string
  parsedAt?: string
  /** ---- T-KB-06 追加：治理字段 ---- */
  folderId?: string
  metadata?: Record<string, string>
  tags?: KnowledgeTagView[]
  /** ---- T-KB-15 追加：文档行「疑似卡住」标记与停留阶段 ---- */
  stalled?: boolean
  currentStage?: string
  stalledMinutes?: number
}

/** 知识库文件夹（T-KB-06）：path 为完整路径，docCount 为直属文档数 */
export interface KnowledgeFolderView {
  id: string
  kbId: string
  parentId?: string
  path: string
  name: string
  sortNo: number
  docCount: number
}

/** 知识库标签（T-KB-06） */
export interface KnowledgeTagView {
  id: string
  name: string
  color?: string
  docCount: number
}

/** 文档切片（T-KB-07）：分块编辑区展示与编辑 */
export interface KnowledgeChunkView {
  id: string
  kbId: string
  docId: string
  docName: string
  seq: number
  content: string
  chunkType: string
  pageFrom: number
  pageTo: number
  headingPath?: string
  charStart: number
  charEnd: number
  versionNo: number
  /** ---- T-KB-13 追加：图片切片字段 ---- */
  mediaUrl?: string
  mediaType?: string
  imageDesc?: string
  ocrText?: string
  /** ---- T-KB-14 追加：所属父块 ---- */
  parentId?: string
}

/** 图片画廊条目（T-KB-13 / T-KB-17） */
export interface KnowledgeImageItem {
  chunkId: string
  docId: string
  docName: string
  seq: number
  page: number
  imageDesc?: string
  ocrText?: string
  mediaUrl?: string
  mediaType?: string
  /** ---- T-KB-17 追加：乐观锁版本号，图片文本校对时回传 ---- */
  versionNo?: number
}

/** 图片来源文档聚合（T-KB-17）：来源文档多选筛选项 */
export interface KnowledgeImageDocFacet {
  docId: string
  docName: string
  count: number
}

/** 图片画廊分页响应（T-KB-17） */
export interface KnowledgeImagePageView {
  items: KnowledgeImageItem[]
  total: number
  page: number
  size: number
  docs: KnowledgeImageDocFacet[]
}

/** 切片历史版本（T-KB-07） */
export interface KnowledgeChunkVersionView {
  versionNo: number
  content: string
  editor: string
  createdAt: string
}

/** 知识库配额与用量（T-KB-08）：上限为 0 表示不限量，剩余额度返回 -1 */
export interface KnowledgeQuota {
  tenantId: string
  storageLimitBytes: number
  storageUsedBytes: number
  storageRemainingBytes: number
  storagePercent: number
  docLimit: number
  docUsed: number
  docRemaining: number
  docPercent: number
  retrievePerDay: number
  retrieveUsedToday: number
  retrieveRemainingToday: number
}

/** 知识库活动流条目（T-KB-10） */
export interface KnowledgeActivity {
  id: string
  time: string
  actor: string
  action: string
  result: string
  resource: string
  detail: string
}

/** 解析阶段时间线条目（T-KB-15） */
export interface KnowledgeStageEntry {
  stage: string
  /** running 进行中 / done 已完成 / failed 失败 */
  status: string
  startedAt?: string
  endedAt?: string
  costMs: number
  message?: string
}

/** 解析任务视图（T-M17-02 / T-KB-15）：进度轮询与解析详情弹窗共用 */
export interface KnowledgeParseJob {
  docId: string
  kbId: string
  fileName: string
  status: string
  stage: string
  progress: number
  costMs: number
  errorMessage?: string
  retryable: boolean
  updatedAt: string
  /** ---- T-KB-15 追加：阶段时间线、排队中与疑似卡住派生状态 ---- */
  stageLog?: KnowledgeStageEntry[]
  queued?: boolean
  stalled?: boolean
  /** ---- 原型还原追加：任务尝试次数 ---- */
  attempts?: number
  maxAttempts?: number
}

/** 知识库任务视图（T-KB-16）：上传任务面板数据源 */
export interface KnowledgeTaskView {
  id: string
  kbId: string
  kbName: string
  docId?: string
  docName?: string
  type: string
  status: string
  attempts: number
  maxAttempts: number
  nextRunAt?: string
  lastError?: string
  cancelRequested: boolean
  cancelledAt?: string
  createdAt: string
  updatedAt: string
  docStatus?: string
  docProgress?: number
}

/** 批量重新解析条目（第四批追加） */
export interface KnowledgeBatchReparseItem {
  docId: string
  fileName: string
  status: 'queued' | 'skipped' | 'failed' | string
  message?: string
}

/** 批量重新解析结果（第四批追加） */
export interface KnowledgeBatchReparseResponse {
  total: number
  queued: number
  skipped: number
  failed: number
  items: KnowledgeBatchReparseItem[]
}

/** 切片预览条目（T-M17-09） */
export interface ChunkPreviewItem {
  seq: number
  content: string
  chars: number
  pageFrom: number
  pageTo: number
  headingPath?: string
}

/** 切片预览响应 */
export interface ChunkPreviewResult {
  strategy: string
  chunkSize: number
  chunkOverlap: number
  total: number
  items: ChunkPreviewItem[]
}

/** 向量后端状态（T-M17-16） */
export interface VectorBackendStatus {
  backend: string
  configured: string
  milvusAvailable: boolean
  milvusUrl: string
  collectionPrefix: string
  dimension: number
  embeddingModel: string
  embeddingMock: boolean
  pendingSync: number
  checkedAt: string
  /** ---- T-KB-14 追加：pgvector 后端状态 ---- */
  pgvectorAvailable?: boolean
  pgvectorUrl?: string
}

/** 运维动作结果：重建索引 / 存量迁移共用 */
export interface KnowledgeMigrateResult {
  kbId?: string
  total: number
  migrated: number
  skipped: number
  failed: number
  embedded: number
  dryRun: boolean
  costMs: number
  message: string
}

/** 统计看板条目 */
export interface KnowledgeStatItem {
  kbId: string
  name: string
  docs: number
  chunks: number
  retrieveCount: number
  hitRate: number
}

/** 知识库统计看板（T-M17-24） */
export interface KnowledgeStats {
  kbCount: number
  activeKbCount: number
  docCount: number
  chunkCount: number
  processingCount: number
  failedCount: number
  retrieveCount: number
  hitCount: number
  hitRate: number
  pendingVectorSync: number
  mvCount: number
  urlDocCount: number
  workspaceDocCount: number
  topKbs: KnowledgeStatItem[]
}

/** 数据源参数定义 */
export interface KnowledgeSourceParam {
  key: string
  label: string
  required: boolean
  placeholder?: string
  defaultValue?: string
}

/** 数据源适配器描述（T-M17-08） */
export interface KnowledgeSource {
  code: string
  name: string
  description: string
  params: KnowledgeSourceParam[]
  available: boolean
}

/** 数据源条目 */
export interface KnowledgeSourceItem {
  id: string
  title: string
  uri: string
  mimeType?: string
  updatedAt?: string
}

/** 检索命中片段：带引用来源（文档名 + 切片序号） */
export interface KnowledgeHit {
  kbId: string
  kbName: string
  docId: string
  docName: string
  chunkNo: number
  similarity: number
  text: string
  /** ---- M17 追加：溯源定位信息 ---- */
  chunkId?: string
  pageFrom?: number
  pageTo?: number
  headingPath?: string
  charStart?: number
  charEnd?: number
  sourceUri?: string
  sourceType?: string
  /** ---- T-KB-13 追加：命中图片切片时的原图地址（取图需拼 kbId） ---- */
  mediaUrl?: string
  /** ---- T-KB-14 追加：父子块模式下命中子块时回填的父块正文 ---- */
  parentContent?: string
}

/** 检索响应 */
export interface KnowledgeRetrieveResult {
  query: string
  kbIds: string[]
  hits: KnowledgeHit[]
  costMs: number
  scannedChunks: number
  totalChunks: number
  /** ---- M17 追加：测试台可观测信息 ---- */
  backend?: string
  keywordMode?: string
  keywordWeight?: number
  rerankApplied?: boolean
  beforeRerank?: KnowledgeHit[]
  engines?: string[]
}

/** MCP 工具定义 */
export interface McpToolView {
  id: string
  serviceId: string
  name: string
  description: string
  method: string
  inputSchema: string
  sample: Record<string, unknown>
  enabled: boolean
}

/** MCP 工具调用结果 */
export interface McpInvokeResult {
  serviceId: string
  serviceName: string
  tool: string
  transport: string
  ok: boolean
  latencyMs: number
  result: unknown
  error?: string
  traceId: string
}

/** MCP 服务健康检查结果 */
export interface McpHealthResult {
  serviceId: string
  ok: boolean
  status: '健康' | '异常' | '未知'
  latencyMs: number
  message: string
  checkedAt: string
}

/** MCP 网关总览指标 */
export interface McpStats {
  totalServices: number
  onlineServices: number
  totalTools: number
  totalCalls: number
  avgSuccessRate: number
  avgP95: number
}

/* ================================================================
 * 二期 MCP Server 构建器契约（/api/v1/mcp/builder）
 * ================================================================ */

/** 构建器工具定义（schema 字段为 JSON 文本，annotations 缺省时为 null） */
export interface McpToolDefinition {
  name: string
  /** 后端 ToolDefView 中 title/description 可为 null */
  title?: string | null
  description?: string | null
  inputSchema: string
  outputSchema: string
  exampleJson: string
  readOnly: boolean | null
  destructive: boolean | null
  idempotent: boolean | null
  openWorld: boolean | null
  paginated: boolean | null
}

/** 构建器项目创建/更新请求 */
export interface McpBuilderProjectRequest {
  name: string
  serverName?: string
  language: 'TypeScript' | 'Python'
  transport?: 'stdio' | 'Streamable HTTP'
  description?: string
  tools?: McpToolDefinition[]
}

/** 构建器项目 */
export interface McpBuilderProject {
  id: string
  name: string
  /** 后端 ProjectView 中 serverName/transport/description 可为 null */
  serverName?: string | null
  language: string
  transport?: string | null
  description?: string | null
  tools: McpToolDefinition[]
  status: '草稿' | '已评审' | '已生成' | '已注册'
  registeredServiceId: string | null
  owner: string
  createdAt: string
  updatedAt: string
}

/** 评审问题 */
export interface McpBuilderReviewIssue {
  level: '错误' | '警告' | '提示'
  code: string
  tool: string | null
  message: string
  suggestion: string
}

/** 评审结果（评分与问题清单全部由后端给出） */
export interface McpBuilderReviewResult {
  projectId: string
  score: number
  passed: boolean
  issues: McpBuilderReviewIssue[]
}

/** 生成的脚手架文件 */
export interface McpBuilderGeneratedFile {
  path: string
  content: string
}

/** 脚手架生成结果 */
export interface McpBuilderGenerateResult {
  projectId: string
  language: string
  transport: string
  files: McpBuilderGeneratedFile[]
}

/** 评估集问答对 */
export interface McpBuilderEvaluationPair {
  question: string
  answer: string
}

/** 评估集生成结果 */
export interface McpBuilderEvaluationResult {
  projectId: string
  xml: string
  pairs: McpBuilderEvaluationPair[]
  notice: string
}

/** 注册到 MCP 网关的结果 */
export interface McpBuilderRegisterResult {
  serviceId: string
  serviceName: string
  toolCount: number
}

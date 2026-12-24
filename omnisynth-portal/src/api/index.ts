/**
 * 数据访问层（真实后端）
 * ------------------------------------------------------------------
 * 全部数据来自 omnisynth-server 的 /api/v1 接口，响应统一为 ApiResult。
 * 本文件负责三件事：
 * 1. 把后端 DTO 映射为前端领域模型，隔离字段/枚举差异；
 * 2. 对后端尚未提供的域（组件、原子组件、开发者应用、审批）返回空集合，
 *    页面上呈现空态，不再回退到本地 Mock 数据；
 * 3. 登录成功后写入 JWT，后续请求自动携带 Authorization。
 */
import type {
  Agent, Announcement, ApprovalTask, AtomComponent, AuditLog, ChatMessage, ChatSession,
  AgentPromptView, ChatSource, ChatContentPart, ComponentItem, SkillMeta, SkillImportResult, AtomRunResult,
  HitlTask, KnowledgeBase, McpService, McpToolView, ModelItem, PermissionItem, Role, RoleKey,
  Tenant, User, WorkTask, Workflow, FlowNode, FlowEdge, FlowNodeKind, LifecycleStatus, Priority,
  MenuConfigItem,
  DictTypeItem, DictEntryItem, DictOption,
  DispatchAgentOption, DispatchProjectView, DispatchMemberView, DispatchProjectAgentView,
  DispatchTaskView, DispatchEventView, DispatchNodeBindingView, DispatchNodeBindingItem,
  DispatchSaveProjectRequest, DispatchAddAgentRequest, DispatchCreateTaskRequest, DispatchRunResult,
  DispatchParsePayloadRequest, DispatchPayloadParseResult, DispatchSchedulePreviewView,
  DispatchRunView, DispatchDelegationView
} from '@/types'
import { ApiError, apiUrl, request, setToken, signedUrl, sseUrl } from './http'

/* ================================================================
 * 后端响应结构（仅本文件使用）
 * ================================================================ */

interface BackendUser {
  id: string
  name: string
  account: string
  department: string
  role: string
  status: string
  lastLogin?: string
  tenantId?: string
}

interface BackendAgent {
  id: string
  name: string
  domain: string
  group: string
  form: string
  agentType?: string
  owner: string
  priority: string
  status: string
  version: string
  description: string
  hitl: boolean
  calls: number
  successRate: number
  satisfaction: number
  updatedAt: string
  inputs: { name: string; type: string; required: boolean; desc: string }[]
  capabilities: string[]
  workflowId?: string
  visibleTo: string[]
  usageScopes: string[]
  manageScopes: string[]
  prompt?: string
  modelId?: string
  tools?: string[]
  knowledgeIds?: string[]
  avatar?: string
  favorite?: boolean
  /** 接入方式：NATIVE 平台创建 / LINK 链接接入 / API API 接入 */
  accessMode?: string
  externalUrl?: string
  apiBaseUrl?: string
  apiProtocol?: string
  apiModel?: string
  apiHeaders?: string
  /** 是否已配置密钥；明文永不下发 */
  apiKeyConfigured?: boolean
  /** 生成参数：工作台调好的温度 / Top P / 长度上限 / 频率惩罚，为空表示走平台默认值 */
  temperature?: number
  topP?: number
  maxTokens?: number
  frequencyPenalty?: number
}

interface BackendRole {
  key: string
  name: string
  description: string
  usage: string[]
  manage: string[]
  modules: string[]
  permissions: string[]
}

interface BackendTenant {
  id: string
  name: string
  plan: string
  seats: number
  usedSeats: number
  calls: number
  status: string
  expireAt: string
}

interface BackendAnnouncement {
  id: string
  title: string
  type: string
  publishedAt: string
  publisher: string
  content: string
}

interface BackendComponent {
  id: string
  name: string
  category: string
  version: string
  description: string
  dependencies: string[]
  calls: number
  successRate: number
  status: string
  updatedAt: string
  skillMeta?: SkillMeta | null
}

interface BackendAtom {
  id: string
  name: string
  category: string
  engine: string
  description: string
  version: string
  calls: number
  p95: number
  successRate: number
  status: string
}

interface BackendAudit {
  id: string
  time: string
  actor: string
  action: string
  resource: string
  resourceType: string
  result: string
  ip: string
  detail: string
}

interface BackendExecution {
  id: string
  workflowId: string
  workflowName: string
  status: string
  currentNodeId: string
  currentNodeLabel: string
  initiator: string
  startedAt: string
  durationMs: number
}

interface BackendHitl {
  taskId: string
  title: string
  workflowName: string
  applicant: string
  risk: string
  createdAt: string
  deadline: string
  payload: string
  status: string
}

interface BackendWorkflowCard {
  id: string
  name: string
  description: string
  domain: string
  owner: string
  priority: string
  status: string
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

/** 自主规划生成结果：DSL 预览稿 + 执行顺序 + 规模 + 告警 */
export interface GeneratedWorkflow {
  dsl: {
    name: string
    version: string
    nodes: Array<{ id: string; type: string; label: string; x: number; y: number; config: Record<string, unknown> }>
    edges: Array<{ id: string; source: string; target: string; label: string }>
  }
  executionOrder: string[]
  nodeCount: number
  edgeCount: number
  warnings: string[]
  tokens: number
}

interface BackendWorkflowDetail {
  card: BackendWorkflowCard
  nodes: { id: string; type: string; label: string; x?: number; y?: number; config?: Record<string, unknown> }[]
  edges: { id: string; source: string; target: string; label?: string }[]
  versions: { version: string; savedAt: string; operator: string; note: string }[]
}

export interface SlaMetrics {
  totalRuns: number
  successRuns: number
  failedRuns: number
  runningRuns: number
  waitingRuns: number
  successRate: number
  avgDurationMs: number
  p95DurationMs: number
  mcpCalls: number
  mcpSuccessRate: number
  topWorkflows: { workflowId: string; workflowName: string; runs: number; successRate: number }[]
}

/** 首页 / 运营中心使用的真实平台指标 */
/** 前端异常监控事件（后端内存环形缓冲保留最近 500 条） */
export interface MonitorEvent {
  type: string
  message: string
  url: string
  stack: string
  userAgent: string
  time: string
}

export interface PlatformMetrics {
  totalRuns: number
  successRate: number
  avgDurationMs: number
  p95DurationMs: number
  activeUsers: number
  agentsOnline: number
  agentsTotal: number
  workflowsOnline: number
  workflowsTotal: number
  mcpOnline: number
  mcpTotal: number
  pendingHitl: number
  openRisks: number
}

export interface ChatReplyResult {
  session: ChatSession
  tokens: number
  latencyMs: number
}

/** 治理中心：敏感词 */
export interface SensitiveWordView {
  id: string
  word: string
  category: string
  level: string
  action: string
  replacement: string
  status: string
  createdAt: string
}

/** 治理中心：数据分级策略 */
export interface PolicyView {
  id: string
  name: string
  level: string
  scope: string
  rule: string
  enabled: boolean
  createdAt: string
}

/** 治理中心：策略裁决结果 */
export interface PolicyDecision {
  allowed: boolean
  effect: string
  reason: string
  policyName: string
  remote: boolean
}

/** 租户配额使用情况 */
export interface TenantUsageView {
  id: string
  name: string
  seats: number
  usedSeats: number
  seatRate: number
  calls: number
  callQuota: number
  callRate: number
  expireAt: string
  daysLeft: number
  status: string
}

/** 治理中心：风险事件 */
export interface RiskView {
  id: string
  title: string
  level: string
  type: string
  target: string
  detail: string
  status: string
  reporter: string
  handler: string
  resolution: string
  createdAt: string
  handledAt: string
}

/** 治理中心：密钥台账（仅引用与配置状态，不返回明文） */
export interface SecretView {
  name: string
  ref: string
  provider: string
  configured: boolean
}

/** 对话创建智能体：模型生成的草稿 */
export interface AgentDialogueDraft {
  name: string
  domain: string
  group: string
  form: string
  agentType: string
  priority: string
  description: string
  prompt: string
  capabilities: string[]
  tools: string[]
  hitl: boolean
}

/** 对话创建智能体：一轮问答结果 */
export interface AgentDialogueResult {
  reply: string
  ready: boolean
  draft: AgentDialogueDraft | null
  modelId: string
}

/** 治理中心：敏感词命中项 */
export interface SensitiveHit {
  word: string
  level: string
  action: string
  replacement: string
  count: number
}

/** 治理中心：文本检测结果 */
export interface SensitiveCheckResult {
  hit: boolean
  hits: SensitiveHit[]
  sanitized: string
}

/** 反馈中心：一条会话评价 */
export interface FeedbackView {
  id: string
  sessionId: string
  agentId: string
  agentName: string
  userId: string
  rating: number
  tags: string[]
  comment: string
  createdAt: string
}

/** 反馈中心：满意度统计 */
export interface FeedbackStats {
  total: number
  averageRating: number
  positive: number
  negative: number
  positiveRate: number
}

/** 版本链条目（智能体 / 工作流共用结构） */
export interface VersionItemView {
  version: string
  savedAt: string
  operator: string
  note: string
}

/**
 * 版本对比结果（智能体版）：对应后端 AgentDtos.VersionDiff，
 * 只有配置字段级差异（changedFields）与左右配置摘要，不含节点/连线差异
 */
export interface VersionDiffView {
  left: string
  right: string
  changedFields?: string[]
  leftConfig?: Record<string, unknown> | null
  rightConfig?: Record<string, unknown> | null
  summary: string
}

/** 工作流版本对比结果：对应后端 WorkflowDetailDto.VersionDiff，含节点/连线级差异 */
export interface WorkflowVersionDiffView {
  left: string
  right: string
  addedNodes: string[]
  removedNodes: string[]
  changedNodes: string[]
  addedEdges: string[]
  removedEdges: string[]
  summary: string
}

/** 站内通知 */
export interface NotificationView {
  id: string
  title: string
  content: string
  type: string
  linkType?: string
  linkId?: string
  read: boolean
  createdAt: string
}

/** 模型 Token 用量 */
export interface ModelUsageView {
  id: string
  name: string
  provider: string
  modelId: string
  callsToday: number
  tokensIn: number
  tokensOut: number
  tokensUsed: number
  tokenQuota: number
  quotaUsedPercent: number
  cost: number
}

/** 模型成本报表 */
export interface ModelCostReport {
  models: ModelUsageView[]
  totalTokens: number
  totalCalls: number
  totalCost: number
  currency: string
}

/** 开发者应用 */
export interface DevAppView {
  id: string
  name: string
  description: string
  owner: string
  environment: string
  endpoint: string
  status: string
  calls: number
  keyCount: number
  createdAt: string
  updatedAt: string
}

/** 应用密钥 */
export interface DevKeyView {
  id: string
  appId: string
  name: string
  prefix: string
  environment: string
  status: string
  callQuota: number
  calls: number
  createdAt: string
  lastUsedAt: string
}

export interface DevKeyCreated {
  key: DevKeyView
  secret: string
}

export interface DevScanFinding {
  level: string
  item: string
  advice: string
}

export interface DevScanResult {
  score: number
  findings: DevScanFinding[]
  scannedAt: string
}

export interface DevBilling {
  appId: string
  appName: string
  period: string
  calls: number
  tokens: number
  callUnitPrice: number
  tokenUnitPrice: number
  amount: number
  revenueShareRate: number
  revenueShare: number
  callQuota: number
}

/** 发布渠道（T-M11-05）：鉴权复用所属应用 AppKey，计量计入应用账单 */
export interface DevChannelView {
  id: string
  appId: string
  appName: string
  name: string
  mode: string
  agentId: string
  allowedDomains: string[]
  themeColor: string
  title: string
  greeting: string
  status: string
  calls: number
  embedHtml: string
  sdkScript: string
  createdAt: string
  updatedAt: string
}

export interface DevChannelPayload {
  appId?: string
  name?: string
  mode?: string
  agentId?: string
  allowedDomains?: string[]
  themeColor?: string
  title?: string
  greeting?: string
  status?: string
}

/** 部门树节点 */
export interface DepartmentNode {
  id: string
  name: string
  parentId?: string
  sort: number
  children: DepartmentNode[]
}

/** 审批分页结果 */
export interface ApprovalPage {
  records: ApprovalTask[]
  total: number
  page: number
  size: number
}

/** 治理总览指标 */
export interface GovernanceStats {
  audits: number
  sensitiveWords: number
  openRisks: number
  policies: number
  secretRefs: number
  configuredSecrets: number
}

/** 组件中心统计：组件数 / 原子能力数 / 已上线数 / 累计调用 */
export interface CatalogStatsView {
  components: number
  atoms: number
  online: number
  calls: number
}

/** 技能广场卡片（T-M3-06）：字段与组件卡片同口径，另补技能专属信息 */
export interface SkillCardView {
  componentId: string
  name: string
  alias: string
  category: string
  version: string
  description: string
  runtime: string | null
  runtimeTarget: string | null
  triggers: string[]
  inputCount: number
  outputCount: number
  calls: number
  successRate: number
  status: string
  skillDependencies: string[]
  updatedAt: string | null
}

/** 技能广场总览：categoryCounts 由后端聚合，前端不再二次统计 */
export interface SkillSquareView {
  total: number
  categoryCounts: Record<string, number>
  items: SkillCardView[]
}

/** 组件 / 原子组件写请求：运行指标（calls、successRate 等）由后端维护，不参与编辑 */
export interface CatalogItemPayload {
  name: string
  category: string
  version: string
  description: string
  status: string
  /** 通用组件：依赖组件清单 */
  dependencies?: string[]
  /** 原子能力：引擎与 P95 耗时（毫秒） */
  engine?: string
  p95?: number
}

/** 工作流版本快照：指定版本的完整节点与连线 */
export interface WorkflowVersionSnapshotView {
  version: string
  name: string
  savedAt: string
  operator: string
  note: string
  nodes: { id: string; type: string; label: string; x?: number; y?: number; config?: Record<string, unknown> }[]
  edges: { id: string; source: string; target: string; label?: string }[]
}

/* ================================================================
 * 映射工具
 * ================================================================ */

/**
 * 后端历史模块标识 → 前端路由模块标识（兼容已落库的角色数据）。
 * knowledge 已从创建中心拆为独立一级菜单，不再折叠到 create。
 */
const MODULE_ALIAS: Record<string, string> = {
  workbench: 'create',
  mcp: 'create',
  models: 'create',
  governance: 'govern',
  operations: 'operate'
}

function normalizeModules(modules: string[]): string[] {
  return [...new Set((modules || []).map(m => MODULE_ALIAS[m] || m))]
}

/**
 * 模块 → 真实菜单权限 key（以 SystemBootstrap 的权限目录为准，目录中不存在的 key 不得生成）。
 * work / developer 两个模块在权限目录中没有对应 menu:* 权限点（勾选模块时不生成权限 key，
 * 其可见性由 role.modules 保留），故正向映射为空数组。
 */
const MENU_PERMISSIONS_BY_MODULE: Record<string, string[]> = {
  home: ['menu:home'],
  square: ['menu:square'],
  // 知识库已独立为一级菜单，权限点从创建中心拆出，避免勾选创建中心时连带授予知识库管理
  knowledge: ['menu:knowledge'],
  create: ['menu:workbench', 'menu:mcp', 'menu:models'],
  govern: ['menu:governance'],
  operate: ['menu:operations'],
  system: ['menu:system'],
  dispatch: ['menu:dispatch'],
  work: [],
  developer: []
}

/** 角色模块勾选 → 菜单权限 key 列表（只生成后端权限目录中真实存在的 key） */
export function menuPermissionsForModules(modules: string[]): string[] {
  return [...new Set((modules || []).flatMap(m => MENU_PERMISSIONS_BY_MODULE[m] ?? []))]
}

function toUser(row: BackendUser): User {
  return {
    id: row.id,
    name: row.name,
    account: row.account,
    department: row.department,
    role: row.role as RoleKey,
    status: (row.status === '禁用' || row.status === '停用' ? '禁用' : '启用') as User['status'],
    lastLogin: row.lastLogin || '',
    tenantId: row.tenantId
  }
}

function toAgent(row: BackendAgent): Agent {
  return {
    id: row.id,
    name: row.name,
    domain: row.domain,
    group: row.group,
    form: row.form as Agent['form'],
    agentType: (row.agentType as Agent['agentType']) || '通用智能体',
    owner: row.owner,
    priority: row.priority as Priority,
    status: row.status as LifecycleStatus,
    version: row.version,
    description: row.description,
    hitl: row.hitl,
    calls: row.calls,
    successRate: row.successRate,
    satisfaction: row.satisfaction,
    updatedAt: row.updatedAt,
    inputs: row.inputs || [],
    capabilities: row.capabilities || [],
    workflowId: row.workflowId,
    visibleTo: row.visibleTo || [],
    usageScopes: row.usageScopes || [],
    manageScopes: row.manageScopes || [],
    // 工作台/详情回显已保存的编排配置：prompt/模型/工具/知识库（后端 AgentView 已返回，映射时不可丢弃）
    prompt: row.prompt,
    modelId: row.modelId,
    tools: row.tools,
    knowledgeIds: row.knowledgeIds,
    // 智能体头像（系统设置中配置，空时按形态渲染默认图标）
    avatar: row.avatar,
    // 收藏标记透传（后端 AgentView 已返回）
    favorite: row.favorite,
    // 第三方接入：接入方式与外部端点配置（密钥只回传是否已配置）
    accessMode: (row.accessMode as Agent['accessMode']) || 'NATIVE',
    externalUrl: row.externalUrl,
    apiBaseUrl: row.apiBaseUrl,
    apiProtocol: row.apiProtocol,
    apiModel: row.apiModel,
    apiHeaders: row.apiHeaders,
    apiKeyConfigured: row.apiKeyConfigured,
    temperature: row.temperature,
    topP: row.topP,
    maxTokens: row.maxTokens,
    frequencyPenalty: row.frequencyPenalty
  }
}

/** 智能体写请求：后端要求 name 必填，其余字段可为空 */
function toAgentRequest(payload: Partial<Agent> & {
  prompt?: string
  modelId?: string
  tools?: string[]
  knowledgeIds?: string[]
  /** 外部接入密钥明文：不传表示不修改，传空串表示清除 */
  apiKey?: string
  /** 本次保存要使用的版本号（v主.次）：留空则由后端自动递增 */
  version?: string
}) {
  return {
    name: payload.name,
    domain: payload.domain,
    group: payload.group,
    form: payload.form,
    agentType: payload.agentType,
    owner: payload.owner,
    priority: payload.priority,
    description: payload.description,
    hitl: payload.hitl,
    workflowId: payload.workflowId,
    inputs: payload.inputs,
    capabilities: payload.capabilities,
    visibleTo: payload.visibleTo,
    usageScopes: payload.usageScopes,
    manageScopes: payload.manageScopes,
    prompt: payload.prompt,
    modelId: payload.modelId,
    tools: payload.tools,
    knowledgeIds: payload.knowledgeIds,
    avatar: payload.avatar,
    // 第三方接入字段：NATIVE 时后端会忽略其余项
    accessMode: payload.accessMode,
    externalUrl: payload.externalUrl,
    apiBaseUrl: payload.apiBaseUrl,
    apiProtocol: payload.apiProtocol,
    apiModel: payload.apiModel,
    apiHeaders: payload.apiHeaders,
    apiKey: payload.apiKey,
    // 保存时指定版本号（受控）：留空则由后端按规则自动递增
    version: payload.version,
    // 生成参数：工作台调好的温度 / Top P / 长度上限 / 频率惩罚，null 表示不改
    temperature: payload.temperature,
    topP: payload.topP,
    maxTokens: payload.maxTokens,
    frequencyPenalty: payload.frequencyPenalty
  }
}

function toWorkflowCard(row: BackendWorkflowCard): Workflow {
  return {
    id: row.id,
    name: row.name,
    description: row.description,
    domain: row.domain,
    owner: row.owner,
    priority: row.priority as Priority,
    status: row.status as LifecycleStatus,
    version: row.version,
    nodes: [],
    edges: [],
    versions: [],
    // 节点/连线数量：后端 WorkflowCardDto 直接返回（列表不下发节点明细，勿用 nodes.length 代替）
    nodeCount: row.nodeCount,
    edgeCount: row.edgeCount,
    runs: row.runs,
    successRate: row.successRate,
    avgCostMs: row.avgCostMs,
    trigger: row.trigger,
    updatedAt: row.updatedAt,
    hitl: row.hitl
  }
}

function toWorkflowDetail(row: BackendWorkflowDetail): Workflow {
  const card = row.card
  const nodes: FlowNode[] = (row.nodes || []).map(node => ({
    id: node.id,
    type: node.type as FlowNodeKind,
    label: node.label,
    x: node.x ?? 0,
    y: node.y ?? 0,
    config: node.config || {}
  }))
  const edges: FlowEdge[] = (row.edges || []).map(edge => ({
    id: edge.id,
    source: edge.source,
    target: edge.target,
    label: edge.label
  }))
  return {
    ...toWorkflowCard(card),
    nodes,
    edges,
    versions: (row.versions || []).map(v => ({ ...v }))
  }
}

function toAudit(row: BackendAudit): AuditLog {
  return {
    id: row.id,
    time: row.time,
    actor: row.actor,
    action: row.action,
    resource: row.resource,
    resourceType: row.resourceType as AuditLog['resourceType'],
    result: row.result as AuditLog['result'],
    ip: row.ip,
    detail: row.detail
  }
}

function toTenant(row: BackendTenant): Tenant {
  return {
    id: row.id,
    name: row.name,
    plan: row.plan as Tenant['plan'],
    seats: row.seats,
    usedSeats: row.usedSeats,
    calls: row.calls,
    status: row.status as Tenant['status'],
    expireAt: row.expireAt
  }
}

function toAnnouncement(row: BackendAnnouncement): Announcement {
  return {
    id: row.id,
    title: row.title,
    type: row.type as Announcement['type'],
    publishedAt: row.publishedAt,
    publisher: row.publisher,
    content: row.content
  }
}

function toWorkTask(row: BackendExecution): WorkTask {
  const statusMap: Record<string, WorkTask['status']> = {
    RUNNING: '运行中', WAITING_HITL: '待确认', SUCCESS: '成功', FAILED: '失败', CANCELLED: '已取消'
  }
  return {
    id: row.id,
    workflowId: row.workflowId,
    workflowName: row.workflowName,
    status: statusMap[row.status] || '失败',
    currentNode: row.currentNodeLabel || row.currentNodeId || '已结束',
    initiator: row.initiator,
    startedAt: row.startedAt,
    duration: row.durationMs > 0 ? `${(row.durationMs / 1000).toFixed(1)}s` : '—'
  }
}

function toHitlTask(row: BackendHitl): HitlTask {
  const risk = (['高', '中', '低'].includes(row.risk) ? row.risk : '高') as HitlTask['risk']
  return {
    id: row.taskId,
    title: row.title,
    agentName: '运行引擎',
    workflowName: row.workflowName,
    risk,
    applicant: row.applicant,
    createdAt: row.createdAt,
    deadline: row.deadline,
    payload: row.payload,
    status: (row.status === '已确认' ? '已确认' : row.status === '已驳回' ? '已驳回' : '待确认') as HitlTask['status']
  }
}

function toMessage(m: {
  id?: string
  role: string
  content: string
  time: string
  thinking?: string
  tokens?: number
  latencyMs?: number
  feedback?: string
  feedbackText?: string
  sources?: ChatSource[]
  parts?: ChatContentPart[]
}): ChatMessage {
  return {
    id: m.id,
    role: m.role === 'user' ? 'user' : 'assistant',
    content: m.content,
    time: m.time,
    thinking: m.thinking || undefined,
    tokens: m.tokens || 0,
    latencyMs: m.latencyMs || 0,
    feedback: (m.feedback === 'up' || m.feedback === 'down' ? m.feedback : '') as ChatMessage['feedback'],
    feedbackText: m.feedbackText || undefined,
    sources: m.sources || [],
    parts: m.parts?.length ? m.parts : undefined
  }
}

function toSession(row: {
  id: string
  agentId: string
  agentName: string
  title: string
  updatedAt: string
  status: string
  messages: Parameters<typeof toMessage>[0][]
}): ChatSession {
  return {
    id: row.id,
    agentId: row.agentId || '',
    agentName: row.agentName || '智能体',
    title: row.title,
    updatedAt: row.updatedAt,
    status: row.status === '已结束' ? '已结束' : '进行中',
    messages: (row.messages || [])
      .filter(m => m.role === 'user' || m.role === 'assistant')
      .map(m => toMessage(m))
  }
}

function toComponentItem(row: BackendComponent): ComponentItem {
  return {
    id: row.id,
    name: row.name,
    category: row.category as ComponentItem['category'],
    version: row.version,
    description: row.description,
    dependencies: row.dependencies || [],
    calls: row.calls,
    successRate: row.successRate,
    status: row.status as ComponentItem['status'],
    updatedAt: row.updatedAt,
    skillMeta: row.skillMeta ?? null
  }
}

function toAtomComponent(row: BackendAtom): AtomComponent {
  return {
    id: row.id,
    name: row.name,
    category: row.category as AtomComponent['category'],
    engine: row.engine,
    description: row.description,
    version: row.version,
    calls: row.calls,
    p95: row.p95,
    successRate: row.successRate,
    status: row.status as AtomComponent['status']
  }
}

/* ================================================================
 * 对外数据服务
 * ================================================================ */

interface BackendLoginResponse {
  token: string
  expiresAt: string
  user: {
    id: string
    name: string
    account: string
    role: string
    department: string
    status: string
    tenantId?: string
    avatar?: string
    phone?: string
  }
}

/** 登录 / 注册 / SSO 共用的令牌写入与用户映射 */
function adoptLogin(result: BackendLoginResponse): User {
  setToken(result.token)
  return {
    id: result.user.id,
    name: result.user.name,
    account: result.user.account,
    department: result.user.department,
    role: result.user.role as RoleKey,
    status: (result.user.status === '禁用' ? '禁用' : '启用') as User['status'],
    lastLogin: '',
    tenantId: result.user.tenantId,
    avatar: result.user.avatar ?? null,
    phone: result.user.phone ?? null
  }
}

/** 平台级系统设置：品牌与合规类全局配置，登录页/门户在认证前即可读取 */
export interface SystemSettings {
  platformName: string
  platformSubtitle: string
  logo: string
  /** 登录页左侧视觉图片（data URI），为空时登录页使用内置 CSS 插画 */
  loginVisual: string
  loginSlogan: string
  footerText: string
  beianNo: string
  contactEmail: string
  updatedAt: string
}

/** 单行加固状态：四条外部依赖共用「启用 / 模式 / 是否降级 / 说明」口径 */
export interface PlatformStatusRow {
  enabled: boolean
  mode: string
  ready: boolean
  degraded: boolean
  detail: string
  [key: string]: unknown
}

/** 统一身份行：附带协议自检信息 */
export interface PlatformSsoRow extends PlatformStatusRow {
  provider: string
  fallbackLocal: boolean
  issues: string[]
}

/** 密钥托管行：附带轮换周期与最近一次轮换结果 */
export interface PlatformSecretRow extends PlatformStatusRow {
  provider: string
  fallbackCount: number
  lastDegradeReason: string
  rotationDays: number
  rotationResult: string
  rotationAt: string
}

/** 策略引擎行：附带降级计数与 fail-open 口径 */
export interface PlatformAuthzRow extends PlatformStatusRow {
  activeDecisionPoint: string
  failOpen: boolean
  degradedCount: number
  totalCount: number
  lastDegradeReason: string
}

/** MCP 传输行：附带 stdio 闸门与真实调用开关 */
export interface PlatformMcpRow extends PlatformStatusRow {
  allowRealCalls: boolean
  allowStdio: boolean
  stdioWhitelist: number
  sseEndpointTimeoutMs: number
}

export interface PlatformStatus {
  sso: PlatformSsoRow
  secret: PlatformSecretRow
  authz: PlatformAuthzRow
  mcp: PlatformMcpRow
}

/** SSO 自检详情：ready=false 时 issues 列出缺失项 */
export interface SsoStatus {
  enabled: boolean
  protocol: string
  provider: string
  ready: boolean
  issues: string[]
  fallbackLocal: boolean
  defaultRole: string
  configured: Record<string, string>
}

/** SSO 角色映射：IdP 组 → 平台角色，protocol 为 * 表示任意协议 */
export interface SsoRoleMapping {
  id: string
  protocol: string
  idpGroup: string
  roleKey: string
  enabled: boolean
  description: string
  updatedAt: string
}

export interface SsoRoleMappingPayload {
  protocol: string
  idpGroup: string
  roleKey: string
  description: string
  enabled: boolean
}

export interface SsoRoleOption {
  roleKey: string
  name: string
}

/** SSO 登录流水：用于排查失败原因 */
export interface SsoLoginLog {
  protocol: string
  account: string
  accountStatus: string
  mappedRole: string
  degraded: boolean
  success: boolean
  detail: string
  createdAt: string
}

/** 全局搜索命中项：type 为中文资源类型（智能体/工作流/知识库/MCP 服务/用户/公告/知识片段） */export interface ApiSearchHit {
  type: string
  id: string
  title: string
  subtitle: string
  status: string
  updatedAt: string
}

/* ============ M4 记忆系统 ============ */

/** 记忆版本：一套独立的记忆源，同一时刻只有一套生效 */
export interface MemoryVersion {
  id: string
  name: string
  description: string
  active: boolean
  builtin: boolean
  itemCount: number
  createdAt: string
  updatedAt: string
}

/** 单条记忆：category 决定注入到提示词的哪个分组 */
export interface MemoryItem {
  id: string
  versionId: string
  category: string
  content: string
  status: string
  importance: number
  enabled: boolean
  stale: boolean
  source: string
  sourceRef: string
  sourceLabel: string
  hitCount: number
  lastHitAt: string
  keywords: string
  createdAt: string
  updatedAt: string
}

/** 记忆总览：条数分布 + 当前生效的抽取/遗忘口径 */
export interface MemoryStats {
  total: number
  active: number
  pending: number
  stale: number
  maxItems: number
  enabled: boolean
  autoCapture: boolean
  requireConfirm: boolean
  decayDays: number
}

/** 抽取候选：只做回显，落库需用户确认 */
export interface MemoryCandidate {
  category: string
  content: string
  importance: number
  reason: string
}

/* ============ M6 提示词模板与专家体系 ============ */

/** 提示词模板：variables 为已声明的变量名，usedVariables 为正文实际用到的 */
export interface PromptTemplate {
  id: string
  name: string
  category: string
  description: string
  content: string
  variables: string[]
  defaultValues: string
  systemHint: string
  version: string
  status: string
  owner: string
  public: boolean
  usageCount: number
  usedVariables: string[]
  updatedAt: string
  createdAt: string
}

/** 模板写入载荷（新建与编辑共用，note 仅在编辑时用于版本说明） */
export interface PromptTemplatePayload {
  name?: string
  category?: string
  description?: string
  content?: string
  /** 变量声明：逗号分隔的字符串，服务端按逗号切分 */
  variables?: string
  defaultValues?: string
  systemHint?: string
  public?: boolean
  note?: string
}

/** 模板历史版本 */
export interface PromptTemplateVersion {
  id: string
  templateId: string
  version: string
  content: string
  variables: string[]
  note: string
  editor: string
  createdAt: string
}

/** 插值预览结果：missing 为缺失变量，undeclared 为未声明的变量 */
export interface PromptRenderResult {
  text: string
  used: string[]
  missing: string[]
  undeclared: string[]
  unused: string[]
}

/** 对比单元格：单格失败只影响自身 */
export interface PromptDebugCell {
  templateId: string
  templateName: string
  templateVersion?: string
  modelName: string
  modelRef?: string
  output: string
  ok: boolean
  costMs: number
  prompt?: string
  missing?: string[]
}

export interface PromptDebugCompareResult {
  input: string
  cells: PromptDebugCell[]
}

/** 保存的对比记录 */
export interface PromptDebugRun {
  id: string
  title: string
  input: string
  variables: string
  results: string
  templateIds: string
  modelRefs: string
  owner: string
  createdAt: string
}

/** 专家：methodology 与 sop 决定人设，promptTemplateId 关联模板库 */
export interface Expert {
  id: string
  name: string
  alias: string
  avatar: string
  category: string
  description: string
  methodology: string
  sop: string
  tools: string[]
  skills: string[]
  promptTemplateId: string
  greeting: string
  status: string
  owner: string
  builtin: boolean
  usageCount: number
  rating: number
  createdAt: string
  updatedAt: string
}

export interface ExpertPayload {
  name?: string
  alias?: string
  avatar?: string
  category?: string
  description?: string
  methodology?: string
  sop?: string
  /** 工具与技能为逗号分隔字符串 */
  tools?: string
  skills?: string
  promptTemplateId?: string
  greeting?: string
}

/** @专家 解析结果，用于输入框预览 */
export interface ExpertResolveResult {
  hit: boolean
  alias: string
  cleaned: string
  warnings: string[]
  expert: Expert | null
}

export const api = {
  /* ============ 认证与用户 ============ */
  /** 读取当前登录人的最新资料：用于旧本地缓存补全新增字段（如手机号） */
  async me(): Promise<User> {
    const result = await request<{ id: string; name: string; account: string; role: string; department: string; status: string; tenantId?: string; avatar?: string; phone?: string }>(
      '/v1/auth/me')
    return {
      id: result.id,
      name: result.name,
      account: result.account,
      department: result.department,
      role: result.role as RoleKey,
      status: (result.status === '禁用' ? '禁用' : '启用') as User['status'],
      lastLogin: '',
      tenantId: result.tenantId,
      avatar: result.avatar ?? null,
      phone: result.phone ?? null
    }
  },

  async login(account: string, password: string): Promise<User> {
    const result = await request<{
      token: string
      expiresAt: string
      user: { id: string; name: string; account: string; role: string; department: string; status: string; tenantId?: string; avatar?: string; phone?: string }
    }>('/v1/auth/login', { method: 'POST', body: { account: account.trim(), password } })
    setToken(result.token)
    return {
      id: result.user.id,
      name: result.user.name,
      account: result.user.account,
      department: result.user.department,
      role: result.user.role as RoleKey,
      status: (result.user.status === '禁用' ? '禁用' : '启用') as User['status'],
      lastLogin: '',
      tenantId: result.user.tenantId,
      avatar: result.user.avatar ?? null,
      phone: result.user.phone ?? null
    }
  },

  /** 开发者自助注册：注册即登录 */
  async register(payload: { name: string; account: string; password: string; department?: string }): Promise<User> {
    const result = await request<BackendLoginResponse>('/v1/auth/register', { method: 'POST', body: payload })
    return adoptLogin(result)
  },

  /** SSO 登录配置 */
  async ssoConfig(): Promise<{
    enabled: boolean
    provider: string
    authorizeUrl: string
    clientId: string
    redirectUri: string
    scopes: string
  }> {
    return request('/v1/auth/sso/config')
  },

  /** SSO 回调：授权码换平台令牌 */
  async ssoCallback(code: string): Promise<User> {
    const result = await request<BackendLoginResponse>('/v1/auth/sso/callback', {
      method: 'POST',
      body: { code }
    })
    return adoptLogin(result)
  },

  async logout(): Promise<void> {
    try {
      await request('/v1/auth/logout', { method: 'POST' })
    } finally {
      setToken('')
    }
  },

  /** 更新当前登录人头像：avatar 为前端压缩后的 data URI，传空字符串清除 */
  async updateAvatar(avatar: string): Promise<User> {
    const result = await request<{ id: string; name: string; account: string; role: string; department: string; status: string; tenantId?: string; avatar?: string; phone?: string }>(
      '/v1/auth/avatar', { method: 'PUT', body: { avatar: avatar || null } })
    return {
      id: result.id,
      name: result.name,
      account: result.account,
      department: result.department,
      role: result.role as RoleKey,
      status: (result.status === '禁用' ? '禁用' : '启用') as User['status'],
      lastLogin: '',
      tenantId: result.tenantId,
      avatar: result.avatar ?? null,
      phone: result.phone ?? null
    }
  },

  /** 更新当前登录人资料（姓名、手机号） */
  async updateProfile(payload: { name: string; phone?: string }): Promise<User> {
    const result = await request<{ id: string; name: string; account: string; role: string; department: string; status: string; tenantId?: string; avatar?: string; phone?: string }>(
      '/v1/auth/profile', { method: 'PUT', body: { name: payload.name.trim(), phone: payload.phone?.trim() || null } })
    return {
      id: result.id,
      name: result.name,
      account: result.account,
      department: result.department,
      role: result.role as RoleKey,
      status: (result.status === '禁用' ? '禁用' : '启用') as User['status'],
      lastLogin: '',
      tenantId: result.tenantId,
      avatar: result.avatar ?? null,
      phone: result.phone ?? null
    }
  },

  async roles(): Promise<Role[]> {
    const rows = await request<BackendRole[]>('/v1/system/roles')
    return rows.map(row => ({
      ...row,
      key: row.key as RoleKey,
      modules: normalizeModules(row.modules)
    }))
  },

  /* ============ 系统设置 ============ */
  async settings(): Promise<SystemSettings> {
    const row = await request<Partial<SystemSettings>>('/v1/system/settings')
    return {
      platformName: row.platformName || '万象智合',
      platformSubtitle: row.platformSubtitle || 'OmniSynth',
      logo: row.logo || '',
      loginVisual: row.loginVisual || '',
      loginSlogan: row.loginSlogan || '',
      footerText: row.footerText || '',
      beianNo: row.beianNo || '',
      contactEmail: row.contactEmail || '',
      updatedAt: row.updatedAt || ''
    }
  },
  async updateSettings(payload: Partial<SystemSettings>): Promise<SystemSettings> {
    return request<SystemSettings>('/v1/system/settings', { method: 'PUT', body: payload })
  },

  /* ============ 平台加固状态（T-M16-14） ============ */
  /** 四行降级状态：统一身份 / 密钥托管 / 策略引擎 / MCP 传输 */
  async platformStatus(): Promise<PlatformStatus> {
    return request<PlatformStatus>('/v1/system/platform-status')
  },
  /** SSO 自检详情：协议、必填项缺失、是否可降级 */
  async ssoStatus(): Promise<SsoStatus> {
    return request<SsoStatus>('/v1/auth/sso/status')
  },
  async listSsoRoleMappings(): Promise<SsoRoleMapping[]> {
    return request<SsoRoleMapping[]>('/v1/auth/sso/role-mappings')
  },
  async listSsoRoleOptions(): Promise<SsoRoleOption[]> {
    return request<SsoRoleOption[]>('/v1/auth/sso/role-options')
  },
  async createSsoRoleMapping(payload: SsoRoleMappingPayload): Promise<SsoRoleMapping> {
    return request<SsoRoleMapping>('/v1/auth/sso/role-mappings', { method: 'POST', body: payload })
  },
  async updateSsoRoleMapping(id: string, payload: SsoRoleMappingPayload): Promise<SsoRoleMapping> {
    return request<SsoRoleMapping>(`/v1/auth/sso/role-mappings/${encodeURIComponent(id)}`, {
      method: 'PUT',
      body: payload
    })
  },
  async deleteSsoRoleMapping(id: string): Promise<void> {
    await request(`/v1/auth/sso/role-mappings/${encodeURIComponent(id)}`, { method: 'DELETE' })
  },
  async listSsoLogins(limit = 20): Promise<SsoLoginLog[]> {
    return request<SsoLoginLog[]>(`/v1/auth/sso/logins?limit=${limit}`)
  },

  async listPermissions(): Promise<PermissionItem[]> {
    return request<PermissionItem[]>('/v1/system/permissions')
  },

  async listUsers(): Promise<User[]> {
    const rows = await request<BackendUser[]>('/v1/system/users')
    return rows.map(toUser)
  },

  async toggleUser(id: string): Promise<User[]> {
    const users = await this.listUsers()
    const current = users.find(u => u.id === id)
    if (!current) throw new ApiError(404, '用户不存在')
    const next = current.status === '启用' ? '禁用' : '启用'
    await request(`/v1/system/users/${encodeURIComponent(id)}/status`, { method: 'POST', body: { status: next } })
    return this.listUsers()
  },

  /** 新建用户：密码为后端必填项，由管理员在弹窗中设置初始密码 */
  async addUser(payload: Omit<User, 'id' | 'lastLogin'>, password: string): Promise<User[]> {
    await request('/v1/system/users', {
      method: 'POST',
      body: {
        name: payload.name.trim(),
        account: payload.account.trim(),
        password,
        department: payload.department,
        role: payload.role,
        status: payload.status,
        tenantId: payload.tenantId
      }
    })
    return this.listUsers()
  },

  async updateUser(id: string, patch: Partial<Omit<User, 'id' | 'account'>>): Promise<User[]> {
    const users = await this.listUsers()
    const current = users.find(u => u.id === id)
    if (!current) throw new ApiError(404, '用户不存在')
    const merged = { ...current, ...patch }
    await request(`/v1/system/users/${encodeURIComponent(id)}`, {
      method: 'PUT',
      body: {
        name: merged.name,
        account: merged.account,
        password: null,
        department: merged.department,
        role: merged.role,
        status: merged.status,
        tenantId: merged.tenantId
      }
    })
    return this.listUsers()
  },

  async resetUserPassword(id: string, password: string): Promise<void> {
    await request(`/v1/system/users/${encodeURIComponent(id)}/password`, {
      method: 'POST',
      body: { password }
    })
  },

  /** 删除账号：后端会校验不能删除当前登录账号 */
  async deleteUser(id: string): Promise<User[]> {
    await request(`/v1/system/users/${encodeURIComponent(id)}`, { method: 'DELETE' })
    return this.listUsers()
  },

  /** 部门树 */
  async departmentTree(): Promise<DepartmentNode[]> {
    return request<DepartmentNode[]>('/v1/system/departments/tree')
  },

  async createDepartment(payload: { name: string; parentId?: string; sort?: number }): Promise<DepartmentNode> {
    return request<DepartmentNode>('/v1/system/departments', { method: 'POST', body: payload })
  },

  async updateDepartment(id: string, payload: { name: string; parentId?: string; sort?: number }): Promise<DepartmentNode> {
    return request<DepartmentNode>(`/v1/system/departments/${encodeURIComponent(id)}`, {
      method: 'PUT',
      body: payload
    })
  },

  async deleteDepartment(id: string): Promise<void> {
    await request(`/v1/system/departments/${encodeURIComponent(id)}`, { method: 'DELETE' })
  },

  /* ============ 字典管理 ============ */

  /** 字典类型列表（含字典项数量） */
  async dictTypes(): Promise<DictTypeItem[]> {
    return request<DictTypeItem[]>('/v1/system/dict/types')
  },

  async createDictType(payload: { code: string; name: string; description?: string; status?: string }): Promise<DictTypeItem> {
    return request<DictTypeItem>('/v1/system/dict/types', { method: 'POST', body: payload })
  },

  /** 更新字典类型：编码不可改，仅名称/备注/状态 */
  async updateDictType(id: string, payload: { name: string; description?: string; status?: string }): Promise<DictTypeItem> {
    return request<DictTypeItem>(`/v1/system/dict/types/${encodeURIComponent(id)}`, { method: 'PUT', body: payload })
  },

  /** 删除字典类型：后端连同其下字典项一并删除 */
  async deleteDictType(id: string): Promise<void> {
    await request(`/v1/system/dict/types/${encodeURIComponent(id)}`, { method: 'DELETE' })
  },

  /** 某字典类型的字典项列表（按排序值升序） */
  async dictItems(typeCode: string): Promise<DictEntryItem[]> {
    return request<DictEntryItem[]>(`/v1/system/dict/items?typeCode=${encodeURIComponent(typeCode)}`)
  },

  async createDictItem(payload: { typeCode: string; label: string; value: string; sortOrder: number; status?: string; description?: string }): Promise<DictEntryItem> {
    return request<DictEntryItem>('/v1/system/dict/items', { method: 'POST', body: payload })
  },

  async updateDictItem(id: string, payload: { label: string; value: string; sortOrder: number; status?: string; description?: string }): Promise<DictEntryItem> {
    return request<DictEntryItem>(`/v1/system/dict/items/${encodeURIComponent(id)}`, { method: 'PUT', body: payload })
  },

  async deleteDictItem(id: string): Promise<void> {
    await request(`/v1/system/dict/items/${encodeURIComponent(id)}`, { method: 'DELETE' })
  },

  /** 按字典编码取启用选项：供业务页面下拉框使用 */
  async dictOptions(code: string): Promise<DictOption[]> {
    return request<DictOption[]>(`/v1/system/dict/options/${encodeURIComponent(code)}`)
  },

  /** 批量按编码取启用选项：一次请求覆盖页面全部下拉，key 为字典编码 */
  async dictOptionsBatch(codes: string[]): Promise<Record<string, DictOption[]>> {
    return request<Record<string, DictOption[]>>('/v1/system/dict/options', { method: 'POST', body: { codes } })
  },

  /** 租户配额使用情况 */
  async tenantUsage(id: string): Promise<TenantUsageView> {
    return request<TenantUsageView>(`/v1/system/tenants/${encodeURIComponent(id)}/usage`)
  },

  async updateTenantQuota(id: string, callQuota: number): Promise<TenantUsageView> {
    return request<TenantUsageView>(`/v1/system/tenants/${encodeURIComponent(id)}/quota`, {
      method: 'POST',
      body: { callQuota }
    })
  },

  /* ============ 智能体广场 ============ */
  async listAgents(params: { status?: string; domain?: string; keyword?: string; owner?: string } = {}): Promise<Agent[]> {
    const search = new URLSearchParams()
    if (params.status) search.set('status', params.status)
    if (params.domain) search.set('domain', params.domain)
    if (params.keyword) search.set('keyword', params.keyword)
    if (params.owner) search.set('owner', params.owner)
    const query = search.toString()
    const rows = await request<BackendAgent[]>(`/v1/agents${query ? `?${query}` : ''}`)
    return rows.map(toAgent)
  },

  async getAgent(id: string): Promise<Agent | undefined> {
    try {
      const row = await request<BackendAgent>(`/v1/agents/${encodeURIComponent(id)}`)
      return toAgent(row)
    } catch (error) {
      if (error instanceof ApiError && error.code === 404) return undefined
      throw error
    }
  },

  async createAgent(payload: Partial<Agent> & {
    prompt?: string; modelId?: string; tools?: string[]; knowledgeIds?: string[]; apiKey?: string
  }): Promise<Agent> {
    const row = await request<BackendAgent>('/v1/agents', { method: 'POST', body: toAgentRequest(payload) })
    return toAgent(row)
  },

  /** 对话创建：由平台已接入的模型理解需求并返回草稿 */
  async agentDialogue(payload: {
    modelId: string
    messages: { role: 'user' | 'assistant'; content: string }[]
  }): Promise<AgentDialogueResult> {
    return request<AgentDialogueResult>('/v1/agents/dialogue', { method: 'POST', body: payload })
  },

  /** 更新智能体：先读取现有数据再合并，避免未传字段被后端默认值覆盖 */
  async updateAgent(id: string, patch: Partial<Agent> & {
    prompt?: string; modelId?: string; tools?: string[]; knowledgeIds?: string[]; version?: string
  }): Promise<Agent> {
    const current = await request<BackendAgent>(`/v1/agents/${encodeURIComponent(id)}`)
    const merged = { ...current, ...patch } as unknown as Partial<Agent> & {
      prompt?: string; modelId?: string; tools?: string[]; knowledgeIds?: string[]; version?: string
    }
    const row = await request<BackendAgent>(`/v1/agents/${encodeURIComponent(id)}`, {
      method: 'PUT',
      body: toAgentRequest(merged)
    })
    return toAgent(row)
  },

  /** 仅更新智能体头像：走独立端点，不受生命周期状态（已上线/待审核）限制；空串表示清除 */
  async updateAgentAvatar(id: string, avatar: string): Promise<Agent> {
    const row = await request<BackendAgent>(`/v1/agents/${encodeURIComponent(id)}/avatar`, {
      method: 'PUT',
      body: { avatar }
    })
    return toAgent(row)
  },

  /** 生命周期流转：submit / publish / offline（审批通过由审批中心驱动，不再直接灰度） */
  async changeAgentStatus(id: string, action: 'submit' | 'publish' | 'offline'): Promise<Agent> {
    const row = await request<BackendAgent>(`/v1/agents/${encodeURIComponent(id)}/${action}`, { method: 'POST' })
    return toAgent(row)
  },

  /** 保存为草稿：不触发审批流转，仅把当前配置固化回草稿态 */
  async saveAgentDraft(id: string): Promise<Agent> {
    const row = await request<BackendAgent>(`/v1/agents/${encodeURIComponent(id)}/draft`, { method: 'POST' })
    return toAgent(row)
  },

  async favorites(): Promise<string[]> {
    return request<string[]>('/v1/agents/favorites')
  },

  async toggleFavorite(id: string): Promise<string[]> {
    const current = await this.favorites()
    if (current.includes(id)) {
      await request(`/v1/agents/${encodeURIComponent(id)}/favorite`, { method: 'DELETE' })
    } else {
      await request(`/v1/agents/${encodeURIComponent(id)}/favorite`, { method: 'POST' })
    }
    return this.favorites()
  },

  /* ============ 工作流 ============ */
  /**
   * 工作流列表：支持后端已有的 status/domain/kw 筛选参数（不传则查全量），
   * kw 为关键词模糊匹配，status 为生命周期状态
   */
  async listWorkflows(params: { status?: string; domain?: string; kw?: string } = {}): Promise<Workflow[]> {
    const query = new URLSearchParams()
    if (params.status) query.set('status', params.status)
    if (params.domain) query.set('domain', params.domain)
    if (params.kw) query.set('kw', params.kw)
    const qs = query.toString()
    const rows = await request<BackendWorkflowCard[]>(`/v1/workflows${qs ? `?${qs}` : ''}`)
    return rows.map(toWorkflowCard)
  },

  async getWorkflow(id: string): Promise<Workflow | undefined> {
    try {
      const row = await request<BackendWorkflowDetail>(`/v1/workflows/${encodeURIComponent(id)}`)
      return toWorkflowDetail(row)
    } catch (error) {
      if (error instanceof ApiError && error.code === 404) return undefined
      throw error
    }
  },

  /** DSL 预校验：保存前调用，返回错误、警告与节点拓扑顺序 */
  async validateWorkflow(payload: Workflow): Promise<{
    valid: boolean
    errors: string[]
    warnings: string[]
    nodeCount: number
    edgeCount: number
    executionOrder: string[]
  }> {
    return request('/v1/workflows/validate', {
      method: 'POST',
      body: {
        dsl: {
          name: payload.name,
          version: payload.version,
          nodes: payload.nodes.map(n => ({ id: n.id, type: n.type, label: n.label, x: n.x, y: n.y, config: n.config })),
          edges: payload.edges.map(e => ({ id: e.id, source: e.source, target: e.target, label: e.label }))
        }
      }
    })
  },

  async saveWorkflow(payload: Workflow): Promise<Workflow> {
    const dsl = {
      name: payload.name,
      version: payload.version,
      nodes: payload.nodes.map(n => ({ id: n.id, type: n.type, label: n.label, x: n.x, y: n.y, config: n.config })),
      edges: payload.edges.map(e => ({ id: e.id, source: e.source, target: e.target, label: e.label }))
    }
    const row = await request<BackendWorkflowDetail>(`/v1/workflows/${encodeURIComponent(payload.id)}`, {
      method: 'PUT',
      body: { dsl, note: '保存画布', newVersion: false }
    })
    return toWorkflowDetail(row)
  },

  /** 保存新版本：读取最新 DSL 后按后端版本链规则自增次版本号 */
  async saveWorkflowVersion(id: string, note: string): Promise<Workflow | undefined> {
    const detail = await request<BackendWorkflowDetail>(`/v1/workflows/${encodeURIComponent(id)}`)
    const row = await request<BackendWorkflowDetail>(`/v1/workflows/${encodeURIComponent(id)}`, {
      method: 'PUT',
      body: {
        dsl: { name: detail.card.name, version: detail.card.version, nodes: detail.nodes, edges: detail.edges },
        note,
        newVersion: true
      }
    })
    return toWorkflowDetail(row)
  },

  async createWorkflow(name: string): Promise<Workflow> {
    const row = await request<BackendWorkflowCard>('/v1/workflows', { method: 'POST', body: { name } })
    return toWorkflowCard(row)
  },

  /**
   * 自主规划：把业务目标生成为工作流 DAG 预览稿（不落库）。
   * 用户确认后再调用 createWorkflow + saveWorkflow 写库，避免模型产出直接进流程库。
   */
  async generateWorkflow(goal: string, name?: string, maxNodes?: number): Promise<GeneratedWorkflow> {
    return request<GeneratedWorkflow>('/v1/workflows/generate', {
      method: 'POST',
      body: { goal, name: name || '', modelId: '', maxNodes: maxNodes || 0 }
    })
  },

  async publishWorkflow(id: string): Promise<Workflow> {
    const row = await request<BackendWorkflowCard>(`/v1/workflows/${encodeURIComponent(id)}/publish`, { method: 'POST' })
    return toWorkflowCard(row)
  },

  /** 提交审核：进入待审核并生成统一审批单 */
  async submitWorkflow(id: string): Promise<Workflow> {
    const row = await request<BackendWorkflowCard>(`/v1/workflows/${encodeURIComponent(id)}/submit`, { method: 'POST' })
    return toWorkflowCard(row)
  },

  /** 下线工作流 */
  async offlineWorkflow(id: string): Promise<Workflow> {
    const row = await request<BackendWorkflowCard>(`/v1/workflows/${encodeURIComponent(id)}/offline`, { method: 'POST' })
    return toWorkflowCard(row)
  },

  /* ============ 创建中心资源 ============ */
  async listComponents(): Promise<ComponentItem[]> {
    const rows = await request<BackendComponent[]>('/v1/components')
    return rows.map(toComponentItem)
  },

  /** 更新组件：仅提交可编辑字段，调用/成功率等运行指标由后端维护 */
  async updateComponent(id: string, payload: CatalogItemPayload): Promise<ComponentItem> {
    const row = await request<BackendComponent>(`/v1/components/${encodeURIComponent(id)}`, {
      method: 'PUT',
      body: payload
    })
    return toComponentItem(row)
  },

  /** 删除组件：后端会校验引用关系 */
  async deleteComponent(id: string): Promise<void> {
    await request(`/v1/components/${encodeURIComponent(id)}`, { method: 'DELETE' })
  },

  /**
   * 组件升技能（T-M3-03）：把 SKILL.md 内容写到既有组件上，不新建技能记录。
   * 解析失败时后端返回 400 且消息带行号，直接透传给用户即可定位原文。
   */
  async upgradeComponentToSkill(id: string, content: string, overwrite = true): Promise<SkillImportResult> {
    return request<SkillImportResult>(`/v1/components/${encodeURIComponent(id)}/skill`, {
      method: 'POST',
      body: { content, overwrite }
    })
  },

  /** 真实执行原子能力（T-M3-04）：后端按分类走知识库检索或模型路由，不返回模拟结果 */
  async runAtom(atomId: string, input: Record<string, unknown>): Promise<AtomRunResult> {
    return request<AtomRunResult>('/v1/atoms/run', { method: 'POST', body: { atomId, input } })
  },

  /** 导入 SKILL.md 创建技能（T-M3-02）：别名已存在时由 overwrite 决定覆盖或报错 */
  async importSkill(content: string, overwrite = false): Promise<SkillImportResult> {
    return request<SkillImportResult>('/v1/skills/import', {
      method: 'POST',
      body: { content, overwrite }
    })
  },

  /** 技能广场（T-M3-06）：复用组件中心数据，仅返回技能形态记录 */
  async listSkills(keyword?: string, category?: string): Promise<SkillSquareView> {
    const qs = new URLSearchParams()
    if (keyword) qs.set('keyword', keyword)
    if (category && category !== '全部') qs.set('category', category)
    const suffix = qs.toString() ? `?${qs.toString()}` : ''
    return request<SkillSquareView>(`/v1/skills${suffix}`)
  },

  /** 技能上下架（T-M3-15）：已上架技能须先下架才能删除，重新上架走审批 */
  async changeSkillStatus(id: string, status: '已下架' | '待上架'): Promise<SkillCardView> {
    return request<SkillCardView>(`/v1/skills/${encodeURIComponent(id)}/status`, {
      method: 'POST',
      body: { status }
    })
  },

  /**
   * 技能上架前安全扫描（T-M3-12）：高危项直接阻断上架，
   * 报告随响应返回，用于上架前展示风险明细。
   */
  async scanSkill(id: string, content?: string): Promise<DevScanResult> {
    return request<DevScanResult>(`/v1/skills/${encodeURIComponent(id)}/scan`, {
      method: 'POST',
      body: content ? { content } : {}
    })
  },

  async listAtoms(): Promise<AtomComponent[]> {
    const rows = await request<BackendAtom[]>('/v1/atoms')
    return rows.map(toAtomComponent)
  },

  /** 更新原子组件：仅提交可编辑字段，调用/P95/成功率等运行指标由后端维护 */
  async updateAtom(id: string, payload: CatalogItemPayload): Promise<AtomComponent> {
    const row = await request<BackendAtom>(`/v1/atoms/${encodeURIComponent(id)}`, {
      method: 'PUT',
      body: payload
    })
    return toAtomComponent(row)
  },

  /** 删除原子组件 */
  async deleteAtom(id: string): Promise<void> {
    await request(`/v1/atoms/${encodeURIComponent(id)}`, { method: 'DELETE' })
  },

  /** 组件中心统计：组件数 / 原子能力数 / 已上线数 / 累计调用 */
  async catalogStats(): Promise<CatalogStatsView> {
    return request<CatalogStatsView>('/v1/catalog/stats')
  },

  async listKnowledge(): Promise<KnowledgeBase[]> {
    return request<KnowledgeBase[]>('/v1/knowledge-bases')
  },

  async addKnowledge(name: string, visibility: KnowledgeBase['visibility']): Promise<KnowledgeBase[]> {
    await request('/v1/knowledge-bases', { method: 'POST', body: { name, visibility } })
    return this.listKnowledge()
  },

  /* ============ M4 记忆系统 ============ */
  async memoryStats(): Promise<MemoryStats> {
    return request<MemoryStats>('/v1/memory/stats')
  },

  async listMemoryVersions(): Promise<MemoryVersion[]> {
    return request<MemoryVersion[]>('/v1/memory/versions')
  },

  async createMemoryVersion(payload: { name: string; description?: string }): Promise<MemoryVersion> {
    return request<MemoryVersion>('/v1/memory/versions', { method: 'POST', body: payload })
  },

  async updateMemoryVersion(id: string, payload: { name: string; description?: string }): Promise<MemoryVersion> {
    return request<MemoryVersion>(`/v1/memory/versions/${encodeURIComponent(id)}`, { method: 'PUT', body: payload })
  },

  async activateMemoryVersion(id: string): Promise<MemoryVersion> {
    return request<MemoryVersion>(`/v1/memory/versions/${encodeURIComponent(id)}/activate`, { method: 'POST' })
  },

  async deleteMemoryVersion(id: string): Promise<void> {
    await request(`/v1/memory/versions/${encodeURIComponent(id)}`, { method: 'DELETE' })
  },

  async listMemoryItems(query: { versionId?: string; status?: string; keyword?: string } = {}): Promise<MemoryItem[]> {
    const search = new URLSearchParams()
    if (query.versionId) search.set('versionId', query.versionId)
    if (query.status) search.set('status', query.status)
    if (query.keyword) search.set('keyword', query.keyword)
    const suffix = search.toString() ? `?${search.toString()}` : ''
    return request<MemoryItem[]>(`/v1/memory/items${suffix}`)
  },

  async createMemoryItem(payload: {
    versionId: string
    category: string
    content: string
    importance?: number
  }): Promise<MemoryItem> {
    return request<MemoryItem>('/v1/memory/items', { method: 'POST', body: payload })
  },

  async updateMemoryItem(id: string, payload: {
    category?: string
    content?: string
    importance?: number
    enabled?: boolean
  }): Promise<MemoryItem> {
    return request<MemoryItem>(`/v1/memory/items/${encodeURIComponent(id)}`, { method: 'PUT', body: payload })
  },

  async deleteMemoryItem(id: string): Promise<void> {
    await request(`/v1/memory/items/${encodeURIComponent(id)}`, { method: 'DELETE' })
  },

  async memoryCategories(): Promise<string[]> {
    return request<string[]>('/v1/memory/categories')
  },

  /** 待确认记忆批量采纳（accept=false 即忽略并删除） */
  async batchConfirmMemory(ids: string[], accept: boolean): Promise<{ changed: number }> {
    return request<{ changed: number }>('/v1/memory/pending/batch', { method: 'POST', body: { ids, accept } })
  },

  /** 单条待确认记忆采纳，可在采纳时顺带修订条目内容 */
  async confirmMemoryItem(id: string, content?: string): Promise<Record<string, unknown>> {
    return request<Record<string, unknown>>(`/v1/memory/items/${encodeURIComponent(id)}/confirm`, {
      method: 'POST',
      body: content ? { content } : {}
    })
  },

  /** 从一段文本即时抽取候选（不落库），用于「从这句话记住」入口 */
  async extractMemory(text: string): Promise<{ candidates: MemoryCandidate[] }> {
    return request<{ candidates: MemoryCandidate[] }>('/v1/memory/extract', { method: 'POST', body: { text } })
  },

  /** 扫描可遗忘记忆：只标记 stale，不删除 */
  async scanMemoryStale(): Promise<{ marked: number }> {
    return request<{ marked: number }>('/v1/memory/forget/scan', { method: 'POST' })
  },

  /** 清理已标记的记忆 */
  async purgeMemoryStale(): Promise<{ removed: number }> {
    return request<{ removed: number }>('/v1/memory/forget/purge', { method: 'POST' })
  },

  /* ============ M6 提示词模板 ============ */
  async promptCategories(): Promise<string[]> {
    return request<string[]>('/v1/prompts/categories')
  },

  async listPrompts(query: { keyword?: string; status?: string } = {}): Promise<PromptTemplate[]> {
    const search = new URLSearchParams()
    if (query.keyword) search.set('keyword', query.keyword)
    if (query.status) search.set('status', query.status)
    const suffix = search.toString() ? `?${search.toString()}` : ''
    return request<PromptTemplate[]>(`/v1/prompts${suffix}`)
  },

  async promptDetail(id: string): Promise<PromptTemplate> {
    return request<PromptTemplate>(`/v1/prompts/${encodeURIComponent(id)}`)
  },

  async createPrompt(payload: PromptTemplatePayload): Promise<PromptTemplate> {
    return request<PromptTemplate>('/v1/prompts', { method: 'POST', body: payload })
  },

  async updatePrompt(id: string, payload: PromptTemplatePayload): Promise<PromptTemplate> {
    return request<PromptTemplate>(`/v1/prompts/${encodeURIComponent(id)}`, { method: 'PUT', body: payload })
  },

  async deletePrompt(id: string): Promise<void> {
    await request(`/v1/prompts/${encodeURIComponent(id)}`, { method: 'DELETE' })
  },

  async promptVersions(id: string): Promise<PromptTemplateVersion[]> {
    return request<PromptTemplateVersion[]>(`/v1/prompts/${encodeURIComponent(id)}/versions`)
  },

  async rollbackPrompt(id: string, versionId: string): Promise<PromptTemplate> {
    return request<PromptTemplate>(
      `/v1/prompts/${encodeURIComponent(id)}/versions/${encodeURIComponent(versionId)}/rollback`,
      { method: 'POST' })
  },

  async submitPrompt(id: string): Promise<PromptTemplate> {
    return request<PromptTemplate>(`/v1/prompts/${encodeURIComponent(id)}/submit`, { method: 'POST' })
  },

  async offlinePrompt(id: string): Promise<PromptTemplate> {
    return request<PromptTemplate>(`/v1/prompts/${encodeURIComponent(id)}/offline`, { method: 'POST' })
  },

  /** 插值预览：不调用模型，只回显渲染结果与缺失变量 */
  async renderPrompt(id: string, variables: Record<string, string>): Promise<PromptRenderResult> {
    return request<PromptRenderResult>(`/v1/prompts/${encodeURIComponent(id)}/render`,
      { method: 'POST', body: { variables } })
  },

  async comparePrompts(payload: {
    templateIds: string[]
    modelRefs: string[]
    input: string
    variables: Record<string, string>
  }): Promise<PromptDebugCompareResult> {
    return request<PromptDebugCompareResult>('/v1/prompts/debug/compare', { method: 'POST', body: payload })
  },

  async savePromptRun(payload: {
    title: string
    input: string
    variables: string
    results: string
    templateIds: string[]
    modelRefs: string[]
  }): Promise<PromptDebugRun> {
    return request<PromptDebugRun>('/v1/prompts/debug/runs', { method: 'POST', body: payload })
  },

  async listPromptRuns(): Promise<PromptDebugRun[]> {
    return request<PromptDebugRun[]>('/v1/prompts/debug/runs')
  },

  async deletePromptRun(id: string): Promise<void> {
    await request(`/v1/prompts/debug/runs/${encodeURIComponent(id)}`, { method: 'DELETE' })
  },

  /* ============ M6 专家体系 ============ */
  async expertCategories(): Promise<string[]> {
    return request<string[]>('/v1/experts/categories')
  },

  async listExperts(query: { scope?: string; keyword?: string; category?: string } = {}): Promise<Expert[]> {
    const search = new URLSearchParams()
    if (query.scope) search.set('scope', query.scope)
    if (query.keyword) search.set('keyword', query.keyword)
    if (query.category) search.set('category', query.category)
    const suffix = search.toString() ? `?${search.toString()}` : ''
    return request<Expert[]>(`/v1/experts${suffix}`)
  },

  async expertDetail(id: string): Promise<Expert> {
    return request<Expert>(`/v1/experts/${encodeURIComponent(id)}`)
  },

  async createExpert(payload: ExpertPayload): Promise<Expert> {
    return request<Expert>('/v1/experts', { method: 'POST', body: payload })
  },

  async updateExpert(id: string, payload: ExpertPayload): Promise<Expert> {
    return request<Expert>(`/v1/experts/${encodeURIComponent(id)}`, { method: 'PUT', body: payload })
  },

  async deleteExpert(id: string): Promise<void> {
    await request(`/v1/experts/${encodeURIComponent(id)}`, { method: 'DELETE' })
  },

  async submitExpert(id: string): Promise<Expert> {
    return request<Expert>(`/v1/experts/${encodeURIComponent(id)}/submit`, { method: 'POST' })
  },

  async offlineExpert(id: string): Promise<Expert> {
    return request<Expert>(`/v1/experts/${encodeURIComponent(id)}/offline`, { method: 'POST' })
  },

  async exportExpert(id: string): Promise<Record<string, unknown>> {
    return request<Record<string, unknown>>(`/v1/experts/${encodeURIComponent(id)}/export`)
  },

  async importExpert(payload: Record<string, unknown>): Promise<Expert> {
    return request<Expert>('/v1/experts/import', { method: 'POST', body: payload })
  },

  async resolveExpert(text: string): Promise<ExpertResolveResult> {
    return request<ExpertResolveResult>('/v1/experts/resolve', { method: 'POST', body: { text } })
  },

  async listModels(): Promise<ModelItem[]> {
    return request<ModelItem[]>('/v1/models')
  },
  async toggleModel(id: string): Promise<ModelItem[]> {
    await request(`/v1/models/${encodeURIComponent(id)}/toggle`, { method: 'POST' })
    return this.listModels()
  },

  async listMcp(): Promise<McpService[]> {
    return request<McpService[]>('/v1/mcp/services')
  },

  /** 某 MCP 服务下的工具清单（工作台「从 MCP 服务目录选择工具」用） */
  async listMcpTools(serviceId: string): Promise<McpToolView[]> {
    return request<McpToolView[]>(`/v1/mcp/services/${encodeURIComponent(serviceId)}/tools`)
  },

  /* ============ 我的工作：会话 / 任务 / 待办 ============ */
  async listSessions(): Promise<ChatSession[]> {
    const rows = await request<Parameters<typeof toSession>[0][]>('/v1/chat/sessions')
    return rows.map(toSession)
  },

  async startSession(payload: {
    agentId?: string
    agentName?: string
    title?: string
    modelId?: string
    knowledgeBaseIds?: string[]
    /** 生成参数：随会话落地，本会话每条消息都按此调用模型；不传走平台默认 */
    temperature?: number
    topP?: number
    maxTokens?: number
    frequencyPenalty?: number
  }): Promise<ChatSession> {
    const row = await request<Parameters<typeof toSession>[0]>('/v1/chat/sessions', { method: 'POST', body: payload })
    return toSession(row)
  },

  /** 单个会话详情：含历史消息（思考过程与引用来源均从后端回读） */
  async sessionDetail(id: string): Promise<ChatSession> {
    const row = await request<Parameters<typeof toSession>[0]>(`/v1/chat/sessions/${encodeURIComponent(id)}`)
    return toSession(row)
  },

  /** 发送消息并返回完整会话、Token 用量与真实耗时 */
  async chatReply(sessionId: string, content: string): Promise<ChatReplyResult> {
    const reply = await request<{
      sessionId: string
      message: { role: string; content: string; time: string }
      tokens: number
      latencyMs: number
    }>(`/v1/chat/sessions/${encodeURIComponent(sessionId)}/messages`, {
      method: 'POST',
      body: { content }
    })
    const row = await request<Parameters<typeof toSession>[0]>(`/v1/chat/sessions/${encodeURIComponent(sessionId)}`)
    return { session: toSession(row), tokens: reply.tokens, latencyMs: reply.latencyMs }
  },

  async sendMessage(sessionId: string, content: string): Promise<ChatSession | undefined> {
    try {
      const result = await this.chatReply(sessionId, content)
      return result.session
    } catch (error) {
      if (error instanceof ApiError && error.code === 404) return undefined
      throw error
    }
  },

  /** 结束会话：保留历史消息，仅把状态置为已结束 */
  async closeSession(id: string): Promise<ChatSession> {
    const row = await request<Parameters<typeof toSession>[0]>(
      `/v1/chat/sessions/${encodeURIComponent(id)}/close`, { method: 'POST' })
    return toSession(row)
  },

  /** 删除会话：级联删除消息 */
  async deleteSession(id: string): Promise<void> {
    await request(`/v1/chat/sessions/${encodeURIComponent(id)}`, { method: 'DELETE' })
  },

  /** 消息反馈：点赞 / 点踩（可带原因），返回更新后的消息 */
  async feedbackMessage(messageId: string, rating: 'up' | 'down', reason?: string): Promise<ChatMessage> {
    const row = await request<Parameters<typeof toMessage>[0]>(
      `/v1/chat/messages/${encodeURIComponent(messageId)}/feedback`,
      { method: 'POST', body: { rating, reason } })
    return toMessage(row)
  },

  /** 重新生成：以上一条用户提问为准覆盖该助手回答 */
  async regenerateMessage(messageId: string): Promise<ChatMessage> {
    const row = await request<Parameters<typeof toMessage>[0]>(
      `/v1/chat/messages/${encodeURIComponent(messageId)}/regenerate`, { method: 'POST' }, 120000)
    return toMessage(row)
  },

  /** 智能体提示词只读视图：对话页展示系统提示词与知识库绑定 */
  async agentPrompt(agentId: string): Promise<AgentPromptView> {
    return request<AgentPromptView>(`/v1/chat/agents/${encodeURIComponent(agentId)}/prompt`)
  },

  /** 会话附件上传：文本类文件抽取后作为用户消息进入上下文 */
  async uploadChatAttachment(sessionId: string, file: File): Promise<ChatMessage> {
    const form = new FormData()
    form.append('file', file)
    const row = await request<Parameters<typeof toMessage>[0]>(
      `/v1/chat/sessions/${encodeURIComponent(sessionId)}/attachments`,
      { method: 'POST', body: form }, 60000)
    return toMessage(row)
  },

  /** 对话附件上传（不绑定会话）：返回抽取后的文本，供外部托管对话与模型直接对话使用 */
  async uploadChatFile(file: File): Promise<{ text: string; name: string; url: string | null }> {
    const form = new FormData()
    form.append('file', file)
    const row = await request<{ part?: ChatContentPart; reference?: string }>(
      '/v1/chat/upload', { method: 'POST', body: form }, 60000)
    const part = row.part
    return {
      text: part?.text || '',
      name: part?.name || file.name,
      url: part?.url || null
    }
  },

  /**
   * 语音转写（T-M5-04）。
   *
   * <p>服务端未配置 ASR 时返回 {@code degraded=true}，前端据此回退浏览器识别。</p>
   */
  async chatAsr(file: File): Promise<{ text: string | null; provider: string; degraded: boolean; message: string | null }> {
    const form = new FormData()
    form.append('file', file)
    return request('/v1/chat/asr', { method: 'POST', body: form }, 60000)
  },

  /** 输入约束（T-M5-05）：单文件上限、文件数上限与允许类型 */
  async chatInputLimits(): Promise<{
    maxBytes: number
    maxFiles: number
    allowedImageTypes: string[]
    allowedFileTypes: string[]
    maxParts: number
  }> {
    return request('/v1/chat/input-limits')
  },

  /* ============ 模型 Token 计量与成本 ============ */
  async modelUsage(): Promise<ModelUsageView[]> {
    return request<ModelUsageView[]>('/v1/models/usage')
  },

  async modelCostReport(): Promise<ModelCostReport> {
    return request<ModelCostReport>('/v1/models/cost-report')
  },

  async setModelQuota(id: string, tokenQuota: number): Promise<ModelUsageView> {
    return request<ModelUsageView>(`/v1/models/${encodeURIComponent(id)}/quota`, {
      method: 'POST',
      body: { tokenQuota }
    })
  },

  /* ============ 开发者平台：应用 / AppKey / 体检 / 账单 ============ */
  async listDevApps(scope: 'mine' | 'all' = 'mine'): Promise<DevAppView[]> {
    return request<DevAppView[]>(`/v1/developer/apps?scope=${scope}`)
  },

  async createDevApp(payload: { name: string; description?: string; endpoint?: string; environment?: string }): Promise<DevAppView> {
    return request<DevAppView>('/v1/developer/apps', { method: 'POST', body: payload })
  },

  /**
   * 应用信息/状态更新：PUT /api/v1/developer/apps/{id}，
   * 契约 body 为 { name?, callQuota?, status? }（status 取值 开发中/已上线/已停用），
   * 兼容携带编辑弹窗的基础信息字段，响应与列表项相同
   */
  async updateDevApp(id: string, payload: {
    name?: string
    callQuota?: number
    status?: '开发中' | '已上线' | '已停用'
    description?: string
    endpoint?: string
    environment?: string
  }): Promise<DevAppView> {
    return request<DevAppView>(`/v1/developer/apps/${encodeURIComponent(id)}`, { method: 'PUT', body: payload })
  },

  async deleteDevApp(id: string): Promise<void> {
    await request(`/v1/developer/apps/${encodeURIComponent(id)}`, { method: 'DELETE' })
  },

  async listAppKeys(appId: string): Promise<DevKeyView[]> {
    return request<DevKeyView[]>(`/v1/developer/apps/${encodeURIComponent(appId)}/keys`)
  },

  async createAppKey(appId: string, payload: { name?: string; callQuota?: number }): Promise<DevKeyCreated> {
    return request<DevKeyCreated>(`/v1/developer/apps/${encodeURIComponent(appId)}/keys`, {
      method: 'POST',
      body: payload
    })
  },

  async revokeAppKey(appId: string, keyId: string): Promise<void> {
    await request(`/v1/developer/apps/${encodeURIComponent(appId)}/keys/${encodeURIComponent(keyId)}`, {
      method: 'DELETE'
    })
  },

  async scanDevApp(appId: string): Promise<DevScanResult> {
    return request<DevScanResult>(`/v1/developer/apps/${encodeURIComponent(appId)}/scan`, { method: 'POST' })
  },

  async devBilling(appId: string, period = ''): Promise<DevBilling> {
    const query = period ? `?period=${encodeURIComponent(period)}` : ''
    return request<DevBilling>(`/v1/developer/apps/${encodeURIComponent(appId)}/billing${query}`)
  },

  /** AppKey 校验：供网关联调验证密钥有效性，无效密钥由后端抛出 401 业务错误 */
  async verifyAppKey(appKey: string): Promise<boolean> {
    return request<boolean>('/v1/developer/verify', { method: 'POST', body: { appKey } })
  },

  /* ============ 开发者平台：发布渠道（T-M11-05） ============ */
  async listDevChannels(scope: 'mine' | 'all' = 'mine'): Promise<DevChannelView[]> {
    return request<DevChannelView[]>(`/v1/developer/channels?scope=${scope}`)
  },

  async createDevChannel(payload: DevChannelPayload): Promise<DevChannelView> {
    return request<DevChannelView>('/v1/developer/channels', { method: 'POST', body: payload })
  },

  async updateDevChannel(id: string, payload: DevChannelPayload): Promise<DevChannelView> {
    return request<DevChannelView>(`/v1/developer/channels/${encodeURIComponent(id)}`, {
      method: 'PUT',
      body: payload
    })
  },

  async deleteDevChannel(id: string): Promise<void> {
    await request(`/v1/developer/channels/${encodeURIComponent(id)}`, { method: 'DELETE' })
  },

  async listTasks(): Promise<WorkTask[]> {
    const rows = await request<BackendExecution[]>('/v1/executions?mine=true')
    return rows.map(toWorkTask)
  },

  async listHitl(): Promise<HitlTask[]> {
    const rows = await request<BackendHitl[]>('/v1/hitl/tasks')
    return rows.map(toHitlTask)
  },

  /** 发布审批列表：pending 待我审批 / processed 我已处理 / mine 我发起的 / all 全部 */
  async listApprovals(scope: 'pending' | 'processed' | 'mine' | 'all' = 'pending'): Promise<ApprovalTask[]> {
    return request<ApprovalTask[]>(`/v1/approvals?scope=${scope}`)
  },

  /** 审批分页 + 关键词检索 */
  async listApprovalsPage(
    scope: 'pending' | 'processed' | 'mine' | 'all',
    page = 1,
    size = 10,
    keyword = ''
  ): Promise<ApprovalPage> {
    const query = new URLSearchParams({ scope, page: String(page), size: String(size) })
    if (keyword.trim()) query.set('keyword', keyword.trim())
    return request<ApprovalPage>(`/v1/approvals/page?${query.toString()}`)
  },

  async decideHitl(id: string, approved: boolean, opinion: string): Promise<HitlTask[]> {
    await request(`/v1/hitl/tasks/${encodeURIComponent(id)}/decide`, {
      method: 'POST',
      body: { approved, opinion }
    })
    return this.listHitl()
  },

  /** 审批决策：approve 通过 / reject 驳回（意见必填） */
  async decideApproval(id: string, decision: 'approve' | 'reject', opinion = ''): Promise<ApprovalTask> {
    return request<ApprovalTask>(`/v1/approvals/${encodeURIComponent(id)}/${decision}`, {
      method: 'POST',
      body: { opinion }
    })
  },

  /** 申请人撤回待审批申请 */
  async withdrawApproval(id: string): Promise<ApprovalTask> {
    return request<ApprovalTask>(`/v1/approvals/${encodeURIComponent(id)}/withdraw`, { method: 'POST' })
  },

  /* ============ 反馈中心 ============ */
  async createFeedback(payload: {
    sessionId: string
    rating: number
    tags?: string[]
    comment?: string
  }): Promise<FeedbackView> {
    return request<FeedbackView>('/v1/feedback', { method: 'POST', body: payload })
  },

  async listFeedback(scope: 'mine' | 'all' = 'mine'): Promise<FeedbackView[]> {
    return request<FeedbackView[]>(`/v1/feedback?scope=${scope}`)
  },

  async feedbackStats(): Promise<FeedbackStats> {
    return request<FeedbackStats>('/v1/feedback/stats')
  },

  /* ============ 版本历史 ============ */
  async agentVersions(id: string): Promise<VersionItemView[]> {
    return request<VersionItemView[]>(`/v1/agents/${encodeURIComponent(id)}/versions`)
  },

  async agentVersion(id: string, version: string): Promise<{ version: string; savedAt: string; operator: string; note: string; config: Record<string, unknown> }> {
    return request(`/v1/agents/${encodeURIComponent(id)}/versions/${encodeURIComponent(version)}`)
  },

  async compareAgentVersions(id: string, left: string, right: string): Promise<VersionDiffView> {
    return request<VersionDiffView>(
      `/v1/agents/${encodeURIComponent(id)}/versions/compare?left=${encodeURIComponent(left)}&right=${encodeURIComponent(right)}`)
  },

  async rollbackAgentVersion(id: string, version: string): Promise<Agent> {
    const row = await request<BackendAgent>(
      `/v1/agents/${encodeURIComponent(id)}/versions/${encodeURIComponent(version)}/rollback`, { method: 'POST' })
    return toAgent(row)
  },

  async workflowVersions(id: string): Promise<VersionItemView[]> {
    const detail = await request<BackendWorkflowDetail>(`/v1/workflows/${encodeURIComponent(id)}`)
    return detail.versions || []
  },

  /** 工作流指定版本快照：完整节点与连线，用于查看历史版本内容 */
  async workflowVersionDetail(id: string, version: string): Promise<WorkflowVersionSnapshotView> {
    return request<WorkflowVersionSnapshotView>(
      `/v1/workflows/${encodeURIComponent(id)}/versions/${encodeURIComponent(version)}`)
  },

  /** 工作流版本对比：后端 WorkflowDetailDto.VersionDiff 含节点/连线差异 */
  async compareWorkflowVersions(id: string, left: string, right: string): Promise<WorkflowVersionDiffView> {
    return request<WorkflowVersionDiffView>(
      `/v1/workflows/${encodeURIComponent(id)}/versions/compare?left=${encodeURIComponent(left)}&right=${encodeURIComponent(right)}`)
  },

  async rollbackWorkflowVersion(id: string, version: string): Promise<Workflow> {
    const row = await request<BackendWorkflowDetail>(
      `/v1/workflows/${encodeURIComponent(id)}/versions/${encodeURIComponent(version)}/rollback`, { method: 'POST' })
    return toWorkflowDetail(row)
  },

  /* ============ 站内通知 ============ */
  async listNotifications(): Promise<NotificationView[]> {
    return request<NotificationView[]>('/v1/notifications')
  },

  async unreadNotificationCount(): Promise<number> {
    const result = await request<{ count: number }>('/v1/notifications/unread-count')
    return result.count
  },

  async markNotificationRead(id: string): Promise<void> {
    await request(`/v1/notifications/${encodeURIComponent(id)}/read`, { method: 'POST' })
  },

  async markAllNotificationsRead(): Promise<void> {
    await request('/v1/notifications/read-all', { method: 'POST' })
  },

  /* ============ 治理中心 ============ */
  async listAudits(): Promise<AuditLog[]> {
    const rows = await request<BackendAudit[]>('/v1/governance/audits?limit=200')
    return rows.map(toAudit)
  },

  async governanceStats(): Promise<GovernanceStats> {
    return request<GovernanceStats>('/v1/governance/stats')
  },

  async listSensitiveWords(): Promise<SensitiveWordView[]> {
    return request<SensitiveWordView[]>('/v1/governance/sensitive-words')
  },

  async addSensitiveWord(payload: {
    word: string
    category?: string
    level?: string
    action?: string
    replacement?: string
    status?: string
  }): Promise<SensitiveWordView> {
    return request<SensitiveWordView>('/v1/governance/sensitive-words', { method: 'POST', body: payload })
  },

  async updateSensitiveWord(id: string, payload: {
    word: string
    category?: string
    level?: string
    action?: string
    replacement?: string
    status?: string
  }): Promise<SensitiveWordView> {
    return request<SensitiveWordView>(`/v1/governance/sensitive-words/${encodeURIComponent(id)}`, {
      method: 'PUT',
      body: payload
    })
  },

  async deleteSensitiveWord(id: string): Promise<void> {
    await request(`/v1/governance/sensitive-words/${encodeURIComponent(id)}`, { method: 'DELETE' })
  },

  /** 文本合规检测：命中启用词条时返回明细与脱敏文本，高风险命中会自动登记风险事件 */
  async checkSensitiveText(text: string): Promise<SensitiveCheckResult> {
    return request<SensitiveCheckResult>('/v1/governance/sensitive-words/check', {
      method: 'POST',
      body: { text }
    })
  },

  async listPolicies(): Promise<PolicyView[]> {
    return request<PolicyView[]>('/v1/governance/policies')
  },

  async createPolicy(payload: {
    name: string
    level?: string
    scope?: string
    rule?: string
    enabled?: boolean
  }): Promise<PolicyView> {
    return request<PolicyView>('/v1/governance/policies', { method: 'POST', body: payload })
  },

  async updatePolicy(id: string, payload: {
    name: string
    level?: string
    scope?: string
    rule?: string
    enabled?: boolean
  }): Promise<PolicyView> {
    return request<PolicyView>(`/v1/governance/policies/${encodeURIComponent(id)}`, {
      method: 'PUT',
      body: payload
    })
  },

  async listRisks(status?: string): Promise<RiskView[]> {
    const query = status ? `?status=${encodeURIComponent(status)}` : ''
    return request<RiskView[]>(`/v1/governance/risks${query}`)
  },

  async createRisk(payload: {
    title: string
    level?: string
    type?: string
    target?: string
    detail?: string
  }): Promise<RiskView> {
    return request<RiskView>('/v1/governance/risks', { method: 'POST', body: payload })
  },

  async resolveRisk(id: string, resolution: string): Promise<RiskView> {
    return request<RiskView>(`/v1/governance/risks/${encodeURIComponent(id)}/resolve`, {
      method: 'POST',
      body: { resolution }
    })
  },

  async listSecrets(): Promise<SecretView[]> {
    return request<SecretView[]>('/v1/governance/secrets')
  },

  /** 策略裁决：内置 OPA 兼容引擎或远程 OPA */
  async evaluatePolicy(payload: { level: string; scope: string; role: string; action: string }): Promise<PolicyDecision> {
    return request<PolicyDecision>('/v1/governance/policies/evaluate', { method: 'POST', body: payload })
  },

  /** 轮换本地托管密钥：仅写入受限文件并更新引用 */
  async rotateSecret(name: string, value: string): Promise<SecretView> {
    return request<SecretView>('/v1/governance/secrets/rotate', {
      method: 'POST',
      body: { name, value }
    })
  },

  /* ============ 租户 ============ */
  async listTenants(): Promise<Tenant[]> {
    const rows = await request<BackendTenant[]>('/v1/system/tenants')
    return rows.map(toTenant)
  },

  async toggleTenant(id: string): Promise<Tenant[]> {
    const tenants = await this.listTenants()
    const current = tenants.find(t => t.id === id)
    if (!current) throw new ApiError(404, '租户不存在')
    const next = current.status === '已停用' ? '正常' : '已停用'
    await request(`/v1/system/tenants/${encodeURIComponent(id)}/status`, { method: 'POST', body: { status: next } })
    return this.listTenants()
  },

  async addTenant(payload: Omit<Tenant, 'id' | 'usedSeats' | 'calls'>): Promise<Tenant[]> {
    await request('/v1/system/tenants', {
      method: 'POST',
      body: { name: payload.name, plan: payload.plan, seats: payload.seats, status: payload.status, expireAt: payload.expireAt }
    })
    return this.listTenants()
  },

  async updateTenant(id: string, patch: Partial<Omit<Tenant, 'id'>>): Promise<Tenant[]> {
    const tenants = await this.listTenants()
    const current = tenants.find(t => t.id === id)
    if (!current) throw new ApiError(404, '租户不存在')
    const merged = { ...current, ...patch }
    await request(`/v1/system/tenants/${encodeURIComponent(id)}`, {
      method: 'PUT',
      body: { name: merged.name, plan: merged.plan, seats: merged.seats, status: merged.status, expireAt: merged.expireAt }
    })
    return this.listTenants()
  },

  /* ============ 租户菜单配置 ============ */
  /** 当前租户的菜单覆盖配置 */
  async listMenus(): Promise<MenuConfigItem[]> {
    return request<MenuConfigItem[]>('/v1/system/menus')
  },

  /** 首次配置静态菜单：不存在则补一条默认配置 */
  async ensureMenu(payload: {
    key: string
    parentKey?: string
    title: string
    path: string
    icon?: string
    module: string
    sortOrder: number
  }): Promise<MenuConfigItem> {
    return request<MenuConfigItem>('/v1/system/menus/ensure', { method: 'POST', body: payload })
  },

  async createMenu(payload: {
    key: string
    parentKey?: string
    title: string
    path: string
    icon?: string
    module: string
    sortOrder: number
  }): Promise<MenuConfigItem> {
    return request<MenuConfigItem>('/v1/system/menus', { method: 'POST', body: payload })
  },

  async updateMenu(key: string, payload: { title: string; icon?: string }): Promise<MenuConfigItem> {
    return request<MenuConfigItem>(`/v1/system/menus/${encodeURIComponent(key)}`, {
      method: 'PUT',
      body: payload
    })
  },

  async deleteMenu(key: string): Promise<void> {
    await request(`/v1/system/menus/${encodeURIComponent(key)}`, { method: 'DELETE' })
  },

  async toggleMenuHidden(key: string, hidden: boolean): Promise<MenuConfigItem> {
    return request<MenuConfigItem>(`/v1/system/menus/${encodeURIComponent(key)}/hidden`, {
      method: 'POST',
      body: { hidden }
    })
  },

  async reorderMenus(items: { key: string; sortOrder: number }[]): Promise<MenuConfigItem[]> {
    return request<MenuConfigItem[]>('/v1/system/menus/reorder', {
      method: 'POST',
      body: { items }
    })
  },

  async resetMenus(): Promise<void> {
    await request('/v1/system/menus/reset', { method: 'POST' })
  },

  /* ============ 系统管理：角色与权限 ============ */
  /** 新建自定义角色 */
  async createRole(payload: {
    key: string
    name: string
    description?: string
    usage?: string[]
    manage?: string[]
    modules?: string[]
    permissions?: string[]
  }): Promise<Role[]> {
    await request('/v1/system/roles', { method: 'POST', body: payload })
    return this.roles()
  },

  /** 删除自定义角色：内置角色与有成员的角色由后端拦截 */
  async deleteRole(key: string): Promise<Role[]> {
    await request(`/v1/system/roles/${encodeURIComponent(key)}`, { method: 'DELETE' })
    return this.roles()
  },

  async saveRole(role: Role): Promise<Role[]> {
    await request(`/v1/system/roles/${encodeURIComponent(role.key)}`, {
      method: 'PUT',
      body: {
        name: role.name,
        description: role.description,
        usage: role.usage,
        manage: role.manage,
        modules: role.modules,
        permissions: role.permissions
      }
    })
    return this.roles()
  },

  /** 更新角色权限点，并同步菜单模块；超级管理员权限不可修改 */
  async updateRolePermissions(key: RoleKey, permissions: string[]): Promise<Role[]> {
    if (key === 'admin') throw new ApiError(403, '超级管理员权限不可修改')
    const roles = await this.roles()
    const role = roles.find(r => r.key === key)
    if (!role) throw new ApiError(404, '角色不存在')
    const unique = [...new Set(permissions)]
    // 由勾选的 menu:* 反推模块（与 menuPermissionsForModules 的正向映射保持一致）
    const derived = normalizeModules(unique.filter(p => p.startsWith('menu:')).map(p => p.slice(5)))
    // work、developer 模块没有 menu:* 权限点，反推必丢，需保留后端返回的原 modules 并与勾选反推结果合并
    const modules = normalizeModules([...role.modules, ...derived])
    await request(`/v1/system/roles/${encodeURIComponent(key)}`, {
      method: 'PUT',
      body: {
        name: role.name,
        description: role.description,
        usage: role.usage,
        manage: role.manage,
        modules,
        permissions: unique
      }
    })
    return this.roles()
  },

  /* ============ 运营中心 ============ */
  async listAnnouncements(): Promise<Announcement[]> {
    const rows = await request<BackendAnnouncement[]>('/v1/operations/announcements')
    return rows.map(toAnnouncement)
  },

  async addAnnouncement(title: string, type: Announcement['type'], content: string): Promise<Announcement[]> {
    await request('/v1/operations/announcements', { method: 'POST', body: { title, type, content } })
    return this.listAnnouncements()
  },

  async deleteAnnouncement(id: string): Promise<Announcement[]> {
    await request(`/v1/operations/announcements/${encodeURIComponent(id)}`, { method: 'DELETE' })
    return this.listAnnouncements()
  },

  async sla(): Promise<SlaMetrics> {
    return request<SlaMetrics>('/v1/operations/sla')
  },

  /** 前端异常监控事件（内存环形缓冲，最近 500 条）：系统管理总览页展示线上异常 */
  async monitorEvents(): Promise<MonitorEvent[]> {
    return request<MonitorEvent[]>('/v1/system/monitor/events')
  },

  /* ============ 统计 ============ */
  async metrics(): Promise<PlatformMetrics> {
    const [agents, workflows, mcpServices, sla, users, hitl, govern] = await Promise.all([
      request<{ total: number; online: number }>('/v1/agents/stats'),
      request<BackendWorkflowCard[]>('/v1/workflows'),
      this.listMcp(),
      this.sla(),
      this.listUsers(),
      this.listHitl(),
      request<{ openRisks: number }>('/v1/governance/stats')
    ])
    return {
      totalRuns: sla.totalRuns,
      successRate: sla.successRate,
      avgDurationMs: sla.avgDurationMs,
      p95DurationMs: sla.p95DurationMs,
      activeUsers: users.filter(u => u.status === '启用').length,
      agentsOnline: agents.online,
      agentsTotal: agents.total,
      workflowsOnline: workflows.filter(w => w.status === '已上线').length,
      workflowsTotal: workflows.length,
      mcpOnline: mcpServices.filter(m => m.status === '已上架').length,
      mcpTotal: mcpServices.length,
      pendingHitl: hitl.filter(h => h.status === '待确认').length,
      openRisks: govern.openRisks
    }
  },

  async topAgents(n = 5): Promise<Agent[]> {
    const agents = await this.listAgents()
    return [...agents].sort((a, b) => b.calls - a.calls).slice(0, n)
  },

    /** 全局检索：返回智能体 / 工作流 / 知识库等资产命中 */
  async search(keyword: string, limit = 5) {
    const query = new URLSearchParams({ keyword, limit: String(limit) })
    return request<{
      keyword: string
      total: number
      hits: ApiSearchHit[]
    }>(`/v1/search?${query.toString()}`)
  }
}

export type Api = typeof api

/* ==========================================================================
 * 智能体调度中心接口分组
 * --------------------------------------------------------------------------
 * 后端统一前缀 /api/v1/dispatch，http.ts 已带 /api，因此这里只写 /v1/dispatch。
 * 全部为真实 REST 调用；SSE 地址由 http.ts 的 sseUrl 生成。
 * ========================================================================== */
export const dispatchApi = {
  /** 广场：已上架且可参与调度的智能体 */
  agents() {
    return request<DispatchAgentOption[]>('/v1/dispatch/agents')
  },

  /** 项目列表 / 详情 / 新建 / 更新 */
  listProjects() {
    return request<DispatchProjectView[]>('/v1/dispatch/projects')
  },
  createProject(body: DispatchSaveProjectRequest) {
    return request<DispatchProjectView>('/v1/dispatch/projects', { method: 'POST', body })
  },
  getProject(id: string) {
    return request<DispatchProjectView>(`/v1/dispatch/projects/${encodeURIComponent(id)}`)
  },
  /** 删除调度项目：仅创建人可操作，项目下任务、事件与运行台账一并清理 */
  deleteProject(id: string) {
    return request<void>(`/v1/dispatch/projects/${encodeURIComponent(id)}`, { method: 'DELETE' })
  },

  /** 项目组成员（后端以用户姓名作为 userId，整体替换） */
  listMembers(projectId: string) {
    return request<DispatchMemberView[]>(`/v1/dispatch/projects/${encodeURIComponent(projectId)}/members`)
  },
  saveMembers(projectId: string, body: { userIds: string[]; role: 'member' | 'observer' }) {
    return request<DispatchMemberView[]>(`/v1/dispatch/projects/${encodeURIComponent(projectId)}/members`, {
      method: 'PUT', body
    })
  },

  /** 项目智能体池 */
  listProjectAgents(projectId: string) {
    return request<DispatchProjectAgentView[]>(`/v1/dispatch/projects/${encodeURIComponent(projectId)}/agents`)
  },
  addProjectAgent(projectId: string, body: DispatchAddAgentRequest) {
    return request<DispatchProjectAgentView[]>(`/v1/dispatch/projects/${encodeURIComponent(projectId)}/agents`, {
      method: 'POST', body
    })
  },
  removeProjectAgent(projectId: string, agentId: string) {
    return request<DispatchProjectAgentView[]>(
      `/v1/dispatch/projects/${encodeURIComponent(projectId)}/agents/${encodeURIComponent(agentId)}`,
      { method: 'DELETE' }
    )
  },

  /** 目标阶段验收（evidence 必填） */
  acceptStage(projectId: string, body: { stage: string; evidence: string; opinion?: string }) {
    return request<DispatchProjectView>(
      `/v1/dispatch/projects/${encodeURIComponent(projectId)}/goals/stages/accept`,
      { method: 'POST', body }
    )
  },

  /** 任务：创建、列表、详情、流转、委派、评论、验收、执行 */
  listTasks(projectId: string) {
    return request<DispatchTaskView[]>(`/v1/dispatch/projects/${encodeURIComponent(projectId)}/tasks`)
  },
  /** 任务载荷 AI 解析：自然语言描述交给已接入大模型，产出结构化 JSON 载荷 */
  parseTaskPayload(body: DispatchParsePayloadRequest) {
    return request<DispatchPayloadParseResult>('/v1/dispatch/tasks/parse-payload', { method: 'POST', body })
  },
  createTask(projectId: string, body: DispatchCreateTaskRequest) {
    return request<DispatchTaskView>(`/v1/dispatch/projects/${encodeURIComponent(projectId)}/tasks`, {
      method: 'POST', body
    })
  },
  getTask(taskId: string) {
    return request<DispatchTaskView>(`/v1/dispatch/tasks/${encodeURIComponent(taskId)}`)
  },
  transition(taskId: string, body: { status: string; opinion?: string }) {
    return request<DispatchTaskView>(`/v1/dispatch/tasks/${encodeURIComponent(taskId)}/transition`, {
      method: 'PUT', body
    })
  },
  delegate(taskId: string, body: { assigneeType: 'USER' | 'AGENT'; assigneeId: string; content?: string }) {
    return request<DispatchTaskView>(`/v1/dispatch/tasks/${encodeURIComponent(taskId)}/delegate`, {
      method: 'POST', body
    })
  },
  comment(taskId: string, body: { content: string; visibility: 'GROUP' | 'DIRECT'; mentions: string[] }) {
    return request<DispatchEventView>(`/v1/dispatch/tasks/${encodeURIComponent(taskId)}/comment`, {
      method: 'POST', body
    })
  },
  events(taskId: string) {
    return request<DispatchEventView[]>(`/v1/dispatch/tasks/${encodeURIComponent(taskId)}/events`)
  },
  acceptTask(taskId: string, body: { evidence: string; opinion?: string }) {
    return request<DispatchTaskView>(`/v1/dispatch/tasks/${encodeURIComponent(taskId)}/accept`, {
      method: 'POST', body
    })
  },
  runTask(taskId: string) {
    return request<DispatchRunResult>(`/v1/dispatch/tasks/${encodeURIComponent(taskId)}/run`, { method: 'POST' })
  },

  /* ---------------- T-M14 多智能体自主委派 ---------------- */

  /** 启动多智能体运行：群内自由分工或主控派活 */
  runGroup(taskId: string, body: { mode?: 'GROUP' | 'SUPERVISOR'; rootAgentId?: string } = {}) {
    return request<DispatchRunView>(`/v1/dispatch/tasks/${encodeURIComponent(taskId)}/run-group`, {
      method: 'POST', body
    })
  },
  getRun(runId: string) {
    return request<DispatchRunView>(`/v1/dispatch/runs/${encodeURIComponent(runId)}`)
  },
  listDelegations(runId: string) {
    return request<DispatchDelegationView[]>(`/v1/dispatch/runs/${encodeURIComponent(runId)}/delegations`)
  },
  cancelRun(runId: string) {
    return request<DispatchRunView>(`/v1/dispatch/runs/${encodeURIComponent(runId)}/cancel`, { method: 'POST' })
  },
  resumeRun(runId: string) {
    return request<DispatchRunView>(`/v1/dispatch/runs/${encodeURIComponent(runId)}/resume`, { method: 'POST' })
  },

  /** DAG 节点级智能体绑定 */
  getNodeBindings(projectId: string, workflowId: string) {
    const query = new URLSearchParams({ workflowId })
    return request<DispatchNodeBindingView[]>(
      `/v1/dispatch/projects/${encodeURIComponent(projectId)}/node-bindings?${query.toString()}`
    )
  },
  saveNodeBindings(projectId: string, workflowId: string, bindings: DispatchNodeBindingItem[]) {
    return request<DispatchNodeBindingView[]>(
      `/v1/dispatch/projects/${encodeURIComponent(projectId)}/node-bindings`,
      { method: 'PUT', body: { workflowId, bindings } }
    )
  },

  /* ---------------- T-M7-09 定时调度 ---------------- */

  /** 执行时间预览：保存前先看后续 N 次触发时刻 */
  previewSchedule(body: {
    scheduleType: 'CRON' | 'INTERVAL' | 'ONCE'
    cronExpression?: string | null
    intervalSeconds?: number | null
    runAt?: string | null
    scheduleZone?: string | null
    count?: number
  }) {
    return request<DispatchSchedulePreviewView>('/v1/dispatch/schedules/preview', { method: 'POST', body })
  },
  /** 保存任务的定时配置 */
  saveSchedule(taskId: string, body: {
    scheduleType: 'CRON' | 'INTERVAL' | 'ONCE'
    cronExpression?: string | null
    intervalSeconds?: number | null
    runAt?: string | null
    scheduleEnabled?: boolean
    scheduleZone?: string | null
  }) {
    return request<DispatchTaskView>(`/v1/dispatch/tasks/${encodeURIComponent(taskId)}/schedule`, {
      method: 'PUT', body
    })
  },
  /** 调度开关：start / stop / pause / resume / fire */
  toggleSchedule(taskId: string, action: 'start' | 'stop' | 'pause' | 'resume' | 'fire') {
    return request<DispatchTaskView>(`/v1/dispatch/tasks/${encodeURIComponent(taskId)}/schedule/toggle`, {
      method: 'PUT', body: { action }
    })
  }
}

/* ==========================================================================
 * 通用任务智能体接口分组（M2）
 * --------------------------------------------------------------------------
 * 后端前缀 /api/v1/tasks。任务 = 目标 → 计划（步骤 + 依赖）→ 执行 → 产物。
 * 步骤流走 SSE：/v1/tasks/{id}/events（事件名 snapshot / task / step / done）。
 * ========================================================================== */

/** 任务计划中的单步：字段与后端 TaskPlan.PlanStep 一一对应 */
export interface TaskPlanStep {
  stepId: string
  title: string
  detail?: string | null
  /** model / tool / knowledge / hitl / deliver */
  stepType: string
  toolName?: string | null
  toolArgs?: Record<string, unknown> | null
  modelRef?: string | null
  prompt?: string | null
  knowledgeIds?: string[] | null
  dependsOn?: string[] | null
  phase?: string | null
  risky?: boolean
  retries?: number
}

/** 任务步骤视图：计划静态信息 + 真实运行态合并后的结果 */
export interface TaskStepView {
  stepId: string
  nodeId?: string | null
  seq: number
  title: string
  detail?: string | null
  stepType?: string | null
  toolName?: string | null
  dependsOn: string[]
  phase?: string | null
  risky: boolean
  /** PENDING / RUNNING / SUCCESS / WAITING / FAILED / SKIPPED */
  status: string
  statusText: string
  durationMs: number
  retryCount: number
  output?: string | null
  errorMessage?: string | null
  startedAt?: string | null
  finishedAt?: string | null
  /** 是否发生过降级（T-M2-09）：失败后换执行方式并成功 */
  degraded?: boolean
  /** 降级后的执行方式：model / knowledge / tool */
  degradeType?: string | null
  /** 降级原因（含原步骤失败原因） */
  degradeReason?: string | null
  /** 降级后是否成功 */
  degradeSucceeded?: boolean
  /** 本步产物清单（T-M2-10） */
  artifacts?: TaskArtifactView[]
}

/** 任务产物视图（T-M2-10） */
export interface TaskArtifactView {
  stepId?: string | null
  stepTitle?: string | null
  fileName: string
  path: string
  size: number
  downloadUrl?: string | null
}

/** 分支血缘视图（T-M2-12）：父任务详情里展示派生出的子任务 */
export interface TaskBranchView {
  taskId: string
  title?: string | null
  goal: string
  status: string
  statusText: string
  /** 分叉点：子任务从父任务的第几步开始执行 */
  branchFromSeq: number
  startedAt?: string | null
}

/** 任务视图（列表与详情共用） */
export interface TaskView {
  id: string
  goal: string
  summary?: string | null
  /** RUNNING / WAITING_HITL / SUCCESS / FAILED / CANCELLED */
  status: string
  statusText: string
  /** DRAFT / CONFIRMED / EXECUTING */
  planStatus: string
  triggerType?: string | null
  initiator?: string | null
  progress: number
  totalSteps: number
  finishedSteps: number
  taskMode: boolean
  workspaceId?: string | null
  /** 新建任务时选定的产物输出格式（md/txt/json/html/docx/xlsx/pptx/pdf，空为默认 Markdown） */
  outputFormat?: string | null
  /** 绑定的智能体 ID（空表示平台通用规划） */
  agentId?: string | null
  /** 绑定智能体的名称（后端回填，供展示） */
  agentName?: string | null
  parentExecutionId?: string | null
  branchFromSeq: number
  usedTokens: number
  tokenBudget: number
  maxSteps: number
  timeoutSeconds: number
  stopReason?: string | null
  errorMessage?: string | null
  startedAt?: string | null
  finishedAt?: string | null
  currentNodeLabel?: string | null
  hitlStepId?: string | null
  cancelRequested: boolean
  steps: TaskStepView[]
}

/** 新建任务请求 */
export interface CreateTaskRequest {
  goal: string
  workspaceId?: string | null
  modelRef?: string | null
  maxSteps?: number | null
  tokenBudget?: number | null
  timeoutSeconds?: number | null
  /** 产物输出格式（md/txt/json/html/docx/xlsx/pptx/pdf，为空由工具默认 Markdown） */
  outputFormat?: string | null
  /** 绑定的智能体 ID（仅已上线/灰度中可绑定，空表示平台通用规划） */
  agentId?: string | null
}

/** 智能体自动推荐结果：无匹配时接口返回 null */
export interface AgentRecommendView {
  agentId: string
  agentName: string
  reason?: string | null
}

export const taskApi = {
  /** 任务列表（mine 只看自己发起的） */
  list(mine = true, limit = 50) {
    return request<TaskView[]>(`/v1/tasks?mine=${mine}&limit=${limit}`)
  },

  /** 任务详情：主记录 + 计划 + 步骤执行态 */
  detail(taskId: string) {
    return request<TaskView>(`/v1/tasks/${encodeURIComponent(taskId)}`)
  },

  /**
   * 控制闸预算快照（T-M2-07）：步数与 Token 两个维度的已用 / 上限，
   * 以及是否已触顶与触顶原因，用于执行中提前预警而非等任务失败。
   */
  budget(taskId: string) {
    return request<{
      maxSteps: number
      usedSteps: number
      tokenBudget: number
      usedTokens: number
      timeoutSeconds: number
      elapsedSeconds: number
      exhausted: boolean
      exhaustedReason: string | null
    }>(`/v1/tasks/${encodeURIComponent(taskId)}/budget`)
  },

  /** 新建任务：创建后立即自动规划，返回带计划的视图；规划要等模型完整输出 JSON，放宽到 5 分钟 */
  create(body: CreateTaskRequest) {
    return request<TaskView>('/v1/tasks', { method: 'POST', body }, 320000)
  },

  /** 智能体自动推荐：根据任务目标从已上线/灰度中智能体里挑最匹配的一个（无匹配返回 null） */
  recommendAgent(goal: string) {
    return request<AgentRecommendView | null>(`/v1/tasks/recommend-agent?goal=${encodeURIComponent(goal)}`, {}, 60000)
  },

  /** 计划干预：确认当前计划（等价于 plan/edit 的 CONFIRM 动作） */
  confirmPlan(taskId: string, comment?: string) {
    return request<TaskView>(`/v1/tasks/${encodeURIComponent(taskId)}/plan/edit`, {
      method: 'POST',
      body: { action: 'CONFIRM', comment }
    })
  },

  /** 启动执行；fromSeq 可指定从第几步开始（断点续跑） */
  start(taskId: string, fromSeq?: number | null) {
    return request<TaskView>(`/v1/tasks/${encodeURIComponent(taskId)}/start`, {
      method: 'POST',
      body: { fromSeq: fromSeq ?? null }
    })
  },

  /** 取消任务 */
  cancel(taskId: string) {
    return request<TaskView>(`/v1/tasks/${encodeURIComponent(taskId)}/cancel`, { method: 'POST' })
  },

  /** 删除单个任务：执行中的任务会报错提示先取消；仅发起人可删 */
  remove(taskId: string) {
    return request<string>(`/v1/tasks/${encodeURIComponent(taskId)}`, { method: 'DELETE' })
  },

  /** 批量删除任务：执行中的任务自动跳过，返回实际删除与被跳过的任务 ID */
  batchRemove(ids: string[]) {
    return request<{ deletedCount: number; deletedIds: string[]; skippedIds: string[] }>(
      '/v1/tasks/batch-delete',
      { method: 'POST', body: { ids } }
    )
  },

  /** 步骤流 SSE 地址（EventSource 直接使用；Token 由 sseUrl 拼进查询参数） */
  eventsUrl(taskId: string) {
    return sseUrl(`/v1/tasks/${encodeURIComponent(taskId)}/events`)
  },

  /**
   * 人工确认决策（T-M2-08）。
   *
   * @param approved true 通过并续跑；false 驳回并终止任务
   * @param opinion  确认意见（可选，驳回时建议说明原因）
   */
  decideHitl(taskId: string, approved: boolean, opinion?: string) {
    return request<TaskView>(`/v1/tasks/${encodeURIComponent(taskId)}/hitl`, {
      method: 'POST',
      body: { approved, opinion: opinion || '' }
    })
  },

  /** 任务产物清单（T-M2-10）：按步骤汇总可下载产物 */
  artifacts(taskId: string) {
    return request<TaskArtifactView[]>(`/v1/tasks/${encodeURIComponent(taskId)}/artifacts`)
  },

  /** 产物下载地址（T-M2-10）：浏览器直链下载，Token 走查询参数，避免 401 */
  artifactDownloadUrl(taskId: string, path: string) {
    return signedUrl(`/v1/tasks/${encodeURIComponent(taskId)}/artifacts/download?path=${encodeURIComponent(path)}`)
  },

  /** 产物预览地址（T-M2-10）：内联返回内容，用于 iframe / 新窗口预览 */
  artifactContentUrl(taskId: string, path: string) {
    return signedUrl(`/v1/tasks/${encodeURIComponent(taskId)}/artifacts/content?path=${encodeURIComponent(path)}`)
  },

  /**
   * 一键交付（T-M2-10）。
   *
   * <p>内容为空时服务端自动取最后一步成功输出，前端「交付」按钮无需回传长文本。</p>
   */
  deliver(taskId: string, body: { fileName?: string | null; content?: string | null; contentFormat?: string | null }) {
    return request<TaskArtifactView>(`/v1/tasks/${encodeURIComponent(taskId)}/deliver`, { method: 'POST', body })
  },

  /**
   * 阶段重跑（T-M2-11）。
   *
   * <p>把目标阶段及其下游步骤回滚为待执行，任务回到「已确认」状态，
   * 用户再点「开始执行」才真正烧 Token —— 避免误点立即重跑。</p>
   *
   * @param body.phase  按阶段名定位（如「资料收集」）
   * @param body.stepId 按步骤 ID 精确定位（与 phase 二选一）
   * @param body.reason 重跑原因（写入审计）
   */
  rerunStage(taskId: string, body: { phase?: string | null; stepId?: string | null; reason?: string | null }) {
    return request<TaskView>(`/v1/tasks/${encodeURIComponent(taskId)}/rerun`, { method: 'POST', body })
  },

  /**
   * 派生分支（T-M2-12）：从指定步骤处分叉出一个新任务，继承此前的计划与成果。
   */
  branch(taskId: string, body: { fromSeq?: number | null; title?: string | null }) {
    return request<TaskView>(`/v1/tasks/${encodeURIComponent(taskId)}/branch`, { method: 'POST', body })
  },

  /** 分支血缘（T-M2-12）：本任务派生出的子任务列表 */
  branches(taskId: string) {
    return request<TaskBranchView[]>(`/v1/tasks/${encodeURIComponent(taskId)}/branches`)
  }
}

/**
 * 渠道嵌入公开接口（T-M11-02 / T-M11-03）。
 *
 * <p>供被嵌入的外部站点 / JS SDK 调用，**不带平台登录态**，
 * 鉴权由渠道状态 + AppKey + 域名白名单负责。门户内仅用于生成示例代码与调试。</p>
 */
export const channelApi = {
  /** 公开配置：SDK 初始化外观与智能体 */
  publicConfig(channelId: string) {
    return request<{
      channelId: string
      name: string
      mode: string
      agentId: string
      themeColor: string
      title: string
      greeting: string
      appKeyRequired: boolean
      allowedDomains: string[]
    }>(`/v1/public/channel/${encodeURIComponent(channelId)}/config`, { skipAuth: true })
  },

  /** 发起一次嵌入对话（示例调试用） */
  publicAsk(channelId: string, body: { appKey: string; question?: string }) {
    return request<{
      channelId: string
      agentId: string
      answer: string
      tokens: number
      latencyMs: number
    }>(`/v1/public/channel/${encodeURIComponent(channelId)}/ask`, {
      method: 'POST',
      body,
      skipAuth: true
    })
  },

  /** 拼接公开对话地址，用于生成 curl / SDK 示例 */
  publicAskUrl(channelId: string) {
    return apiUrl(`/v1/public/channel/${encodeURIComponent(channelId)}/ask`)
  }
}

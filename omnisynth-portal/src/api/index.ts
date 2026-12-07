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
  Agent, Announcement, ApprovalTask, AtomComponent, AuditLog, ChatSession, ComponentItem,
  DeveloperApp, HitlTask, KnowledgeBase, McpService, ModelItem, PermissionItem, Role, RoleKey,
  Tenant, User, WorkTask, Workflow, FlowNode, FlowEdge, FlowNodeKind, LifecycleStatus, Priority
} from '@/types'
import { ApiError, request, setToken } from './http'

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
  favorite?: boolean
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

/** 治理总览指标 */
export interface GovernanceStats {
  audits: number
  sensitiveWords: number
  openRisks: number
  policies: number
  secretRefs: number
  configuredSecrets: number
}

/* ================================================================
 * 映射工具
 * ================================================================ */

/** 后端历史模块标识 → 前端路由模块标识（兼容已落库的角色数据） */
const MODULE_ALIAS: Record<string, string> = {
  workbench: 'create',
  knowledge: 'create',
  mcp: 'create',
  models: 'create',
  governance: 'govern',
  operations: 'operate'
}

function normalizeModules(modules: string[]): string[] {
  return [...new Set((modules || []).map(m => MODULE_ALIAS[m] || m))]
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
    manageScopes: row.manageScopes || []
  }
}

/** 智能体写请求：后端要求 name 必填，其余字段可为空 */
function toAgentRequest(payload: Partial<Agent> & {
  prompt?: string
  modelId?: string
  tools?: string[]
  knowledgeIds?: string[]
}) {
  return {
    name: payload.name,
    domain: payload.domain,
    group: payload.group,
    form: payload.form,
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
    knowledgeIds: payload.knowledgeIds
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

function toSession(row: {
  id: string
  agentId: string
  agentName: string
  title: string
  updatedAt: string
  status: string
  messages: { role: string; content: string; time: string }[]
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
      .map(m => ({ role: m.role as 'user' | 'assistant', content: m.content, time: m.time }))
  }
}

/* ================================================================
 * 对外数据服务
 * ================================================================ */

export const api = {
  /* ============ 认证与用户 ============ */
  async login(account: string, password: string): Promise<User> {
    const result = await request<{
      token: string
      expiresAt: string
      user: { id: string; name: string; account: string; role: string; department: string; status: string; tenantId?: string }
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
      tenantId: result.user.tenantId
    }
  },

  async logout(): Promise<void> {
    try {
      await request('/v1/auth/logout', { method: 'POST' })
    } finally {
      setToken('')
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
    prompt?: string; modelId?: string; tools?: string[]; knowledgeIds?: string[]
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
    prompt?: string; modelId?: string; tools?: string[]; knowledgeIds?: string[]
  }): Promise<Agent> {
    const current = await request<BackendAgent>(`/v1/agents/${encodeURIComponent(id)}`)
    const merged = { ...current, ...patch } as unknown as Partial<Agent> & {
      prompt?: string; modelId?: string; tools?: string[]; knowledgeIds?: string[]
    }
    const row = await request<BackendAgent>(`/v1/agents/${encodeURIComponent(id)}`, {
      method: 'PUT',
      body: toAgentRequest(merged)
    })
    return toAgent(row)
  },

  /** 生命周期流转：submit / publish / offline（审批通过由审批中心驱动，不再直接灰度） */
  async changeAgentStatus(id: string, action: 'submit' | 'publish' | 'offline'): Promise<Agent> {
    const row = await request<BackendAgent>(`/v1/agents/${encodeURIComponent(id)}/${action}`, { method: 'POST' })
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
  async listWorkflows(): Promise<Workflow[]> {
    const rows = await request<BackendWorkflowCard[]>('/v1/workflows')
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
  /** 组件中心后端尚未提供，返回空集合由页面展示空态 */
  async listComponents(): Promise<ComponentItem[]> { return [] },

  /** 原子组件库后端尚未提供，返回空集合由页面展示空态 */
  async listAtoms(): Promise<AtomComponent[]> { return [] },

  async listKnowledge(): Promise<KnowledgeBase[]> {
    return request<KnowledgeBase[]>('/v1/knowledge-bases')
  },

  async addKnowledge(name: string, visibility: KnowledgeBase['visibility']): Promise<KnowledgeBase[]> {
    await request('/v1/knowledge-bases', { method: 'POST', body: { name, visibility } })
    return this.listKnowledge()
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
  }): Promise<ChatSession> {
    const row = await request<Parameters<typeof toSession>[0]>('/v1/chat/sessions', { method: 'POST', body: payload })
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

  /* ============ 系统管理：角色与权限 ============ */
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
    const modules = normalizeModules(unique.filter(p => p.startsWith('menu:')).map(p => p.slice(5)))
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

  async sla(): Promise<SlaMetrics> {
    return request<SlaMetrics>('/v1/operations/sla')
  },

  /** 开发者应用后端尚未提供，返回空集合 */
  async listDevApps(): Promise<DeveloperApp[]> { return [] },

  async reviewDevApp(_id: string, _pass: boolean): Promise<DeveloperApp[]> {
    throw new ApiError(501, '开发者应用审核后端尚未提供')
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
      hits: { type: string; id: string; title: string; subtitle: string; status: string; updatedAt: string }[]
    }>(`/v1/search?${query.toString()}`)
  }
}

export type Api = typeof api

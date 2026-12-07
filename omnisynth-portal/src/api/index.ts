/**
 * 一期 Mock 数据访问层
 * ------------------------------------------------------------------
 * 设计目的：
 * 1. 让前端在无后端联调的情况下完整跑通一期业务闭环；
 * 2. 以「服务函数」而非「组件内写死数据」的方式提供，切换真实后端时
 *    只需将本文件同名函数替换为 HTTP 调用，页面无需改动；
 * 3. 所有可变状态写入 localStorage，刷新后保持操作结果，便于演示与验收。
 */
import type {
  Agent, Announcement, ApprovalTask, AtomComponent, AuditLog, ChatSession, ComponentItem,
  DeveloperApp, HitlTask, KnowledgeBase, McpService, ModelItem, PermissionItem, Role, RoleKey,
  Tenant, User, WorkTask, Workflow
} from '@/types'
import {
  INITIAL_PASSWORD, PLATFORM_METRICS, SEED_AGENTS, SEED_ANNOUNCEMENTS, SEED_APPROVALS,
  SEED_ATOMS, SEED_AUDITS, SEED_COMPONENTS, SEED_DEVELOPER_APPS, SEED_HITL, SEED_KNOWLEDGE,
  SEED_MCP, SEED_MODELS, SEED_PERMISSIONS, SEED_ROLES, SEED_SESSIONS, SEED_TASKS,
  SEED_TENANTS, SEED_USERS, SEED_WORKFLOWS
} from '@/mock/seed'

interface MockDB {
  agents: Agent[]
  workflows: Workflow[]
  components: ComponentItem[]
  atoms: AtomComponent[]
  knowledge: KnowledgeBase[]
  models: ModelItem[]
  mcp: McpService[]
  roles: Role[]
  users: User[]
  sessions: ChatSession[]
  tasks: WorkTask[]
  hitl: HitlTask[]
  approvals: ApprovalTask[]
  audits: AuditLog[]
  tenants: Tenant[]
  announcements: Announcement[]
  devApps: DeveloperApp[]
  favorites: string[]
}

const STORAGE_KEY = 'omnisynth:db:v1'

/** 深拷贝种子数据，避免运行时污染常量 */
const clone = <T>(v: T): T => JSON.parse(JSON.stringify(v)) as T

function buildSeed(): MockDB {
  return {
    agents: clone(SEED_AGENTS),
    workflows: clone(SEED_WORKFLOWS),
    components: clone(SEED_COMPONENTS),
    atoms: clone(SEED_ATOMS),
    knowledge: clone(SEED_KNOWLEDGE),
    models: clone(SEED_MODELS),
    mcp: clone(SEED_MCP),
    roles: clone(SEED_ROLES),
    users: clone(SEED_USERS),
    sessions: clone(SEED_SESSIONS),
    tasks: clone(SEED_TASKS),
    hitl: clone(SEED_HITL),
    approvals: clone(SEED_APPROVALS),
    audits: clone(SEED_AUDITS),
    tenants: clone(SEED_TENANTS),
    announcements: clone(SEED_ANNOUNCEMENTS),
    devApps: clone(SEED_DEVELOPER_APPS),
    favorites: ['agent-2', 'agent-1']
  }
}

let db: MockDB = load()

function load(): MockDB {
  try {
    const raw = localStorage.getItem(STORAGE_KEY)
    if (raw) {
      const parsed = JSON.parse(raw) as MockDB
      // 兼容旧版本本地数据：补齐角色权限点，并校正超级管理员内置信息
      parsed.roles = (parsed.roles?.length ? parsed.roles : clone(SEED_ROLES)).map(r => {
        const preset = SEED_ROLES.find(s => s.key === r.key)
        const merged = {
          ...r,
          permissions: r.permissions?.length ? r.permissions : preset?.permissions || []
        }
        if (r.key === 'admin' && preset) {
          merged.name = preset.name
          merged.description = preset.description
          merged.modules = preset.modules
          merged.permissions = preset.permissions
        }
        return merged
      })
      return parsed
    }
  } catch {
    // 本地存储异常时回退到种子数据，保证门户可启动
  }
  const seed = buildSeed()
  persist(seed)
  return seed
}

function persist(target: MockDB = db) {
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(target))
  } catch {
    // 隐私模式或容量超限时静默失败，不影响页面使用
  }
}

/** 模拟网络延迟，统一 120~260ms，便于观察加载态 */
function delay<T>(data: T, ms = 160): Promise<T> {
  return new Promise(resolve => setTimeout(() => resolve(clone(data)), ms))
}

const top = <T, K extends keyof T>(arr: T[], key: K, n: number): T[] =>
  [...arr].sort((a, b) => Number(b[key]) - Number(a[key])).slice(0, n)

/** 读取当前登录人，用于系统管理操作留痕（真实环境由 Token 解析） */
function currentActor(): string {
  try {
    const raw = localStorage.getItem('omnisynth:current-user')
    if (raw) return (JSON.parse(raw) as { name?: string }).name || '系统'
  } catch {
    // 忽略解析异常
  }
  return '系统'
}

/** 统一写入审计日志：系统管理的新增/修改/停用等动作必须留痕 */
function audit(action: string, resource: string, resourceType: AuditLog['resourceType'], detail = '') {
  db.audits.unshift({
    id: `log-${Date.now()}`,
    time: '2026-12-04 09:30',
    actor: currentActor(),
    action,
    resource,
    resourceType,
    result: '成功',
    ip: '10.20.3.11',
    detail
  })
  persist()
}

export const api = {
  /* ============ 认证与用户 ============ */
  /**
   * 账号密码登录
   * 生产环境由 Keycloak / 企业统一身份完成凭证校验并下发 OIDC Token；
   * 此处保留本地校验仅用于前端联调，登录页不再暴露任何测试账号。
   */
  async login(account: string, password: string): Promise<User> {
    const acc = account.trim()
    const user = db.users.find(u => u.account.toLowerCase() === acc.toLowerCase())
    if (!user || password !== INITIAL_PASSWORD) throw new Error('账号或密码错误')
    if (user.status !== '启用') throw new Error('账号已停用，请联系超级管理员')
    user.lastLogin = '刚刚'
    persist()
    return delay(user, 300)
  },

  roles(): Role[] {
    return clone(db.roles)
  },

  listPermissions(): PermissionItem[] {
    return clone(SEED_PERMISSIONS)
  },

  async listUsers(): Promise<User[]> {
    return delay(db.users)
  },

  async toggleUser(id: string): Promise<User[]> {
    const u = db.users.find(x => x.id === id)
    if (u) {
      u.status = u.status === '启用' ? '禁用' : '启用'
      audit(u.status === '启用' ? '启用用户' : '停用用户', u.name, '用户', `账号 ${u.account}`)
    }
    persist()
    return delay(db.users)
  },

  /** 新建用户：账号唯一校验，初始密码由统一身份系统下发 */
  async addUser(payload: Omit<User, 'id' | 'lastLogin'>): Promise<User[]> {
    const account = payload.account.trim()
    if (db.users.some(u => u.account.toLowerCase() === account.toLowerCase())) {
      throw new Error('账号已存在，请更换')
    }
    db.users.push({ ...payload, account, id: `u-${Date.now()}`, lastLogin: '从未登录' })
    audit('新建用户', payload.name, '用户', `账号 ${account} · 角色 ${payload.role}`)
    return delay(db.users, 240)
  },

  /** 编辑用户资料：账号不可变更，防止破坏登录标识 */
  async updateUser(id: string, patch: Partial<Omit<User, 'id' | 'account'>>): Promise<User[]> {
    const u = db.users.find(x => x.id === id)
    if (!u) throw new Error('用户不存在')
    Object.assign(u, patch)
    audit('更新用户', u.name, '用户', `角色 ${u.role} · 状态 ${u.status}`)
    return delay(db.users, 240)
  },

  /** 重置密码：生产环境由身份系统发送一次性链接，这里只记录动作，不回传明文 */
  async resetUserPassword(id: string): Promise<void> {
    const u = db.users.find(x => x.id === id)
    if (!u) throw new Error('用户不存在')
    audit('重置密码', u.name, '用户', '临时凭证已通过企业邮箱发送')
    return delay(undefined, 220)
  },

  /* ============ 智能体广场 ============ */
  async listAgents(): Promise<Agent[]> {
    return delay(db.agents)
  },

  async getAgent(id: string): Promise<Agent | undefined> {
    return delay(db.agents.find(a => a.id === id))
  },

  async favorites(): Promise<string[]> {
    return delay(db.favorites, 80)
  },

  /** 订阅/取消订阅，写入本地库并返回最新状态 */
  async toggleFavorite(id: string): Promise<string[]> {
    const idx = db.favorites.indexOf(id)
    if (idx >= 0) db.favorites.splice(idx, 1)
    else db.favorites.push(id)
    persist()
    return delay(db.favorites, 80)
  },

  async createAgent(payload: Partial<Agent>): Promise<Agent> {
    const id = `agent-${Date.now()}`
    const item: Agent = {
      id,
      name: payload.name || '未命名智能体',
      domain: payload.domain || '会议全流程智能保障',
      group: payload.group || '会议管理',
      form: payload.form || '内容生成型',
      owner: payload.owner || '当前用户',
      priority: payload.priority || 'P1',
      status: '草稿',
      version: 'v0.1',
      description: payload.description || '待补充智能体简介',
      hitl: !!payload.hitl,
      calls: 0,
      successRate: 0,
      satisfaction: 0,
      updatedAt: '2026-12-04',
      inputs: payload.inputs || [],
      capabilities: payload.capabilities || [],
      visibleTo: ['全员'],
      usageScopes: ['角色/部门/个人'],
      manageScopes: ['平台管理员/Owner']
    }
    db.agents.unshift(item)
    persist()
    return delay(item, 260)
  },

  /* ============ 工作流 ============ */
  async listWorkflows(): Promise<Workflow[]> {
    return delay(db.workflows)
  },

  async getWorkflow(id: string): Promise<Workflow | undefined> {
    return delay(db.workflows.find(w => w.id === id))
  },

  async saveWorkflow(payload: Workflow): Promise<Workflow> {
    const idx = db.workflows.findIndex(w => w.id === payload.id)
    payload.updatedAt = '2026-12-04 09:30'
    if (idx >= 0) db.workflows[idx] = clone(payload)
    else db.workflows.unshift(clone(payload))
    persist()
    return delay(payload, 260)
  },

  /** 保存新版本：版本号自增并写入版本链，供版本对比/回滚使用 */
  async saveWorkflowVersion(id: string, note: string, operator = '当前用户'): Promise<Workflow | undefined> {
    const wf = db.workflows.find(w => w.id === id)
    if (!wf) return undefined
    const [major, minor] = wf.version.replace('v', '').split('.').map(Number)
    wf.version = `v${major}.${(minor || 0) + 1}`
    wf.versions.unshift({ version: wf.version, savedAt: '2026-12-04 09:30', operator, note })
    persist()
    return delay(wf, 220)
  },

  async createWorkflow(name: string): Promise<Workflow> {
    const id = `wf-${Date.now()}`
    const wf: Workflow = {
      id, name, description: '新建流程，待完善节点配置', domain: '会议全流程智能保障',
      owner: '当前用户', priority: 'P1', status: '草稿', version: 'v0.1',
      nodes: [
        { id: 'start', type: 'trigger', label: '手动触发', x: 80, y: 200, config: { triggerType: '手动' } },
        { id: 'end', type: 'output', label: '返回结果', x: 360, y: 200, config: {} }
      ],
      edges: [{ id: 'e-start-end', source: 'start', target: 'end' }],
      versions: [{ version: 'v0.1', savedAt: '2026-12-04 09:30', operator: '当前用户', note: '初始版本' }],
      runs: 0, successRate: 0, avgCostMs: 0, trigger: '手动', updatedAt: '2026-12-04 09:30', hitl: false
    }
    db.workflows.unshift(wf)
    persist()
    return delay(wf, 240)
  },

  /* ============ 创建中心资源 ============ */
  async listComponents(): Promise<ComponentItem[]> { return delay(db.components) },
  async listAtoms(): Promise<AtomComponent[]> { return delay(db.atoms) },
  async listKnowledge(): Promise<KnowledgeBase[]> { return delay(db.knowledge) },
  async listModels(): Promise<ModelItem[]> { return delay(db.models) },
  async listMcp(): Promise<McpService[]> { return delay(db.mcp) },

  async toggleModel(id: string): Promise<ModelItem[]> {
    const m = db.models.find(x => x.id === id)
    if (m) m.status = m.status === '启用' ? '禁用' : '启用'
    persist()
    return delay(db.models)
  },

  async addKnowledge(name: string, visibility: KnowledgeBase['visibility']): Promise<KnowledgeBase[]> {
    db.knowledge.unshift({
      id: `kb-${Date.now()}`, name, owner: '当前用户', department: '本部门',
      docs: 0, chunks: 0, vectorized: false, retrieval: '混合检索',
      visibility, updatedAt: '2026-12-04', boundAgents: 0
    })
    persist()
    return delay(db.knowledge, 240)
  },

  /* ============ 我的工作 ============ */
  async listSessions(): Promise<ChatSession[]> {
    return delay([...db.sessions].sort((a, b) => (a.updatedAt < b.updatedAt ? 1 : -1)))
  },

  async sendMessage(sessionId: string, content: string): Promise<ChatSession | undefined> {
    const s = db.sessions.find(x => x.id === sessionId)
    if (!s) return undefined
    s.messages.push({ role: 'user', content, time: '09:30' })
    // 演示用应答：真实环境由运行引擎调用 Dify / 工作流返回
    s.messages.push({
      role: 'assistant',
      content: `已收到你的问题：「${content}」。\n\n一期演示环境返回模拟结果：该请求将经由运行引擎路由至对应智能体，检索企业知识库并生成带引用的回答。真实结果以接入 Dify 后的返回为准。`,
      time: '09:30'
    })
    s.updatedAt = '2026-12-04 09:30'
    persist()
    return delay(s, 600)
  },

  async listTasks(): Promise<WorkTask[]> { return delay(db.tasks) },
  async listHitl(): Promise<HitlTask[]> { return delay(db.hitl) },
  async listApprovals(): Promise<ApprovalTask[]> { return delay(db.approvals) },

  /** HITL 确认/驳回：状态流转并补写审计日志，同时同步关联的工作流任务状态 */
  async decideHitl(id: string, approved: boolean, opinion: string): Promise<HitlTask[]> {
    const t = db.hitl.find(x => x.id === id)
    if (t) {
      t.status = approved ? '已确认' : '已驳回'
      // 同一工作流下处于「待确认」的任务需随人工确认结果流转：
      // 通过则继续执行，驳回则终止并标记失败，避免任务列表状态与确认结果不一致
      db.tasks.forEach(task => {
        if (task.workflowName === t.workflowName && task.status === '待确认') {
          task.status = approved ? '运行中' : '失败'
          task.currentNode = approved ? '人工确认通过' : '人工驳回终止'
        }
      })
      db.audits.unshift({
        id: `log-${Date.now()}`, time: '2026-12-04 09:31', actor: '刘董',
        action: approved ? 'HITL 确认通过' : 'HITL 驳回', resource: t.title,
        resourceType: '工作流', result: '成功', ip: '10.20.3.11',
        detail: opinion || (approved ? '人工确认通过' : '人工驳回')
      })
    }
    persist()
    return delay(db.hitl, 260)
  },

  async decideApproval(id: string, approved: boolean): Promise<ApprovalTask[]> {
    const a = db.approvals.find(x => x.id === id)
    if (a) a.status = approved ? '已通过' : '已驳回'
    persist()
    return delay(db.approvals, 220)
  },

  /* ============ 治理中心 ============ */
  async listAudits(): Promise<AuditLog[]> { return delay(db.audits) },
  async listTenants(): Promise<Tenant[]> { return delay(db.tenants) },

  async toggleTenant(id: string): Promise<Tenant[]> {
    const t = db.tenants.find(x => x.id === id)
    if (t) {
      t.status = t.status === '已停用' ? '正常' : '已停用'
      audit(t.status === '已停用' ? '停用租户' : '启用租户', t.name, '租户', `套餐 ${t.plan}`)
    }
    persist()
    return delay(db.tenants)
  },

  /** 新建租户：席位、套餐与到期时间由超级管理员配置 */
  async addTenant(payload: Omit<Tenant, 'id' | 'usedSeats' | 'calls'>): Promise<Tenant[]> {
    if (db.tenants.some(t => t.name === payload.name.trim())) throw new Error('租户名称已存在')
    db.tenants.push({
      ...payload,
      name: payload.name.trim(),
      id: `t-${Date.now()}`,
      usedSeats: 0,
      calls: 0
    })
    audit('新建租户', payload.name, '租户', `套餐 ${payload.plan} · 席位 ${payload.seats}`)
    return delay(db.tenants, 240)
  },

  async updateTenant(id: string, patch: Partial<Omit<Tenant, 'id'>>): Promise<Tenant[]> {
    const t = db.tenants.find(x => x.id === id)
    if (!t) throw new Error('租户不存在')
    Object.assign(t, patch)
    audit('更新租户', t.name, '租户', `套餐 ${t.plan} · 席位 ${t.seats}`)
    return delay(db.tenants, 240)
  },

  /* ============ 系统管理：角色与权限 ============ */
  async saveRole(role: Role): Promise<Role[]> {
    const idx = db.roles.findIndex(r => r.key === role.key)
    if (idx >= 0) db.roles[idx] = clone(role)
    else db.roles.push(clone(role))
    audit('更新角色', role.name, '角色', `可见模块 ${role.modules.length} 个`)
    return delay(db.roles, 240)
  },

  /** 更新角色权限点，并同步菜单模块；超级管理员权限不可修改 */
  async updateRolePermissions(key: RoleKey, permissions: string[]): Promise<Role[]> {
    const role = db.roles.find(r => r.key === key)
    if (!role) throw new Error('角色不存在')
    if (key === 'admin') throw new Error('超级管理员权限不可修改')
    role.permissions = [...new Set(permissions)]
    role.modules = role.permissions.filter(p => p.startsWith('menu:')).map(p => p.slice(5))
    audit('更新角色权限', role.name, '角色', `${role.permissions.length} 个权限点`)
    return delay(db.roles, 240)
  },

  /* ============ 运营中心 / 公告 / 开发者 ============ */
  async listAnnouncements(): Promise<Announcement[]> { return delay(db.announcements) },

  async addAnnouncement(title: string, type: Announcement['type'], content: string): Promise<Announcement[]> {
    db.announcements.unshift({
      id: `an-${Date.now()}`, title, type, content,
      publishedAt: '2026-12-04 09:30', publisher: '刘董'
    })
    persist()
    return delay(db.announcements, 240)
  },

  async listDevApps(): Promise<DeveloperApp[]> { return delay(db.devApps) },

  async reviewDevApp(id: string, pass: boolean): Promise<DeveloperApp[]> {
    const a = db.devApps.find(x => x.id === id)
    if (a) {
      a.status = pass ? '灰度上架' : '已下架'
      a.certStatus = pass ? '已认证' : a.certStatus
    }
    persist()
    return delay(db.devApps, 220)
  },

  /* ============ 统计 ============ */
  metrics() {
    return clone(PLATFORM_METRICS)
  },

  topAgents(n = 5): Agent[] {
    return clone(top(db.agents, 'calls', n))
  },

  /** 重置演示数据（设置菜单中使用） */
  reset() {
    db = buildSeed()
    persist()
  }
}

export type Api = typeof api

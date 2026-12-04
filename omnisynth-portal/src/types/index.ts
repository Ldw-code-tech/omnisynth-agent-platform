/**
 * 万象智合 · 一期核心领域模型
 * 说明：前端仅依赖以下接口契约，后续接入 Spring Boot 服务时保持字段一致即可。
 */

/** 六大形态标签（PRD 4.2.1） */
export type AgentForm = '监测预警型' | '流程执行型' | '内容生成型' | '检索问答型' | '审核校验型' | '交互服务型'

/** 智能体/工作流统一生命周期状态（流程即智能体） */
export type LifecycleStatus = '草稿' | '待审核' | '灰度中' | '已上线' | '已下线'

export type Priority = 'P0' | 'P1' | 'P2'

export interface Agent {
  id: string
  name: string
  domain: string
  group: string
  form: AgentForm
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
}

/** 工作流节点类别（PRD 4.2.3.1 七类节点） */
export type FlowNodeKind = 'trigger' | 'agent' | 'model' | 'tool' | 'control' | 'hitl' | 'output'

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
  runs: number
  successRate: number
  avgCostMs: number
  trigger: string
  updatedAt: string
  /** 是否包含人工确认节点 */
  hitl: boolean
}

/** 组件中心 */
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
}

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
  compliance: '境内' | '需评估' | '禁止机密数据'
  callsToday: number
  avgLatency: number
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
}

/** 系统管理：权限点目录 */
export interface PermissionItem {
  key: string
  name: string
  type: '菜单' | '使用' | '管理'
  module: string
  description: string
}

/** 我的工作：会话 */
export interface ChatSession {
  id: string
  agentId: string
  agentName: string
  title: string
  updatedAt: string
  messages: { role: 'user' | 'assistant'; content: string; time: string }[]
  status: '进行中' | '已结束'
}

/** 我的工作：任务（工作流执行） */
export interface WorkTask {
  id: string
  workflowId: string
  workflowName: string
  status: '运行中' | '待确认' | '成功' | '失败'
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
  title: string
  category: string
  applicant: string
  createdAt: string
  status: '待审批' | '已通过' | '已驳回'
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

/** 平台统一响应包 */
export interface ApiResult<T> {
  code: number
  message: string
  data: T
}

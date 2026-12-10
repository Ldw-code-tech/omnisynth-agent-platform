/**
 * 二期后端接口封装（P2-A 运行引擎 + P2-G 广场补全）
 * ------------------------------------------------------------------
 * 运行引擎、广场、知识库、MCP 与模型等能力在本文件集中封装，统一访问后端 /api/v1。
 * 调用方通过 runtimeAvailable() 判断后端连通性，不可用时展示空态或操作提示，不伪造数据。
 */
import type {
  ExecutionReplayView, ExecutionView, FlowEdge, FlowNode, HitlView, KnowledgeBase, KnowledgeDocView,
  KnowledgeRetrieveResult, McpHealthResult, McpInvokeResult, McpService, McpStats, McpToolView,
  CustomModelPayload, ModelChatResult, ModelConnectionResult, ModelItem, ModelPingResult, ModelStats,
  RankingItem, RuntimeLoginResult, WorkflowCard, WorkflowDetail
} from '@/types'
import { request, sseUrl } from './http'

/** 运行模式：mock 强制本地 / server 强制后端 / auto 自动探测 */
const MODE = (import.meta.env.VITE_RUNTIME_MODE as string) || 'auto'

let available: boolean | undefined

/**
 * 探测后端是否可用。
 * - mock：直接返回 false；
 * - server：不探测，直接调用（失败由调用方提示）；
 * - auto：首次探测 /v1/auth/health，带 1.5 秒超时，结果缓存。
 */
export async function runtimeAvailable(force = false): Promise<boolean> {
  if (MODE === 'mock') return false
  if (MODE === 'server') return true
  if (!force && available !== undefined) return available
  try {
    await request('/v1/auth/health', {}, 1500)
    available = true
  } catch {
    available = false
  }
  return available
}

/** 登录（供后续切换真实账号体系使用） */
export function runtimeLogin(account: string, password: string) {
  return request<RuntimeLoginResult>('/v1/auth/login', { method: 'POST', body: { account, password } })
}

export const runtime = {
  /* ============ P2-A 运行引擎 ============ */

  /** 发起已保存的工作流 */
  runWorkflow(workflowId: string, input: Record<string, unknown> = {}) {
    return request<ExecutionView>(`/v1/workflows/${encodeURIComponent(workflowId)}/run`, {
      method: 'POST',
      body: { input }
    })
  },

  /** 编辑器内联试运行：直接提交画布 DSL，无需先保存 */
  runInline(name: string, nodes: FlowNode[], edges: FlowEdge[], input: Record<string, unknown> = {}) {
    return request<ExecutionView>('/v1/workflows/run-inline', {
      method: 'POST',
      body: { name, dsl: { name, nodes, edges }, input }
    })
  },

  /** 执行详情（轮询兜底） */
  getExecution(id: string) {
    return request<ExecutionView>(`/v1/executions/${encodeURIComponent(id)}`)
  },

  /** 执行回放：按序节点轨迹与节点输出物，用于结果留存与复盘 */
  replayExecution(id: string) {
    return request<ExecutionReplayView>(`/v1/executions/${encodeURIComponent(id)}/replay`)
  },

  /** 执行列表 */
  listExecutions(params: { workflowId?: string; status?: string; mine?: boolean } = {}) {
    const search = new URLSearchParams()
    if (params.workflowId) search.set('workflowId', params.workflowId)
    if (params.status) search.set('status', params.status)
    if (params.mine) search.set('mine', 'true')
    const query = search.toString()
    return request<ExecutionView[]>(`/v1/executions${query ? `?${query}` : ''}`)
  },

  /** 人工确认：approved=true 继续，false 驳回 */
  resumeExecution(id: string, approved: boolean, opinion = '') {
    return request<ExecutionView>(`/v1/executions/${encodeURIComponent(id)}/resume`, {
      method: 'POST',
      body: { approved, opinion }
    })
  },

  /** 取消执行 */
  cancelExecution(id: string) {
    return request<ExecutionView>(`/v1/executions/${encodeURIComponent(id)}/cancel`, { method: 'POST' })
  },

  /** 我的待确认列表 */
  listPendingHitl() {
    return request<HitlView[]>('/v1/hitl/tasks')
  },

  /** 处理待确认任务 */
  decideHitl(taskId: string, approved: boolean, opinion = '') {
    return request<ExecutionView>(`/v1/hitl/tasks/${encodeURIComponent(taskId)}/decide`, {
      method: 'POST',
      body: { approved, opinion }
    })
  },

  /** SSE 事件地址（供 EventSource 使用） */
  executionEventsUrl(id: string) {
    return sseUrl(`/v1/executions/${encodeURIComponent(id)}/events`)
  },

  /* ============ P2-G 广场补全 ============ */

  /** 工作流广场检索 */
  listWorkflowSquare(params: { kw?: string; domain?: string; status?: string; subscribed?: boolean } = {}) {
    const search = new URLSearchParams()
    if (params.kw) search.set('kw', params.kw)
    if (params.domain) search.set('domain', params.domain)
    if (params.status) search.set('status', params.status)
    if (params.subscribed) search.set('subscribed', 'true')
    const query = search.toString()
    return request<WorkflowCard[]>(`/v1/workflow-square${query ? `?${query}` : ''}`)
  },

  /** 工作流广场详情 */
  getWorkflowSquare(id: string) {
    return request<WorkflowDetail>(`/v1/workflow-square/${encodeURIComponent(id)}`)
  },

  /** 订阅 / 取消订阅 */
  toggleWorkflowSubscription(id: string, subscribe: boolean) {
    return request<{ subscribed: boolean }>(`/v1/workflow-square/${encodeURIComponent(id)}/subscribe`, {
      method: subscribe ? 'POST' : 'DELETE'
    })
  },

  /** 用量排行 */
  rankings(limit = 10) {
    return request<RankingItem[]>(`/v1/workflow-square/rankings?limit=${limit}`)
  },

  /** 我的草稿 */
  listDrafts() {
    return request<WorkflowCard[]>('/v1/drafts')
  },

  /** 删除草稿 */
  deleteDraft(id: string) {
    return request<void>(`/v1/drafts/${encodeURIComponent(id)}`, { method: 'DELETE' })
  },

  /* ============ P2-B 知识库 ============ */

  /** 知识库列表 */
  listKnowledgeBases() {
    return request<KnowledgeBase[]>('/v1/knowledge-bases')
  },

  /** 新建知识库 */
  createKnowledgeBase(payload: {
    name: string
    visibility?: KnowledgeBase['visibility']
    description?: string
    department?: string
    retrieval?: KnowledgeBase['retrieval']
  }) {
    return request<KnowledgeBase>('/v1/knowledge-bases', { method: 'POST', body: payload })
  },

  /** 删除知识库（级联文档与切片） */
  deleteKnowledgeBase(id: string) {
    return request<void>(`/v1/knowledge-bases/${encodeURIComponent(id)}`, { method: 'DELETE' })
  },

  /** 文档列表 */
  listKnowledgeDocs(kbId: string) {
    return request<KnowledgeDocView[]>(`/v1/knowledge-bases/${encodeURIComponent(kbId)}/documents`)
  },

  /** 上传文本文档：入库后由后端切分 */
  uploadKnowledgeDocument(kbId: string, payload: { fileName: string; content: string; fileType?: string }) {
    return request<KnowledgeDocView>(`/v1/knowledge-bases/${encodeURIComponent(kbId)}/documents`, {
      method: 'POST',
      body: payload
    })
  },

  /** 检索测试：返回带引用来源的命中片段 */
  retrieveKnowledge(payload: { query: string; kbIds?: string[]; topK?: number }) {
    return request<KnowledgeRetrieveResult>('/v1/knowledge-bases/retrieve', { method: 'POST', body: payload })
  },

  /* ============ P2-C MCP 网关 ============ */

  /** MCP 服务清单 */
  listMcpServices() {
    return request<McpService[]>('/v1/mcp/services')
  },

  /** 注册 MCP 服务 */
  registerMcpService(payload: {
    name: string
    system?: string
    transport?: McpService['transport']
    auth?: McpService['auth']
    endpoint?: string
    secretRef?: string
    description?: string
  }) {
    return request<McpService>('/v1/mcp/services', { method: 'POST', body: payload })
  },

  /** 启停服务 */
  updateMcpService(id: string, payload: {
    name?: string
    system?: string
    transport?: McpService['transport']
    auth?: McpService['auth']
    endpoint?: string
    secretRef?: string
    description?: string
  }) {
    return request<McpService>(`/v1/mcp/services/${encodeURIComponent(id)}`, {
      method: 'PUT',
      body: payload,
    })
  },

  deleteMcpService(id: string) {
    return request<McpService[]>(`/v1/mcp/services/${encodeURIComponent(id)}`, { method: 'DELETE' })
  },

  addMcpTool(serviceId: string, payload: {
    name: string
    description?: string
    method?: string
    sample?: string
    inputSchema?: string
    enabled?: boolean
  }) {
    return request<McpToolView>(`/v1/mcp/services/${encodeURIComponent(serviceId)}/tools`, {
      method: 'POST',
      body: payload,
    })
  },

  updateMcpTool(serviceId: string, toolId: string, payload: {
    name?: string
    description?: string
    method?: string
    sample?: string
    inputSchema?: string
    enabled?: boolean
  }) {
    return request<McpToolView>(
      `/v1/mcp/services/${encodeURIComponent(serviceId)}/tools/${encodeURIComponent(toolId)}`,
      { method: 'PUT', body: payload }
    )
  },

  deleteMcpTool(serviceId: string, toolId: string) {
    return request<McpToolView[]>(
      `/v1/mcp/services/${encodeURIComponent(serviceId)}/tools/${encodeURIComponent(toolId)}`,
      { method: 'DELETE' }
    )
  },

  syncMcpTools(serviceId: string) {
    return request<McpToolView[]>(`/v1/mcp/services/${encodeURIComponent(serviceId)}/tools/sync`, {
      method: 'POST',
    })
  },

  updateMcpServiceStatus(id: string, status: McpService['status']) {
    return request<McpService>(`/v1/mcp/services/${encodeURIComponent(id)}/status`, {
      method: 'POST',
      body: { status }
    })
  },

  /** 工具清单 */
  listMcpTools(serviceId: string) {
    return request<McpToolView[]>(`/v1/mcp/services/${encodeURIComponent(serviceId)}/tools`)
  },

  /** 调试台调用 */
  invokeMcpTool(serviceId: string, tool: string, params: Record<string, unknown> = {}) {
    return request<McpInvokeResult>(`/v1/mcp/services/${encodeURIComponent(serviceId)}/invoke`, {
      method: 'POST',
      body: { tool, params }
    })
  },

  /** 手动体检：验证端点连通性并刷新健康状态 */
  checkMcpHealth(serviceId: string) {
    return request<McpHealthResult>(`/v1/mcp/services/${encodeURIComponent(serviceId)}/health`, {
      method: 'POST'
    })
  },

  /** 网关总览指标 */
  mcpStats() {
    return request<McpStats>('/v1/mcp/stats')
  },

  /* ============ P2-D 模型路由 ============ */

  /** 模型清单 */
  listModels() {
    return request<ModelItem[]>('/v1/models')
  },

  /** 启用 / 禁用模型 */
  toggleModel(id: string) {
    return request<ModelItem[]>(`/v1/models/${encodeURIComponent(id)}/toggle`, { method: 'POST' })
  },

  /** 自定义模型接入：地址 + 模型 ID + 密钥 */
  createModel(payload: CustomModelPayload) {
    return request<ModelItem>('/v1/models', { method: 'POST', body: payload })
  },
  /** 修改已接入模型配置：字段级增量更新，apiKey 留空沿用原密钥 */
  updateModel(id: string, payload: Partial<CustomModelPayload>) {
    return request<ModelItem>(`/v1/models/${encodeURIComponent(id)}`, { method: 'PUT', body: payload })
  },

  /** 删除自定义接入模型 */
  deleteModel(id: string) {
    return request<ModelItem[]>(`/v1/models/${encodeURIComponent(id)}`, { method: 'DELETE' })
  },

  batchDeleteModels(ids: string[]) {
    return request<ModelItem[]>('/v1/models/batch-delete', { method: 'POST', body: { ids } })
  },

  /** 接入前连通性测试（会消耗少量模型 Token） */
  testModelConnection(payload: { baseUrl: string; apiKey: string; modelId: string; apiFormat?: string }) {
    return request<ModelConnectionResult>('/v1/models/connection-test', { method: 'POST', body: payload })
  },

  /** 试跑：可携带知识库 ID 验证 RAG */
  testModel(payload: {
    model?: string
    prompt: string
    systemPrompt?: string
    temperature?: number
    maxTokens?: number
    knowledgeBaseIds?: string[]
    topK?: number
  }) {
    return request<ModelChatResult>('/v1/models/test', { method: 'POST', body: payload })
  },

  /** 接入测试：LiteLLM 连通性 */
  pingModels() {
    return request<ModelPingResult>('/v1/models/ping', { method: 'POST' })
  },

  /** 模型路由总览指标 */
  modelStats() {
    return request<ModelStats>('/v1/models/stats')
  }
}

export interface ExecutionStreamHandlers {
  onSnapshot?: (execution: ExecutionView) => void
  onNode?: (node: unknown) => void
  onHitl?: (hitl: HitlView) => void
  onDone?: (execution: ExecutionView) => void
  onError?: () => void
}

/**
 * 订阅执行事件（SSE）。
 *
 * <p>返回关闭函数；连接异常时触发 onError，由调用方降级为轮询。</p>
 */
export function openExecutionStream(id: string, handlers: ExecutionStreamHandlers): () => void {
  const source = new EventSource(runtime.executionEventsUrl(id))
  const bind = <T>(name: string, callback?: (data: T) => void) => {
    if (!callback) return
    source.addEventListener(name, (event) => {
      try {
        callback(JSON.parse((event as MessageEvent).data) as T)
      } catch {
        // 单条事件解析失败不影响后续事件
      }
    })
  }
  bind<ExecutionView>('snapshot', handlers.onSnapshot)
  bind<unknown>('node', handlers.onNode)
  bind<HitlView>('hitl', handlers.onHitl)
  bind<ExecutionView>('done', (data) => {
    handlers.onDone?.(data)
    source.close()
  })
  source.onerror = () => {
    handlers.onError?.()
    source.close()
  }
  return () => source.close()
}

/**
 * 全链路可观测接口（T-M10-03 / T-M10-04 / T-M10-05）
 * ------------------------------------------------------------------
 * 数据源全部来自后端既有的执行记录与成本账期行，前端只做读取与订阅，
 * 不在本地拼造 trace：拿不到数据就展示空态。
 */
import { request } from './http'

/** 调用类型：模型 / 工具 / 知识 / 交付 / 控制 */
export type TraceType = 'model' | 'tool' | 'skill' | 'knowledge' | 'deliver' | 'control'

/** 单步调用明细 */
export interface TraceStep {
  stepId: string
  label: string
  /** 未采集到的历史节点为节点类型，采集到的为调用类型 */
  type: string
  target: string | null
  status: string
  input: string | null
  output: string | null
  error: string | null
  traceId: string | null
  latencyMs: number
  promptTokens: number
  completionTokens: number
  startedAt: string | null
}

/** 一次执行（任务 / 工作流）的 trace */
export interface TraceRun {
  id: string
  name: string | null
  /** task / workflow */
  kind: string
  status: string
  tenantId: string | null
  userId: string | null
  agentId: string | null
  startedAt: string | null
  durationMs: number
  totalTokens: number
  steps: TraceStep[]
}

/** 成本归因行 */
export interface CostRow {
  dimension: string
  dimensionId: string
  calls: number
  tokens: number
}

export interface CostSummary {
  period: string
  totalCalls: number
  totalTokens: number
  rows: CostRow[]
}

export interface SubscriptionView {
  topic: string
  subscribed: boolean
  description: string
}

export const observe = {
  /** 执行列表（时间轴入口） */
  runs(params: { kind?: string; status?: string } = {}) {
    const query = new URLSearchParams()
    if (params.kind) query.set('kind', params.kind)
    if (params.status) query.set('status', params.status)
    const suffix = query.toString()
    return request<TraceRun[]>(`/v1/observe/runs${suffix ? `?${suffix}` : ''}`)
  },

  /** 单个执行的步骤明细 */
  detail(id: string) {
    return request<TraceRun>(`/v1/observe/runs/${encodeURIComponent(id)}`)
  },

  /** 成本归因看板 */
  cost(period?: string, dimension?: string) {
    const query = new URLSearchParams()
    if (period) query.set('period', period)
    if (dimension) query.set('dimension', dimension)
    const suffix = query.toString()
    return request<CostSummary>(`/v1/observe/cost${suffix ? `?${suffix}` : ''}`)
  },

  /** 我的告警订阅状态 */
  subscriptions() {
    return request<SubscriptionView[]>('/v1/observe/subscriptions')
  },

  /** 订阅 / 退订告警 */
  toggleSubscription(topic: string, subscribed: boolean) {
    return request<SubscriptionView>(
      `/v1/observe/subscriptions/${encodeURIComponent(topic)}?subscribed=${subscribed}`,
      { method: 'POST' }
    )
  }
}

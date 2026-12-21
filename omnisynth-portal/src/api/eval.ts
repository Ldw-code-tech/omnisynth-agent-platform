/**
 * 评测运营体系接口（M9）
 * ------------------------------------------------------------------
 * 用例 → 执行 → 看板 → 门禁 → A/B，五组资源共用 os_eval_case / os_eval_result 两张表。
 * 前端只展示后端真实判定：模型不可用时后端降级为规则评分并置 degraded=1，
 * 页面据此提示「本次结果含降级」，不把规则结果冒充 LLM 评分。
 */
import { request } from './http'

export interface EvalCase {
  id: string
  suiteId: string | null
  name: string
  agentId: string | null
  agentName: string | null
  category: string | null
  inputText: string | null
  expectText: string | null
  scoring: string
  weight: number
  difficulty: string | null
  sourceType: string
  sourceId: string | null
  status: string
  owner: string | null
  createdAt: string
}

export interface EvalCasePayload {
  name: string
  suiteId?: string | null
  agentId?: string | null
  category?: string | null
  inputText: string
  expectText?: string | null
  scoring?: string
  weight?: number
  difficulty?: string | null
  status?: string
}

export interface EvalImportResult {
  imported: number
  skipped: number
  notice: string
}

export interface EvalResult {
  id: string
  runId: string
  caseId: string
  caseName: string | null
  agentId: string | null
  agentVersion: string | null
  passed: boolean
  score: number
  actualText: string | null
  reason: string | null
  scorer: string | null
  judgeModel: string | null
  degraded: boolean
  latencyMs: number
  tokens: number
  cost: number
  failReason: string | null
  runType: string
  createdAt: string
}

export interface EvalRunSummary {
  runId: string
  agentId: string | null
  agentName: string | null
  agentVersion: string | null
  runType: string
  total: number
  passed: number
  failed: number
  passRate: number
  avgLatencyMs: number
  totalTokens: number
  totalCost: number
  degraded: boolean
  scorer: string | null
  results: EvalResult[]
}

export interface VersionMetric {
  version: string
  total: number
  passed: number
  accuracy: number
  avgLatencyMs: number
  totalCost: number
  lastRunAt: string
}

export interface TrendPoint {
  date: string
  total: number
  passed: number
  accuracy: number
}

export interface EvalMetrics {
  agentId: string | null
  agentName: string | null
  agentVersion: string | null
  caseCount: number
  runCount: number
  total: number
  passed: number
  accuracy: number
  adoptRate: number
  successRate: number
  avgLatencyMs: number
  totalTokens: number
  totalCost: number
  degradedCount: number
  versions: VersionMetric[]
  trend: TrendPoint[]
}

export interface EvalGate {
  agentId: string
  agentName: string | null
  agentVersion: string | null
  passed: boolean
  passRate: number
  threshold: number
  caseCount: number
  total: number
  failed: number
  covered: boolean
  message: string
  failedCases: string[]
}

export interface AbCaseDiff {
  caseId: string
  caseName: string | null
  leftPassed: boolean
  rightPassed: boolean
  change: string
}

export interface EvalAb {
  agentId: string | null
  agentName: string | null
  leftVersion: string
  rightVersion: string
  leftRunId: string
  rightRunId: string
  leftTotal: number
  rightTotal: number
  leftPassRate: number
  rightPassRate: number
  delta: number
  significant: boolean
  zScore: number
  pValue: number
  recommendation: string
  diffs: AbCaseDiff[]
}

function query(params: Record<string, string | number | undefined>): string {
  const search = new URLSearchParams()
  Object.entries(params).forEach(([key, value]) => {
    if (value !== undefined && value !== '') search.set(key, String(value))
  })
  const suffix = search.toString()
  return suffix ? `?${suffix}` : ''
}

export const evalApi = {
  cases(params: { agentId?: string; status?: string; keyword?: string } = {}) {
    return request<EvalCase[]>(`/v1/eval/cases${query(params)}`)
  },

  createCase(body: EvalCasePayload) {
    return request<EvalCase>('/v1/eval/cases', { method: 'POST', body })
  },

  /** 单条用例详情 */
  caseDetail(id: string) {
    return request<EvalCase>(`/v1/eval/cases/${encodeURIComponent(id)}`)
  },

  updateCase(id: string, body: EvalCasePayload) {
    return request<EvalCase>(`/v1/eval/cases/${encodeURIComponent(id)}`, { method: 'PUT', body })
  },

  deleteCase(id: string) {
    return request<void>(`/v1/eval/cases/${encodeURIComponent(id)}`, { method: 'DELETE' })
  },

  /** 导出 JSON 文本，前端直接下载为文件，可原样回读导入 */
  exportCases(caseIds?: string[]) {
    return request<string>('/v1/eval/cases/export', { method: 'POST', body: caseIds ?? [] })
  },

  importCases(json: string, agentId?: string) {
    return request<EvalImportResult>(`/v1/eval/cases/import${query({ agentId })}`, {
      method: 'POST',
      body: json
    })
  },

  /** T-M9-02：MCP Builder 评估集导入，幂等 */
  importFromMcp(body: { projectId: string; agentId?: string }) {
    return request<EvalImportResult>('/v1/eval/cases/import-mcp', { method: 'POST', body })
  },

  run(body: { agentId: string; caseIds?: string[]; scorer?: string; judgeModel?: string; runType?: string }) {
    return request<EvalRunSummary>('/v1/eval/runs', { method: 'POST', body })
  },

  runDetail(runId: string) {
    return request<EvalRunSummary>(`/v1/eval/runs/${encodeURIComponent(runId)}`)
  },

  results(agentId?: string) {
    return request<EvalResult[]>(`/v1/eval/results${query({ agentId })}`)
  },

  metrics(params: { agentId?: string; days?: number } = {}) {
    return request<EvalMetrics>(`/v1/eval/metrics${query(params)}`)
  },

  gate(agentId: string) {
    return request<EvalGate>(`/v1/eval/gate/${encodeURIComponent(agentId)}`)
  },

  ab(body: { agentId: string; leftVersion: string; rightVersion: string; caseIds?: string[] }) {
    return request<EvalAb>('/v1/eval/ab', { method: 'POST', body })
  },

  /** 两次历史运行的 A/B 对比（按 runId 直接取数，不再重跑） */
  abRuns(params: { leftRunId: string; rightRunId: string; leftVersion?: string; rightVersion?: string }) {
    return request<EvalAb>(`/v1/eval/ab/runs${query(params)}`)
  }
}

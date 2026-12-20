/**
 * 模型调优闭环接口（M13）
 * ------------------------------------------------------------------
 * 数据回流样本 → 标注任务 → 微调任务 → 闭环追踪，四组资源共用一条链路，
 * 前端只展示后端真实状态：未配置训练平台时任务处于「已降级」并给出提示词建议，
 * 前端不得自行补造训练曲线。
 */
import { request } from './http'

/** 回流信号：点赞（正例）/ 采纳（正例）/ 纠错（需修正） */
export type FeedbackType = '点赞' | '采纳' | '纠错'

export interface TuningSample {
  id: string
  sourceType: string
  sourceId: string
  sourceFeedbackId: string | null
  sessionId: string | null
  agentId: string | null
  feedbackType: string
  inputText: string | null
  outputText: string | null
  expectText: string | null
  qualityScore: number
  status: string
  scene: string | null
  owner: string | null
  createdAt: string
}

export interface SampleStats {
  total: number
  likes: number
  adopted: number
  corrections: number
  ready: number
  pendingAnnotation: number
  readyRate: number
}

export interface TuningAnnotation {
  id: string
  sampleId: string
  sampleInput: string | null
  sampleOutput: string | null
  sampleExpect: string | null
  feedbackType: string | null
  assignee: string | null
  assignedBy: string | null
  resultText: string | null
  judge: string | null
  status: string
  reviewer: string | null
  reviewComment: string | null
  rejectCount: number
  deadline: string
  createdAt: string
}

export interface FinetuneJob {
  id: string
  name: string
  baseModel: string | null
  sampleScope: string | null
  sampleCount: number
  provider: string | null
  providerJobId: string | null
  stage: string
  trainingParams: string | null
  metrics: string | null
  suggestion: string | null
  chartJson: string | null
  failureReason: string | null
  owner: string | null
  createdAt: string
}

export interface LoopStep {
  step: string
  name: string
  status: string
  detail: string
}

export interface LoopView {
  jobId: string
  traceId: string
  steps: LoopStep[]
  finished: boolean
}

function query(params: Record<string, string | undefined>): string {
  const search = new URLSearchParams()
  Object.entries(params).forEach(([key, value]) => {
    if (value) search.set(key, value)
  })
  const suffix = search.toString()
  return suffix ? `?${suffix}` : ''
}

export const tuning = {
  /** 触发回流采集（sourceType 为空 = 对话 + 任务全量，重复执行幂等） */
  collect(sourceType?: string) {
    return request<number>(`/v1/tuning/samples/collect${query({ sourceType })}`, { method: 'POST' })
  },

  samples(params: { status?: string; feedbackType?: string } = {}) {
    return request<TuningSample[]>(`/v1/tuning/samples${query(params)}`)
  },

  sampleStats() {
    return request<SampleStats>('/v1/tuning/samples/stats')
  },

  createSample(body: {
    sourceType: string
    sourceId: string
    feedbackType: string
    inputText?: string
    outputText?: string
    expectText?: string
    scene?: string
  }) {
    return request<TuningSample>('/v1/tuning/samples', { method: 'POST', body })
  },

  discardSample(id: string, reason?: string) {
    return request<TuningSample>(`/v1/tuning/samples/${encodeURIComponent(id)}/discard${query({ reason })}`, {
      method: 'POST'
    })
  },

  annotations(params: { scope?: string; status?: string } = {}) {
    return request<TuningAnnotation[]>(`/v1/tuning/annotations${query(params)}`)
  },

  assign(body: { sampleId: string; assignee: string; deadline?: string }) {
    return request<TuningAnnotation>('/v1/tuning/annotations', { method: 'POST', body })
  },

  submitAnnotation(body: { annotationId: string; resultText?: string; judge?: string }) {
    return request<TuningAnnotation>('/v1/tuning/annotations/submit', { method: 'POST', body })
  },

  reviewAnnotation(body: { annotationId: string; approved: boolean; comment?: string }) {
    return request<TuningAnnotation>('/v1/tuning/annotations/review', { method: 'POST', body })
  },

  presets() {
    return request<FinetuneJob[]>('/v1/tuning/finetune/presets')
  },

  jobs() {
    return request<FinetuneJob[]>('/v1/tuning/finetune')
  },

  createJob(body: {
    name: string
    baseModel?: string
    sampleScope?: string
    trainingParams?: string
    /** 可选：关联智能体，闭环灰度步骤据此判定 */
    agentId?: string
  }) {
    return request<FinetuneJob>('/v1/tuning/finetune', { method: 'POST', body })
  },

  advanceJob(id: string, stage: string) {
    return request<FinetuneJob>(`/v1/tuning/finetune/${encodeURIComponent(id)}/advance${query({ stage })}`, {
      method: 'POST'
    })
  },

  /** 从训练平台同步真实进度；平台未配置时后端返回 409 并说明原因 */
  syncJob(id: string) {
    return request<FinetuneJob>(`/v1/tuning/finetune/${encodeURIComponent(id)}/sync`, { method: 'POST' })
  },

  loop(jobId: string) {
    return request<LoopView>(`/v1/tuning/loop/${encodeURIComponent(jobId)}`)
  },

  /** 回流样本同步为评测用例（幂等），返回本次新增条数 */
  syncEvalCases(jobId: string) {
    return request<{ jobId: string; created: number }>(
      `/v1/tuning/loop/${encodeURIComponent(jobId)}/sync-eval`,
      { method: 'POST' }
    )
  },

  applyLoop(jobId: string, agentId: string) {
    return request<LoopStep>(
      `/v1/tuning/loop/${encodeURIComponent(jobId)}/apply${query({ agentId })}`,
      { method: 'POST' }
    )
  }
}

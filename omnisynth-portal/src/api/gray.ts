/**
 * 发布与灰度治理接口（M15）
 * ------------------------------------------------------------------
 * 灰度策略是「对象 + 版本」维度的独立配置（os_gray_release），
 * 每次调档/全量/回滚/暂停/恢复都写一条流水（os_gray_release_log），改动 100% 留痕。
 * 前端只做提交与展示：比例分档、白名单优先级、回溯口径全部由后端判定，
 * 避免同一策略在前后端出现两套算法。
 */
import { request } from './http'

export interface GrayRelease {
  id: string
  targetType: string
  targetId: string
  targetName: string | null
  status: string
  grayVersion: string | null
  baselineVersion: string | null
  ratio: number
  whiteTenants: string | null
  whiteRoles: string | null
  whiteUsers: string | null
  operator: string | null
  lastAdjustedAt: string | null
  updatedAt: string | null
}

export interface GrayLog {
  id: string
  action: string
  ratioBefore: number | null
  ratioAfter: number | null
  audienceBefore: string | null
  audienceAfter: string | null
  operator: string | null
  reason: string | null
  createdAt: string | null
}

export interface GrayRouteDecision {
  gray: boolean
  ratio: number
  reason: string
  targetVersion: string | null
}

export interface GrayMetricSide {
  label: string
  total: number
  success: number
  successRate: number
  avgLatencyMs: number
  totalCost: number
  negativeCount: number
  negativeRate: number
}

export interface GrayObservation {
  targetType: string
  targetId: string
  targetName: string | null
  grayVersion: string | null
  baselineVersion: string | null
  ratio: number
  gray: GrayMetricSide
  baseline: GrayMetricSide
  notes: string[]
}

export interface GrayAdjustPayload {
  ratio?: number
  whiteTenants?: string[] | null
  whiteRoles?: string[] | null
  whiteUsers?: string[] | null
  reason?: string
}

export const grayApi = {
  releases(status?: string) {
    const suffix = status ? `?status=${encodeURIComponent(status)}` : ''
    return request<GrayRelease[]>(`/v1/governance/gray/releases${suffix}`)
  },

  detail(targetType: string, targetId: string) {
    return request<GrayRelease>(
      `/v1/governance/gray/releases/${encodeURIComponent(targetType)}/${encodeURIComponent(targetId)}`
    )
  },

  adjust(targetType: string, targetId: string, body: GrayAdjustPayload) {
    return request<GrayRelease>(
      `/v1/governance/gray/releases/${encodeURIComponent(targetType)}/${encodeURIComponent(targetId)}`,
      { method: 'PUT', body }
    )
  },

  full(targetType: string, targetId: string, body: { reason: string }) {
    return request<GrayRelease>(
      `/v1/governance/gray/releases/${encodeURIComponent(targetType)}/${encodeURIComponent(targetId)}/full`,
      { method: 'POST', body }
    )
  },

  rollback(targetType: string, targetId: string, body: { reason: string }) {
    return request<GrayRelease>(
      `/v1/governance/gray/releases/${encodeURIComponent(targetType)}/${encodeURIComponent(targetId)}/rollback`,
      { method: 'POST', body }
    )
  },

  logs(targetType: string, targetId: string) {
    return request<GrayLog[]>(
      `/v1/governance/gray/releases/${encodeURIComponent(targetType)}/${encodeURIComponent(targetId)}/logs`
    )
  },

  observation(targetType: string, targetId: string) {
    return request<GrayObservation>(
      `/v1/governance/gray/releases/${encodeURIComponent(targetType)}/${encodeURIComponent(targetId)}/observation`
    )
  },

  /** 试算：某个用户在当前离线策略下会走灰度还是基线，用于放量前自检 */
  route(targetType: string, targetId: string, actor: string) {
    const search = new URLSearchParams({ targetType, targetId, actor })
    return request<GrayRouteDecision>(`/v1/governance/gray/route?${search.toString()}`)
  }
}
